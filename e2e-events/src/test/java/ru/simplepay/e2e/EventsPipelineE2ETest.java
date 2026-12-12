package ru.simplepay.e2e;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.jsonwebtoken.Jwts;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.KafkaContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;
import org.yaml.snakeyaml.Yaml;
import ru.simplepay.analytics.AnalyticsServiceApplication;
import ru.simplepay.ledger.LedgerServiceApplication;

import java.io.InputStream;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.sql.DriverManager;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The one path no other test in this repository walks: a transfer becomes a Kafka
 * message and ends up in ClickHouse.
 *
 * Everything up to this point was checked in pieces. The ledger's suite proves the
 * outbox row is written and that the relay asks a producer to publish - with the
 * producer mocked. The analytics suite proves the INSERT payload is well-formed -
 * as a string. Neither proves the two services agree over a real broker, which is
 * exactly the kind of bug a mock cannot see: a serializer that produces something
 * only its own side can read, a topic name that drifted, a consumer group that
 * never commits.
 *
 * So this starts both applications in one JVM against four real containers and
 * then behaves like a client: register an account, fund it, transfer, and look for
 * the row in ClickHouse.
 *
 * The second half matters as much as the first. The outbox is at-least-once, so a
 * duplicate is not an accident but a promised behaviour, and the only thing
 * standing between a duplicate and a wrong dashboard is {@code
 * ReplacingMergeTree} plus {@code FINAL}. That was verified by hand once and never
 * again, which is not verification. Here the duplicate is produced the way
 * production produces it - by un-publishing the outbox row and letting the relay
 * send it again - so the replay path is exercised too, not just assumed.
 *
 * Background merges are stopped before anything is inserted. Without that,
 * ClickHouse is free to collapse the duplicate on its own schedule, and "count()
 * without FINAL is 2" would pass or fail depending on merge timing. Stopping merges
 * makes the assertion mean what it says: the duplicate is physically present, and
 * {@code FINAL} is what removes it.
 */
class EventsPipelineE2ETest {

    private static final String CH_DB = "simplepay";
    private static final String CH_USER = "default";
    private static final String CH_PASSWORD = "e2e-test";

    private static PostgreSQLContainer<?> postgres;
    private static GenericContainer<?> redis;
    private static KafkaContainer kafka;
    private static GenericContainer<?> clickHouse;

    private static ConfigurableApplicationContext ledger;
    private static ConfigurableApplicationContext analytics;

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final HttpClient HTTP = HttpClient.newHttpClient();

    private static KeyPair jwtKeys;
    private static String ledgerBase;
    private static String analyticsBase;
    private static String clickHouseUrl;

    @BeforeAll
    static void startInfrastructureAndBothServices() throws Exception {
        // Both applications are on this classpath, and both ship an
        // application.yml at the same resource path. Spring resolves
        // classpath:/application.yml to whichever jar comes first, so without
        // saying otherwise the analytics context reads the ledger's config and
        // dies on ${JWT_PUBLIC_KEY} - an error that looks like a missing Secret
        // and is nothing of the kind. Pointing each at its own module's resources
        // keeps the file the same one the real jar contains, instead of
        // duplicating configuration into the test where it can drift.
        String ledgerConfig = "file:" + repoRoot().resolve("ledger-service/src/main/resources") + "/";
        String analyticsConfig = "file:" + repoRoot().resolve("analytics-service/src/main/resources") + "/";

        postgres = new PostgreSQLContainer<>("postgres:16-alpine")
                .withDatabaseName("ledgerdb")
                .withPassword("e2e");
        redis = new GenericContainer<>(DockerImageName.parse("redis:7-alpine"))
                .withExposedPorts(6379)
                // Without a wait strategy a container counts as started the moment
                // it is running, which is not the same as being able to answer.
                .waitingFor(Wait.forListeningPort());
        // confluentinc/cp-kafka rather than the official apache/kafka image, which
        // is the more obvious choice and does not work here: KafkaContainer rewrites
        // the container command the way the confluent image expects, so apache/kafka
        // exits 127 and then its log never contains the line the wait strategy looks
        // for. Both were tried; the error message pointed at neither.
        kafka = new KafkaContainer(DockerImageName.parse("confluentinc/cp-kafka:7.9.0"));
        // The image is read from the deployment manifest, like the schema is. A
        // pinned 24.8 here quietly drifted from the 25.8 production runs, and
        // 25.8 is exactly the version whose defaults turned system.metric_log
        // into a merge storm on a small box - a difference the test should not
        // be allowed to sleep through.
        clickHouse = new GenericContainer<>(DockerImageName.parse(clickHouseImage()))
                .withExposedPorts(8123)
                .withEnv("CLICKHOUSE_DB", CH_DB)
                .withEnv("CLICKHOUSE_USER", CH_USER)
                .withEnv("CLICKHOUSE_PASSWORD", CH_PASSWORD)
                // ClickHouse binds 8123 before it can serve a request, so being able
                // to connect is not readiness: the first DDL attempt used to land in
                // that gap and fail with "HTTP/1.1 header parser received no bytes".
                // It passed locally and failed in CI purely on timing. /ping is what
                // the deployment's own readinessProbe uses, for the same reason.
                .waitingFor(Wait.forHttp("/ping").forPort(8123).forStatusCode(200))
                .withStartupTimeout(Duration.ofMinutes(3));

        postgres.start();
        redis.start();
        kafka.start();
        clickHouse.start();

        clickHouseUrl = "http://" + clickHouse.getHost() + ":" + clickHouse.getMappedPort(8123);
        applyClickHouseSchema();

        jwtKeys = generateKeyPair();
        String bootstrap = kafka.getBootstrapServers();

        // Printed rather than logged: when this fails in CI the first question is
        // which address was used, and Testcontainers' host resolution is exactly the
        // part that differs between a laptop, the lab and a runner network.
        System.out.printf("[e2e] infrastructure: postgres=%s kafka=%s clickhouse=%s%n",
                postgres.getJdbcUrl(), bootstrap, clickHouseUrl);

        // Command-line arguments, not SpringApplicationBuilder.properties().
        // properties() lands in defaultProperties, which sits BELOW
        // application.yml, so every value here would have lost to the file it was
        // meant to override - the failure looks like "missing JWT_PUBLIC_KEY"
        // rather than "your override was ignored", which is a long way to go to
        // find a one-line cause. Command-line arguments outrank config files.
        ledger = new SpringApplicationBuilder(LedgerServiceApplication.class)
                .web(WebApplicationType.SERVLET)
                .run(
                        "--spring.config.location=" + ledgerConfig,
                        "--spring.main.banner-mode=off",
                        "--spring.datasource.url=" + postgres.getJdbcUrl(),
                        "--spring.datasource.username=" + postgres.getUsername(),
                        "--spring.datasource.password=" + postgres.getPassword(),
                        "--spring.data.redis.host=" + redis.getHost(),
                        "--spring.data.redis.port=" + redis.getMappedPort(6379),
                        "--spring.kafka.bootstrap-servers=" + bootstrap,
                        "--simplepay.jwt.public-key=" + publicPem(jwtKeys),
                        // Fast so the relay is not what the test waits on; the
                        // polling interval is production behaviour, not a
                        // production value.
                        "--simplepay.outbox.enabled=true",
                        "--simplepay.outbox.poll-ms=200",
                        // A 400 whose body says only "Bad Request" costs an hour of
                        // guessing which precondition failed. The reason is already
                        // computed; this only lets it reach the test report.
                        "--server.error.include-message=always",
                        "--server.error.include-binding-errors=always",
                        "--server.port=0");

        analytics = new SpringApplicationBuilder(AnalyticsServiceApplication.class)
                .web(WebApplicationType.SERVLET)
                .run(
                        "--spring.config.location=" + analyticsConfig,
                        // Analytics has no database and no security. Its own jar has
                        // neither JPA nor Spring Security on the classpath; this test
                        // puts the ledger's starters in front of it, and Boot then
                        // configures a DataSource that does not exist and answers every
                        // request with a bare 401. Both were found the hard way: the
                        // 401 has no body, so the assertion said "no rows" and pointed
                        // nowhere. Excluded rather than satisfied - a service that
                        // silently grows a second database, or an authentication layer
                        // nobody designed, is worse than a startup error.
                        "--spring.autoconfigure.exclude="
                                + "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration,"
                                + "org.springframework.boot.jdbc.autoconfigure.DataSourceInitializationAutoConfiguration,"
                                + "org.springframework.boot.jdbc.autoconfigure.DataSourceTransactionManagerAutoConfiguration,"
                                + "org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration,"
                                + "org.springframework.boot.data.jpa.autoconfigure.DataJpaRepositoriesAutoConfiguration,"
                                + "org.springframework.boot.security.autoconfigure.SecurityAutoConfiguration,"
                                + "org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration,"
                                + "org.springframework.boot.security.autoconfigure.web.servlet.ServletWebSecurityAutoConfiguration,"
                                + "org.springframework.boot.security.autoconfigure.web.servlet.SecurityFilterAutoConfiguration,"
                                + "org.springframework.boot.security.autoconfigure.actuate.web.servlet.ManagementWebSecurityAutoConfiguration",
                        "--spring.main.banner-mode=off",
                        "--spring.kafka.bootstrap-servers=" + bootstrap,
                        "--spring.kafka.consumer.group-id=analytics-e2e",
                        "--simplepay.clickhouse.url=" + clickHouseUrl,
                        "--simplepay.clickhouse.database=" + CH_DB,
                        "--simplepay.clickhouse.user=" + CH_USER,
                        "--simplepay.clickhouse.password=" + CH_PASSWORD,
                        "--server.port=0");

        ledgerBase = "http://localhost:" + ledger.getEnvironment().getProperty("local.server.port");
        analyticsBase = "http://localhost:" + analytics.getEnvironment().getProperty("local.server.port");
    }

    @AfterAll
    static void stopEverything() {
        if (analytics != null) analytics.close();
        if (ledger != null) ledger.close();
        if (clickHouse != null) clickHouse.stop();
        if (kafka != null) kafka.stop();
        if (redis != null) redis.stop();
        if (postgres != null) postgres.stop();
    }

    /**
     * One transfer, followed by a deliberate redelivery of its own event.
     *
     * The order of the assertions is the point. Checking only "the row is in
     * ClickHouse" would pass with a plain MergeTree and with every {@code FINAL}
     * removed, because a single row deduplicates trivially. So the duplicate is
     * inserted first and its presence confirmed, and only then is the collapsed
     * count checked - which is the difference between observing deduplication and
     * assuming it.
     */
    @Test
    void aTransferTravelsThroughKafkaIntoClickHouseAndSurvivesBeingDeliveredTwice() throws Exception {
        String token = token("e2e-" + UUID.randomUUID());
        UUID from = createAccount(token);
        UUID to = createAccount(token);
        deposit(token, from, "100.00");
        UUID transactionId = transfer(token, from, to, "25.00");

        awaitCondition("the transfer to reach ClickHouse through Kafka",
                () -> clickHouseCount(
                        "select count() from transactions FINAL where transaction_id = '" + transactionId + "'") == 1);

        // The duplicate is not synthesised here: the outbox row is put back into
        // the state a crash between publish and commit leaves it in, and the real
        // relay republishes it. That is the at-least-once contract, exercised
        // rather than described.
        republishOutboxRow(transactionId);

        awaitCondition("the redelivered event to arrive a second time",
                () -> clickHouseCount(
                        "select count() from transactions where transaction_id = '" + transactionId + "'") >= 2);

        assertThat(clickHouseCount(
                "select count() from transactions FINAL where transaction_id = '" + transactionId + "'"))
                .as("two physical rows, one after FINAL: this is ReplacingMergeTree doing its job")
                .isEqualTo(1);

        // The endpoint a dashboard actually calls. Asserting on it rather than only
        // on a hand-written query is what catches a FINAL dropped from the SQL in
        // the controller, where dropping it would silently double reported turnover.
        //
        // The expected numbers are derived from the table rather than hardcoded,
        // because a deposit publishes an event too: "one transfer, so one row" is
        // wrong by construction, and a hardcoded 1 here would have been a bug in the
        // test rather than a finding about the system. What is actually being
        // asserted is that the endpoint reports each transaction once no matter how
        // many physical rows exist - which still fails loudly if FINAL disappears,
        // because then it reports the physical count.
        //
        // ClickHouse FORMAT JSON is an envelope with meta/data/rows/statistics; the
        // rows are under "data".
        long physicalRows = clickHouseCount("select count() from transactions");
        long distinctTransactions = clickHouseCount("select uniqExact(transaction_id) from transactions");
        String expectedTurnover = clickHouseValue(
                "select sum(amount) from (select transaction_id, any(amount) as amount"
                        + " from transactions group by transaction_id)");

        assertThat(physicalRows)
                .as("a duplicate has to be physically present, or FINAL is being tested against nothing")
                .isGreaterThan(distinctTransactions);

        HttpResponse<String> summaryResponse = getRaw(analyticsBase + "/api/analytics/summary");
        JsonNode rows = JSON.readTree(summaryResponse.body()).path("data");
        assertThat(rows)
                .as("summary gave no rows; HTTP %d, body: %s",
                        summaryResponse.statusCode(), summaryResponse.body())
                .isNotEmpty();

        JsonNode summary = rows.get(0);
        assertThat(summary.get("total_tx").asLong())
                .as("%d physical rows exist; the endpoint must still report %d transactions",
                        physicalRows, distinctTransactions)
                .isEqualTo(distinctTransactions);
        assertThat(new BigDecimal(summary.get("total_turnover").asText()))
                .as("turnover must not include the redelivered copy")
                .isEqualByComparingTo(new BigDecimal(expectedTurnover));
    }

    // --- ClickHouse, over the same HTTP interface the service uses -------------

    /**
     * The schema is read out of the deployment manifest rather than copied into
     * test resources. A copy would let this test pass while production ran a
     * different engine - and the engine is the entire thing being tested.
     */
    private static void applyClickHouseSchema() throws Exception {
        String ddl = clickHouseInitSql();
        post(clickHouseUrl + "/?database=" + CH_DB, ddl);
        // Deterministic deduplication: see the class comment. The command is
        // SYSTEM STOP MERGES, not the older ALTER TABLE ... STOP MERGES - the
        // latter is rejected by the ClickHouse version this runs against, and the
        // parser's complaint ("Expected one of: ON, ...") does not hint at that.
        post(clickHouseUrl + "/?database=" + CH_DB, "SYSTEM STOP MERGES transactions");
    }

    private static String clickHouseInitSql() throws Exception {
        Path manifest = repoRoot().resolve("k8s").resolve("clickhouse.yaml");
        try (InputStream in = Files.newInputStream(manifest)) {
            for (Object document : new Yaml().loadAll(in)) {
                if (!(document instanceof Map<?, ?> doc)) continue;
                if (!"ConfigMap".equals(doc.get("kind"))) continue;
                Object data = doc.get("data");
                if (data instanceof Map<?, ?> map && map.get("01-create-tables.sql") instanceof String sql) {
                    return sql;
                }
            }
        }
        throw new IllegalStateException(
                "no 01-create-tables.sql found in " + manifest + "; the test would be asserting against a "
                        + "schema nobody deployed, so it refuses to guess one");
    }

    /**
     * The ClickHouse image the deployment actually runs, so the test exercises
     * the same engine version production does - same defaults, same system-log
     * behaviour, same merge semantics. Fails closed for the same reason the
     * schema lookup does.
     */
    private static String clickHouseImage() throws Exception {
        Path manifest = repoRoot().resolve("k8s").resolve("clickhouse.yaml");
        try (InputStream in = Files.newInputStream(manifest)) {
            for (Object document : new Yaml().loadAll(in)) {
                if (!(document instanceof Map<?, ?> doc)) continue;
                if (!"Deployment".equals(doc.get("kind"))) continue;
                if (!(doc.get("spec") instanceof Map<?, ?> spec)) continue;
                if (!(spec.get("template") instanceof Map<?, ?> template)) continue;
                if (!(template.get("spec") instanceof Map<?, ?> podSpec)) continue;
                if (!(podSpec.get("containers") instanceof List<?> containers)) continue;
                for (Object container : containers) {
                    if (container instanceof Map<?, ?> c
                            && c.get("image") instanceof String image
                            && image.contains("clickhouse")) {
                        return image;
                    }
                }
            }
        }
        throw new IllegalStateException(
                "no clickhouse image found in " + manifest + "; the test would run against an engine "
                        + "nobody deploys, so it refuses to guess one");
    }

    private static long clickHouseCount(String sql) throws Exception {
        return Long.parseLong(post(clickHouseUrl + "/?database=" + CH_DB, sql).trim());
    }

    /** A single scalar, as ClickHouse prints it, so the caller compares values not shapes. */
    private static String clickHouseValue(String sql) throws Exception {
        return post(clickHouseUrl + "/?database=" + CH_DB, sql).trim();
    }

    // --- ledger over HTTP, like any other client ------------------------------

    private static UUID createAccount(String token) throws Exception {
        JsonNode created = JSON.readTree(
                post(ledgerBase + "/api/accounts", "{\"currency\":\"RUB\"}", token));
        return UUID.fromString(created.get("id").asText());
    }

    private static void deposit(String token, UUID accountId, String amount) throws Exception {
        post(ledgerBase + "/api/accounts/" + accountId + "/deposit",
                "{\"amount\":\"" + amount + "\"}", token);
    }

    /**
     * The {@code Idempotency-Key} header is required, not optional: a transfer
     * without it is a 400, because the UNIQUE index on the key is what makes a
     * retried request safe. Sending a fresh key says "this is one distinct
     * transfer", which is what a client means when it posts once.
     */
    private static UUID transfer(String token, UUID from, UUID to, String amount) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(ledgerBase + "/api/transfers"))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + token)
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .POST(HttpRequest.BodyPublishers.ofString(
                        "{\"fromAccountId\":\"" + from + "\",\"toAccountId\":\"" + to
                                + "\",\"amount\":\"" + amount + "\"}", StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> response = HTTP.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() / 100 != 2) {
            throw new IllegalStateException("/api/transfers -> " + response.statusCode()
                    + ": " + response.body());
        }
        return UUID.fromString(JSON.readTree(response.body()).get("transactionId").asText());
    }

    private static void republishOutboxRow(UUID transactionId) throws Exception {
        try (var connection = DriverManager.getConnection(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
             var statement = connection.createStatement()) {
            int rows = statement.executeUpdate(
                    "update outbox_events set published_at = null, attempts = 0, failed_at = null "
                            + "where aggregate_id = '" + transactionId + "'");
            assertThat(rows)
                    .as("the outbox row has to exist before it can be replayed")
                    .isEqualTo(1);
        }
    }

    // --- plumbing -------------------------------------------------------------

    /**
     * Polling with a named condition rather than a bare {@code waitUntil}: when this
     * fails in CI at 03:00, "timed out waiting for the transfer to reach ClickHouse
     * through Kafka" is a starting point and "condition did not evaluate to true"
     * is not.
     */
    private static void awaitCondition(String what, Callable<Boolean> condition) throws Exception {
        Awaitility.await().alias(what)
                .atMost(Duration.ofSeconds(120))
                .pollInterval(Duration.ofSeconds(1))
                .until(condition);
    }

    private static HttpResponse<String> getRaw(String url) throws Exception {
        return HTTP.send(HttpRequest.newBuilder(URI.create(url)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private static String post(String url, String body) throws Exception {
        return post(url, body, null);
    }

    private static String post(String url, String body, String token) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
        if (token != null) {
            builder.header("Authorization", "Bearer " + token);
        } else {
            builder.header("X-ClickHouse-User", CH_USER)
                    .header("X-ClickHouse-Key", CH_PASSWORD);
        }
        HttpResponse<String> response;
        try {
            response = HTTP.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        } catch (java.io.IOException e) {
            // Without the URL this is "IOException at line 418", which could be any
            // of four services. It cost a CI cycle to learn that the address was
            // unreachable rather than the answer being wrong.
            throw new IllegalStateException(url + " -> " + e, e);
        }
        if (response.statusCode() / 100 != 2) {
            throw new IllegalStateException(url + " -> " + response.statusCode() + ": " + response.body());
        }
        return response.body();
    }

    private static String token(String subject) {
        return Jwts.builder()
                .subject(subject)
                .claim("uid", UUID.randomUUID().toString())
                .issuedAt(Date.from(Instant.now()))
                .expiration(Date.from(Instant.now().plusSeconds(600)))
                .signWith(jwtKeys.getPrivate(), Jwts.SIG.RS256)
                .compact();
    }

    private static KeyPair generateKeyPair() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        return generator.generateKeyPair();
    }

    private static String publicPem(KeyPair pair) {
        String body = Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII))
                .encodeToString(pair.getPublic().getEncoded());
        return "-----BEGIN PUBLIC KEY-----\n" + body + "\n-----END PUBLIC KEY-----\n";
    }

    /**
     * Gradle runs a test with the module directory as the working directory, and
     * the manifest lives at the repository root. Walking up rather than hardcoding
     * {@code ../} keeps this working from a developer machine, the lab and CI alike.
     */
    private static Path repoRoot() {
        Path current = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        while (current != null) {
            if (Files.exists(current.resolve("k8s").resolve("clickhouse.yaml"))) return current;
            current = current.getParent();
        }
        throw new IllegalStateException("could not locate k8s/clickhouse.yaml above " + System.getProperty("user.dir"));
    }
}
