package ru.simplepay.ledger.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.ColumnDefault;

import java.time.Instant;
import java.util.UUID;

/**
 * Event written in the same transaction as the state change it describes.
 *
 * The point is the shared commit: if the transfer committed, the row exists; if
 * it rolled back, the row does not. Kafka is contacted later by
 * {@code OutboxRelay}, so a crash between commit and publish loses nothing.
 *
 * Delivery is at-least-once. A row published but not yet marked will be sent
 * again, so consumers must be idempotent - see the analytics ReplacingMergeTree.
 */
@Entity
@Table(name = "outbox_events")
public class OutboxEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private UUID aggregateId;

    @Column(nullable = false)
    private String topic;

    // text, not jsonb and not a bare String column: Hibernate binds a String as
    // VARCHAR, PostgreSQL rejects the insert into a jsonb column, and without an
    // explicit length Hibernate creates varchar(255) and the payload - a few
    // hundred bytes of JSON - fails with "value too long for type character
    // varying(255)" at runtime. Nothing queries inside the payload.
    @Column(nullable = false, columnDefinition = "text")
    private String payload;

    @Column(nullable = false)
    private Instant createdAt = Instant.now();

    private Instant publishedAt;

    /**
     * Publish attempts, for observability. A row that has been retried 400 times
     * is a different problem from one retried twice, and without the counter the
     * two look identical from the database.
     *
     * The database default is not decoration. `ddl-auto: update` emits
     * `add column attempts integer not null`, and PostgreSQL refuses that on a
     * table that already has rows unless a default supplies the backfill - so
     * without @ColumnDefault the upgrade works on a fresh install and fails on
     * the one system that was already running.
     */
    @ColumnDefault("0")
    @Column(nullable = false)
    private int attempts;

    @Column(columnDefinition = "text")
    private String lastError;

    /**
     * Set when a row is parked: it will never be published, and the relay stops
     * looking at it. Without this state a single unparseable row is retried
     * forever and, because the claim is ordered by id, nothing behind it is ever
     * published either.
     */
    private Instant failedAt;

    protected OutboxEvent() {
    }

    public OutboxEvent(UUID aggregateId, String topic, String payload) {
        this.aggregateId = aggregateId;
        this.topic = topic;
        this.payload = payload;
    }

    public Long getId() {
        return id;
    }

    public String getTopic() {
        return topic;
    }

    public String getPayload() {
        return payload;
    }

    public Instant getPublishedAt() {
        return publishedAt;
    }

    public int getAttempts() {
        return attempts;
    }

    public String getLastError() {
        return lastError;
    }

    public Instant getFailedAt() {
        return failedAt;
    }

    public void markPublished() {
        this.publishedAt = Instant.now();
    }

    /**
     * The broker did not take the message. The row stays claimable so the next
     * tick tries again - a broker outage is transient by nature, and parking
     * rows just because Kafka was down for a minute would turn an outage into
     * manual cleanup.
     */
    public void recordPublishFailure(String error) {
        this.attempts++;
        this.lastError = error;
    }

    /**
     * Retrying cannot help: the payload will not parse, so no attempt ever will.
     * Parked rather than retried so that one bad row cannot stall the queue.
     *
     * Does not touch {@code attempts}. Parking is a decision about the row, not
     * another publish attempt, and counting it as one made {@code attempts} mean
     * "attempts plus one" for exactly the rows an operator would inspect.
     */
    public void park(String error) {
        this.lastError = error;
        this.failedAt = Instant.now();
    }
}
