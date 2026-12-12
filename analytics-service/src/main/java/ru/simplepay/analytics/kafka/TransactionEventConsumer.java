package ru.simplepay.analytics.kafka;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import ru.simplepay.analytics.clickhouse.ClickHouseClient;
import ru.simplepay.analytics.clickhouse.TransactionEventSql;
import ru.simplepay.common.events.TransactionEvent;

/**
 * Читает события транзакций из Kafka и пишет в ClickHouse.
 */
@Component
public class TransactionEventConsumer {

    private static final Logger log = LoggerFactory.getLogger(TransactionEventConsumer.class);

    private final ClickHouseClient clickHouse;

    public TransactionEventConsumer(ClickHouseClient clickHouse) {
        this.clickHouse = clickHouse;
    }

    @KafkaListener(topics = TransactionEvent.TOPIC, groupId = "${spring.kafka.consumer.group-id}")
    public void onTransaction(TransactionEvent event) {
        clickHouse.execute(TransactionEventSql.insert(event));
        log.info("Транзакция {} записана в ClickHouse", event.transactionId());
    }
}
