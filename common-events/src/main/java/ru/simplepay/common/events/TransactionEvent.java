package ru.simplepay.common.events;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Событие финансовой транзакции.
 * Публикуется ledger-service в Kafka (топик simplepay.transactions),
 * читается analytics-service и складывается в ClickHouse.
 */
public record TransactionEvent(
        UUID transactionId,
        UUID fromAccountId,
        UUID toAccountId,
        BigDecimal amount,
        String currency,
        String status,
        Instant createdAt
) {
    public static final String TOPIC = "simplepay.transactions";
}
