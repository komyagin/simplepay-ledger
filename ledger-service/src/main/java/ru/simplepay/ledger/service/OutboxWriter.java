package ru.simplepay.ledger.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import ru.simplepay.common.events.TransactionEvent;
import ru.simplepay.ledger.model.OutboxEvent;
import ru.simplepay.ledger.repo.OutboxEventRepository;

/**
 * Writes an event into the outbox as part of the caller's transaction.
 *
 * Serialization happens here so both call sites store the same shape, and so a
 * payload that cannot be serialized fails the business transaction instead of
 * failing later in a background thread where nobody would notice.
 */
@Service
public class OutboxWriter {

    private final OutboxEventRepository outbox;
    private final ObjectMapper mapper;

    public OutboxWriter(OutboxEventRepository outbox, ObjectMapper mapper) {
        this.outbox = outbox;
        this.mapper = mapper;
    }

    public void write(TransactionEvent event) {
        String payload;
        try {
            payload = mapper.writeValueAsString(event);
        } catch (Exception e) {
            throw new IllegalStateException(
                    "Transaction " + event.transactionId() + " could not be serialized for the outbox", e);
        }
        outbox.save(new OutboxEvent(event.transactionId(), TransactionEvent.TOPIC, payload));
    }
}
