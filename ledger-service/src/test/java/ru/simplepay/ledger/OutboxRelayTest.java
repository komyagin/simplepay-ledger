package ru.simplepay.ledger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import ru.simplepay.ledger.dto.LedgerDtos.CreateAccountRequest;
import ru.simplepay.ledger.dto.LedgerDtos.DepositRequest;
import ru.simplepay.ledger.dto.LedgerDtos.TransferRequest;
import ru.simplepay.ledger.service.AccountService;
import ru.simplepay.ledger.service.OutboxRelay;
import ru.simplepay.ledger.service.TransferService;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The relay half of the outbox: does an unpublished row actually reach Kafka, and
 * do two relays avoid each other.
 *
 * The relay is enabled here (the base class turns it off) but the poll interval is
 * set to an hour, so nothing fires on its own. Every publish in this file is an
 * explicit call to {@code publishPending()}. A test that raced a one-second timer
 * would be flaky and would not tell you which relay did the work.
 *
 * The Kafka producer is the inherited mock, so no broker is needed: the assertion
 * that matters is "the relay asked the producer exactly once per row".
 */
@SpringBootTest(properties = {
        "simplepay.outbox.enabled=true",
        "simplepay.outbox.poll-ms=3600000",
        // Small so the exhaustion path is testable without ten ticks. The default
        // in production is 10; the behaviour being tested is the transition, not
        // the number.
        "simplepay.outbox.max-attempts=2",
})
class OutboxRelayTest extends LedgerIntegrationTest {

    @Autowired private OutboxRelay relay;
    @Autowired private AccountService accountService;
    @Autowired private TransferService transferService;
    @Autowired private JdbcTemplate jdbc;

    /**
     * Other test classes leave unpublished rows behind, and the relay publishes
     * everything pending, not just this test's rows. Draining first and resetting
     * the mock makes "exactly N calls" mean "exactly my N rows".
     */
    @BeforeEach
    void drainBacklogAndResetMock() {
        relay.publishPending();
        Mockito.reset(eventProducer);
    }

    @Test
    void relayPublishesPendingRowsAndMarksThem() throws Exception {
        String user = "relay-" + UUID.randomUUID();
        UUID from = accountService.createAccount(user, new CreateAccountRequest("RUB")).id();
        UUID to = accountService.createAccount(user, new CreateAccountRequest("RUB")).id();
        accountService.deposit(user, from, new DepositRequest(new BigDecimal("100.00")));
        transferService.transfer(user,
                new TransferRequest(from, to, new BigDecimal("40.00")), "relay-" + UUID.randomUUID());

        long pending = unpublishedCount();
        assertThat(pending).as("two events should be waiting").isEqualTo(2);

        relay.publishPending();

        Mockito.verify(eventProducer, Mockito.times(2)).publishAndAwait(Mockito.any());
        assertThat(unpublishedCount())
                .as("published rows must be marked, or every tick would resend them")
                .isZero();

        // A second tick must find nothing. This is the property that keeps a
        // restart from replaying the whole table.
        relay.publishPending();
        Mockito.verify(eventProducer, Mockito.times(2)).publishAndAwait(Mockito.any());
    }

    @Test
    void twoRelaysDoNotPublishTheSameRowTwice() throws Exception {
        String user = "relay-race-" + UUID.randomUUID();
        UUID from = accountService.createAccount(user, new CreateAccountRequest("RUB")).id();
        UUID to = accountService.createAccount(user, new CreateAccountRequest("RUB")).id();
        accountService.deposit(user, from, new DepositRequest(new BigDecimal("500.00")));

        // Drain the deposit's own event so the count below means exactly
        // "the transfers I am about to make".
        relay.publishPending();
        Mockito.reset(eventProducer);

        int rows = 20;
        for (int i = 0; i < rows; i++) {
            transferService.transfer(user,
                    new TransferRequest(from, to, new BigDecimal("1.00")), "race-" + UUID.randomUUID());
        }
        assertThat(unpublishedCount()).isEqualTo(rows);

        // Two pollers, released together, each looping until the backlog is empty.
        // Without FOR UPDATE SKIP LOCKED both would claim the same rows and the
        // producer would be called more than `rows` times.
        CountDownLatch start = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        List<Thread> threads = new java.util.ArrayList<>();
        for (int t = 0; t < 2; t++) {
            Thread thread = new Thread(() -> {
                try {
                    start.await();
                    while (unpublishedCount() > 0) {
                        relay.publishPending();
                    }
                } catch (Throwable e) {
                    failure.set(e);
                }
            });
            threads.add(thread);
            thread.start();
        }
        start.countDown();
        for (Thread thread : threads) {
            thread.join(60_000);
        }

        assertThat(failure.get()).isNull();
        assertThat(unpublishedCount()).isZero();
        Mockito.verify(eventProducer, Mockito.times(rows))
                .publishAndAwait(Mockito.any());
    }

    /**
     * Found live rather than in tests: a row with an unreadable payload was
     * retried once a second forever, and because the claim is ordered by id every
     * row behind it was stuck behind it. A poison row must be parked and the
     * queue must keep moving.
     */
    @Test
    void poisonRowIsParkedAndDoesNotBlockTheRowsBehindIt() throws Exception {
        String user = "relay-poison-" + UUID.randomUUID();
        UUID from = accountService.createAccount(user, new CreateAccountRequest("RUB")).id();
        UUID to = accountService.createAccount(user, new CreateAccountRequest("RUB")).id();

        // The poison row sorts first: it must not be able to hold up the good one.
        jdbc.update("""
                insert into outbox_events (aggregate_id, topic, payload, created_at)
                values (gen_random_uuid(), 'simplepay.transactions', '{not json at all}', now())
                """);
        long poisonId = highestId();

        accountService.deposit(user, from, new DepositRequest(new BigDecimal("10.00")));
        long goodId = highestId();

        relay.publishPending();

        Mockito.verify(eventProducer, Mockito.times(1)).publishAndAwait(Mockito.any());
        assertThat(failedAt(poisonId))
                .as("an unparseable payload can never be published, so it must be parked")
                .isNotNull();
        assertThat(publishedAt(goodId))
                .as("the row behind the poison one must still go out")
                .isNotNull();
    }

    /**
     * A broker that is down is not a bad row: the row has to stay claimable, or a
     * one-minute outage silently drops events, which is the bug the outbox exists
     * to fix.
     */
    @Test
    void brokerFailureLeavesTheRowForTheNextTick() throws Exception {
        String user = "relay-down-" + UUID.randomUUID();
        UUID from = accountService.createAccount(user, new CreateAccountRequest("RUB")).id();
        UUID to = accountService.createAccount(user, new CreateAccountRequest("RUB")).id();
        accountService.deposit(user, from, new DepositRequest(new BigDecimal("10.00")));
        long rowId = highestId();

        Mockito.doThrow(new RuntimeException("kafka unavailable"))
                .when(eventProducer).publishAndAwait(Mockito.any());
        relay.publishPending();

        assertThat(publishedAt(rowId))
                .as("a transport failure must not consume the row")
                .isNull();
        assertThat(failedAt(rowId))
                .as("a broker outage is not the row's fault, so it must not be parked")
                .isNull();
        assertThat(attempts(rowId)).isEqualTo(1);

        // Broker comes back: the same row goes out, and only once.
        Mockito.reset(eventProducer);
        relay.publishPending();

        Mockito.verify(eventProducer, Mockito.times(1)).publishAndAwait(Mockito.any());
        assertThat(publishedAt(rowId)).isNotNull();
    }

    /**
     * The bounded half of the retry policy. "Broker unavailable" that never ends is
     * indistinguishable from a poison row from where the relay sits, and an
     * unbounded retry is an unbounded block, because the claim is ordered by id.
     * So retries stop at a number and the row surfaces instead of accumulating.
     */
    @Test
    void aRowThatNeverGetsPublishedIsParkedAndStopsBlockingTheQueue() throws Exception {
        String user = "relay-exhaust-" + UUID.randomUUID();
        UUID from = accountService.createAccount(user, new CreateAccountRequest("RUB")).id();
        accountService.deposit(user, from, new DepositRequest(new BigDecimal("10.00")));
        long stuckId = highestId();

        UUID second = accountService.createAccount(user, new CreateAccountRequest("RUB")).id();
        accountService.deposit(user, second, new DepositRequest(new BigDecimal("10.00")));
        long behindId = highestId();

        Mockito.doThrow(new RuntimeException("kafka unavailable"))
                .when(eventProducer).publishAndAwait(Mockito.any());

        // max-attempts is 2 here: first tick records a failure and leaves it,
        // second tick reaches the limit and parks it.
        relay.publishPending();
        assertThat(failedAt(stuckId))
                .as("one failure is not grounds to give up")
                .isNull();

        relay.publishPending();
        assertThat(failedAt(stuckId))
                .as("after max-attempts the row must stop holding the queue open")
                .isNotNull();
        assertThat(attempts(stuckId)).isEqualTo(2);

        // The row behind it is now the head and finally gets its turn - which is
        // the entire point of parking.
        Mockito.reset(eventProducer);
        relay.publishPending();
        assertThat(publishedAt(behindId))
                .as("parking exists so the rows behind a stuck one can move")
                .isNotNull();
    }

    /**
     * A broker that rejects this particular record forever (a payload over
     * {@code message.max.bytes} is the ordinary case) is a permanent failure even
     * though it arrives as an exception from the send. Retrying it is not caution,
     * it is a block.
     */
    @Test
    void aPermanentlyRejectedRecordIsParkedOnTheFirstAttempt() throws Exception {
        String user = "relay-permanent-" + UUID.randomUUID();
        UUID from = accountService.createAccount(user, new CreateAccountRequest("RUB")).id();
        accountService.deposit(user, from, new DepositRequest(new BigDecimal("10.00")));
        long rowId = highestId();

        Mockito.doThrow(new RuntimeException("wrapper",
                        new org.apache.kafka.common.errors.RecordTooLargeException("too large")))
                .when(eventProducer).publishAndAwait(Mockito.any());

        relay.publishPending();

        assertThat(failedAt(rowId))
                .as("a record the broker will always reject must not be retried ten times")
                .isNotNull();
        assertThat(attempts(rowId))
                .as("parked on the first attempt, not the last")
                .isEqualTo(1);
    }

    private long unpublishedCount() {
        Long n = jdbc.queryForObject(
                "select count(*) from outbox_events where published_at is null and failed_at is null",
                Long.class);
        return n == null ? 0 : n;
    }

    private int attempts(long id) {
        Integer n = jdbc.queryForObject(
                "select attempts from outbox_events where id = ?", Integer.class, id);
        return n == null ? 0 : n;
    }

    private long highestId() {
        Long n = jdbc.queryForObject("select coalesce(max(id), 0) from outbox_events", Long.class);
        return n == null ? 0 : n;
    }

    private java.time.Instant publishedAt(long id) {
        return jdbc.queryForObject(
                "select published_at from outbox_events where id = ?", java.time.Instant.class, id);
    }

    private java.time.Instant failedAt(long id) {
        return jdbc.queryForObject(
                "select failed_at from outbox_events where id = ?", java.time.Instant.class, id);
    }
}
