package ru.simplepay.ledger.repo;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import ru.simplepay.ledger.model.OutboxEvent;

import java.util.List;

public interface OutboxEventRepository extends JpaRepository<OutboxEvent, Long> {

    /**
     * Claims a batch for publishing.
     *
     * {@code FOR UPDATE SKIP LOCKED} is what makes the relay safe to run in more
     * than one replica: a row already claimed by another poller is skipped rather
     * than waited on, so two instances never publish the same event and a slow
     * one cannot stall the others.
     *
     * The rows stay locked until the caller's transaction ends, which is why the
     * publisher must run inside that same transaction.
     */
    @Query(value = """
            select * from outbox_events
            where published_at is null and failed_at is null
            order by id
            for update skip locked
            limit :limit
            """, nativeQuery = true)
    List<OutboxEvent> claimBatch(@Param("limit") int limit);

    long countByPublishedAtIsNullAndFailedAtIsNull();

    /**
     * Parked rows: never published, never retried, waiting for an operator. This is
     * the number to alert on - a parked row is an event that will not arrive unless
     * someone acts, which is precisely why parking is preferable to retrying.
     */
    long countByFailedAtIsNotNull();
}
