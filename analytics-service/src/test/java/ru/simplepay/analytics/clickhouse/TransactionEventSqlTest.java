package ru.simplepay.analytics.clickhouse;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import ru.simplepay.common.events.TransactionEvent;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * The ClickHouse payload, treated as the injection surface it is.
 *
 * The values that reach this code today are all validated upstream, so a test that
 * only checks the happy path would pass with or without escaping - which is the
 * definition of a test that protects nothing. The hostile cases here use values
 * that the current validators reject on purpose: they pin the property "whatever a
 * field becomes, the payload stays one well-formed row", so that widening a field
 * upstream cannot silently turn this into an injection.
 */
class TransactionEventSqlTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final UUID TX = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID FROM = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID TO = UUID.fromString("33333333-3333-3333-3333-333333333333");

    @Test
    void thePayloadIsOneParseableJsonRowAfterTheHeader() throws Exception {
        String sql = TransactionEventSql.insert(event("RUB", "COMPLETED"));

        String[] lines = sql.split("\n");
        assertThat(lines[0]).startsWith("INSERT INTO transactions");
        assertThat(lines[1]).isEqualTo("FORMAT JSONEachRow");
        assertThat(lines).hasSize(3);

        JsonNode row = MAPPER.readTree(lines[2]);
        assertThat(row.get("transaction_id").asText()).isEqualTo(TX.toString());
        assertThat(row.get("from_account_id").asText()).isEqualTo(FROM.toString());
        assertThat(row.get("to_account_id").asText()).isEqualTo(TO.toString());
        assertThat(row.get("currency").asText()).isEqualTo("RUB");
        assertThat(row.get("status").asText()).isEqualTo("COMPLETED");
    }

    @Test
    void theAmountStaysAJsonNumberBecauseClickHouseRejectsAQuotedDecimal() throws Exception {
        String sql = TransactionEventSql.insert(event("RUB", "COMPLETED"));

        JsonNode row = MAPPER.readTree(sql.split("\n")[2]);
        assertThat(row.get("amount").isNumber())
                .as("a quoted amount is a type error in ClickHouse, not a rounding issue")
                .isTrue();
        assertThat(row.get("amount").decimalValue()).isEqualByComparingTo("150.00");
    }

    @Test
    void createdAtLosesTheIsoSeparatorsThatClickHouseDateTimeRefuses() throws Exception {
        String sql = TransactionEventSql.insert(event("RUB", "COMPLETED"));

        String createdAt = MAPPER.readTree(sql.split("\n")[2]).get("created_at").asText();
        assertThat(createdAt).doesNotContain("T").doesNotContain("Z");
        assertThat(createdAt).matches("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}.*");
    }

    @Test
    void aQuoteOrBackslashInTheDataCannotCloseTheJsonStringEarly() throws Exception {
        // Values the current validators reject, used deliberately. If this ever
        // produces parseable-but-wrong JSON, the damage is silent: ClickHouse
        // accepts the row and the analytics are quietly wrong.
        TransactionEvent hostile = new TransactionEvent(
                TX, FROM, TO, new BigDecimal("1.00"),
                "RUB\"}, {\"injected\":1", "COMPLETED\\", Instant.parse("2026-12-12T17:27:51Z"));

        String sql = TransactionEventSql.insert(hostile);
        String json = sql.split("\n")[2];

        JsonNode row = MAPPER.readTree(json);
        assertThat(row.size())
                .as("exactly one row - an escaped quote that closed the string early "
                        + "would add fields or break parsing")
                .isEqualTo(7);
        assertThat(row.get("currency").asText()).isEqualTo("RUB\"}, {\"injected\":1");
        assertThat(row.get("status").asText()).isEqualTo("COMPLETED\\");
        assertThat(row.has("injected")).isFalse();
    }

    @Test
    void newlinesAndUnicodeSurviveWithoutSplittingTheRow() {
        TransactionEvent multiline = new TransactionEvent(
                TX, FROM, TO, new BigDecimal("1.00"),
                "RUB", "СТАТУС\nВТОРАЯ СТРОКА\ttab", Instant.parse("2026-12-12T17:27:51Z"));

        String sql = TransactionEventSql.insert(multiline);

        assertThat(sql.split("\n"))
                .as("a raw newline in the data would be read as a second JSONEachRow record")
                .hasSize(3);
        assertThatCode(() -> MAPPER.readTree(sql.split("\n")[2]))
                .doesNotThrowAnyException();
    }

    private static TransactionEvent event(String currency, String status) {
        return new TransactionEvent(TX, FROM, TO, new BigDecimal("150.00"),
                currency, status, Instant.parse("2026-12-12T17:27:51Z"));
    }
}
