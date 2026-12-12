package ru.simplepay.ledger.kafka;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import ru.simplepay.common.events.TransactionEvent;

/**
 * Публикация событий транзакций в Kafka.
 * Событие читает analytics-service и складывает в ClickHouse.
 */
@Component
public class TransactionEventProducer {

    private static final Logger log = LoggerFactory.getLogger(TransactionEventProducer.class);

    private final KafkaTemplate<String, TransactionEvent> kafkaTemplate;

    public TransactionEventProducer(KafkaTemplate<String, TransactionEvent> kafkaTemplate) {
        this.kafkaTemplate = kafkaTemplate;
    }

    public void publish(TransactionEvent event) {
        kafkaTemplate.send(TransactionEvent.TOPIC, event.transactionId().toString(), event)
                .whenComplete((result, ex) -> {
                    if (ex != null) {
                        log.error("Не удалось отправить событие {} в Kafka: {}", event.transactionId(), ex.getMessage());
                    } else {
                        log.info("Событие {} отправлено в {} [partition {}]",
                                event.transactionId(),
                                TransactionEvent.TOPIC,
                                result.getRecordMetadata().partition());
                    }
                });
    }

    /**
     * Синхронная публикация для outbox-relay: транзакция ретрая не должна
     * коммититься, пока брокер не подтвердил приём. Иначе «отмечено как
     * отправлено» стало бы обещанием, которое никто не дал.
     */
    public void publishAndAwait(TransactionEvent event) throws Exception {
        kafkaTemplate.send(TransactionEvent.TOPIC, event.transactionId().toString(), event)
                .get(10, java.util.concurrent.TimeUnit.SECONDS);
    }
}
