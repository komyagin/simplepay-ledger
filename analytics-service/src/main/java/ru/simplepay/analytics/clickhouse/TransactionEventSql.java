package ru.simplepay.analytics.clickhouse;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import ru.simplepay.common.events.TransactionEvent;

/**
 * Builds the {@code FORMAT JSONEachRow} INSERT for one transaction event.
 *
 * This used to be a {@code String.format} with seven {@code %s} slots. It was not
 * injectable - {@code currency} is validated as {@code ^[A-Z]{3}$}, amounts are
 * {@code BigDecimal}, ids are {@code UUID} - but that safety lived in three
 * unrelated validators, not here. Adding one free-text field to
 * {@link TransactionEvent} would have made this a SQL injection while every
 * existing test kept passing, and nothing in this file would have hinted at it.
 *
 * Serialising with a JSON writer instead means the payload is correct whatever the
 * field types become, which is the difference between a property that holds and a
 * property that has to be remembered.
 */
public final class TransactionEventSql {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final String COLUMNS =
            "INSERT INTO transactions (transaction_id, from_account_id, to_account_id, "
                    + "amount, currency, status, created_at)";

    private TransactionEventSql() {
    }

    public static String insert(TransactionEvent event) {
        ObjectNode row = MAPPER.createObjectNode();
        row.put("transaction_id", event.transactionId().toString());
        row.put("from_account_id", event.fromAccountId().toString());
        row.put("to_account_id", event.toAccountId().toString());
        // Written as a number, not a string: ClickHouse reads the column as
        // Decimal and rejects a quoted value.
        row.put("amount", event.amount());
        row.put("currency", event.currency());
        row.put("status", event.status());
        // ClickHouse DateTime wants "YYYY-MM-DD HH:MM:SS"; an ISO-8601 instant
        // with T and Z is a parse error. Same transformation the old formatter
        // produced, kept deliberately so live rows do not change shape.
        row.put("created_at", event.createdAt().toString().replace('T', ' ').replace("Z", ""));

        try {
            return COLUMNS + "\nFORMAT JSONEachRow\n" + MAPPER.writeValueAsString(row);
        } catch (JsonProcessingException e) {
            // Unreachable for these field types; a checked exception here is still
            // better than a swallowed one, because the alternative is inserting a
            // half-written row.
            throw new IllegalStateException("Could not serialise transaction event", e);
        }
    }
}
