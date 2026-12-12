package ru.simplepay.ledger;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import ru.simplepay.ledger.kafka.TransactionEventProducer;

/**
 * Shared harness: real PostgreSQL and Redis (see {@link Containers}), Kafka
 * producer mocked.
 *
 * Postgres is real on purpose. The guarantees under test are a JPA {@code @Version}
 * conflict and a database UNIQUE index; an in-memory substitute would let both
 * pass while production fails.
 *
 * Kafka is mocked rather than containerised: the producer is fire-and-forget, so
 * a broker would only slow the suite down without making any assertion stronger.
 * The event path is covered by the e2e suite against the running stack.
 *
 * Because the containers are shared, so is the database: tests must scope their
 * own assertions by account id or idempotency key rather than counting the
 * whole table.
 */
// The relay switch lives here rather than in @DynamicPropertySource on purpose:
// dynamic properties are registered at the front of the property-source list, so
// a subclass could not turn the relay back on. Declared as a test property, a
// subclass that declares its own @SpringBootTest replaces it cleanly - which is
// exactly what OutboxRelayTest needs.
@SpringBootTest(properties = "simplepay.outbox.enabled=false")
public abstract class LedgerIntegrationTest {

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", Containers.POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", Containers.POSTGRES::getUsername);
        registry.add("spring.datasource.password", Containers.POSTGRES::getPassword);
        registry.add("spring.data.redis.host", Containers.REDIS::getHost);
        registry.add("spring.data.redis.port", () -> Containers.REDIS.getMappedPort(6379));
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "create-drop");
        // The public half of a throwaway keypair, generated at runtime so no
        // private key is committed. The ledger only ever needs the public half -
        // that is the property the asymmetric scheme exists for.
        registry.add("simplepay.jwt.public-key", TestKeys::publicPem);
    }

    @MockitoBean
    protected TransactionEventProducer eventProducer;
}
