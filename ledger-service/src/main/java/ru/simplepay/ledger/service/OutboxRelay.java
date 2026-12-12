package ru.simplepay.ledger.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.apache.kafka.common.errors.RecordTooLargeException;
import org.apache.kafka.common.errors.SerializationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.simplepay.common.events.TransactionEvent;
import ru.simplepay.ledger.kafka.TransactionEventProducer;
import ru.simplepay.ledger.model.OutboxEvent;
import ru.simplepay.ledger.repo.OutboxEventRepository;

import java.util.List;

/**
 * Publishes outbox rows to Kafka.
 *
 * Claim, publish and mark all happen inside one transaction on purpose. The row
 * lock from {@code FOR UPDATE SKIP LOCKED} is held for the whole of it, so no
 * second poller can pick up the same row while Kafka is being called. The
 * remaining window is a crash after the broker acknowledged but before the
 * commit: the row stays unpublished and is sent again. That is the accepted
 * at-least-once contract, and it is why the analytics side deduplicates.
 *
 * Publishing and committing cannot be made atomic without a Kafka transaction,
 * which would put the broker inside the database transaction for a smaller
 * benefit than it looks.
 *
 * <h2>Three outcomes, not two</h2>
 *
 * A row can be published, retried, or parked, and telling those apart is the whole
 * job. The claim is {@code order by id}, so a row that is retried forever is a row
 * that blocks every row behind it - found live, not in tests, when a hand-inserted
 * malformed row stalled the queue.
 *
 * <ul>
 *   <li><b>Unreadable payload</b> - park immediately. No retry makes JSON parse.</li>
 *   <li><b>Broker rejects this record permanently</b> (too large, unserialisable) -
 *       park immediately, for the same reason.</li>
 *   <li><b>Broker unavailable</b> - retry, and stop the tick rather than spending a
 *       publish timeout on every remaining row.</li>
 * </ul>
 *
 * The third case is bounded by {@code simplepay.outbox.max-attempts}: after that
 * many failures the row is parked too, because "unavailable" that never ends is
 * indistinguishable from poison from where the relay sits, and a bounded queue
 * that surfaces a problem beats an unbounded one that hides it. The cost is
 * honest: an outage longer than {@code max-attempts x poll-ms} parks the head of
 * the backlog, and releasing it is one {@code update ... set failed_at = null}.
 * That is why the parked count is a metric rather than only a log line.
 */
@Service
@ConditionalOnProperty(name = "simplepay.outbox.enabled", havingValue = "true", matchIfMissing = true)
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    private final OutboxEventRepository outbox;
    private final TransactionEventProducer producer;
    private final ObjectMapper mapper;
    private final int batchSize;
    private final int maxAttempts;

    public OutboxRelay(OutboxEventRepository outbox,
                       TransactionEventProducer producer,
                       ObjectMapper mapper,
                       MeterRegistry meterRegistry,
                       @Value("${simplepay.outbox.batch-size:50}") int batchSize,
                       @Value("${simplepay.outbox.max-attempts:10}") int maxAttempts) {
        this.outbox = outbox;
        this.producer = producer;
        this.mapper = mapper;
        this.batchSize = batchSize;
        this.maxAttempts = maxAttempts;

        // Parked rows are silent by design - that is what makes them safe to leave.
        // The gauge is what makes them visible: a row that will never publish
        // without human action should not also be a row nobody notices.
        Gauge.builder("simplepay.outbox.parked", outbox, OutboxEventRepository::countByFailedAtIsNotNull)
                .description("Outbox rows parked after a permanent failure")
                .register(meterRegistry);
    }

    @Scheduled(fixedDelayString = "${simplepay.outbox.poll-ms:1000}")
    @Transactional
    public void publishPending() {
        List<OutboxEvent> batch = outbox.claimBatch(batchSize);
        if (batch.isEmpty()) {
            return;
        }

        for (OutboxEvent row : batch) {
            TransactionEvent event;
            try {
                event = mapper.readValue(row.getPayload(), TransactionEvent.class);
            } catch (Exception e) {
                // Permanent: no retry will make this payload parse.
                row.park(e.toString());
                log.error("Outbox row {} has an unreadable payload and was parked: {}",
                        row.getId(), e.toString());
                continue;
            }

            try {
                producer.publishAndAwait(event);
                row.markPublished();
            } catch (Exception e) {
                row.recordPublishFailure(e.toString());

                if (isPermanent(e)) {
                    row.park("broker rejected the record permanently: " + e);
                    log.error("Outbox row {} was rejected by the broker and parked: {}",
                            row.getId(), e.toString());
                    continue;
                }

                if (row.getAttempts() >= maxAttempts) {
                    row.park("gave up after " + row.getAttempts() + " publish attempts: " + e);
                    log.error("Outbox row {} was parked after {} attempts: {}",
                            row.getId(), row.getAttempts(), e.toString());
                    continue;
                }

                // Transient: the broker is the problem, not the row. Stop the tick
                // instead of spending a publish timeout on every remaining row, and
                // leave the row claimable so the next tick retries it.
                log.error("Outbox row {} could not be published, will retry (attempt {}): {}",
                        row.getId(), row.getAttempts(), e.toString());
                return;
            }
        }
        log.debug("Outbox published {} event(s)", batch.size());
    }

    /**
     * Failures that will fail identically on every retry, as opposed to a broker
     * that is merely down. Deliberately a short list: a wrong guess here parks
     * events that would have gone through, so anything ambiguous stays retryable.
     */
    private static boolean isPermanent(Throwable error) {
        for (Throwable t = error; t != null && t != t.getCause(); t = t.getCause()) {
            if (t instanceof RecordTooLargeException
                    || t instanceof SerializationException
                    || t instanceof IllegalArgumentException) {
                return true;
            }
        }
        return false;
    }
}
