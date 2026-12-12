package ru.simplepay.ledger;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import ru.simplepay.ledger.dto.LedgerDtos.CreateAccountRequest;
import ru.simplepay.ledger.dto.LedgerDtos.DepositRequest;
import ru.simplepay.ledger.dto.LedgerDtos.TransferRequest;
import ru.simplepay.ledger.service.AccountService;
import ru.simplepay.ledger.service.TransferService;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The outbox claim under test: the event row commits with the balance change or
 * not at all. Everything else about the outbox is plumbing; this is the property
 * that closes the lost-event window.
 *
 * The relay is disabled in this context (see {@link LedgerIntegrationTest}), so
 * rows stay unpublished here on purpose - the relay has its own tests.
 *
 * Assertions are scoped to this test's own rows because the database is shared
 * across test classes.
 */
class OutboxTest extends LedgerIntegrationTest {

    @Autowired private TransferService transferService;
    @Autowired private AccountService accountService;
    @Autowired private JdbcTemplate jdbc;

    @Test
    void transferWritesAnOutboxRowInItsOwnTransaction() {
        String user = "outbox-" + UUID.randomUUID();
        UUID from = accountService.createAccount(user, new CreateAccountRequest("RUB")).id();
        UUID to = accountService.createAccount(user, new CreateAccountRequest("RUB")).id();
        accountService.deposit(user, from, new DepositRequest(new BigDecimal("100.00")));

        var response = transferService.transfer(user,
                new TransferRequest(from, to, new BigDecimal("40.00")), "ob-" + UUID.randomUUID());

        assertThat(countForTransaction(response.transactionId()))
                .as("the transfer must leave exactly one outbox row")
                .isEqualTo(1);
        assertThat(unpublishedForTransaction(response.transactionId()))
                .as("the row must be waiting for the relay, not already marked")
                .isEqualTo(1);
    }

    @Test
    void rejectedTransferLeavesNoOutboxRow() {
        String user = "outbox-rb-" + UUID.randomUUID();
        UUID from = accountService.createAccount(user, new CreateAccountRequest("RUB")).id();
        UUID to = accountService.createAccount(user, new CreateAccountRequest("RUB")).id();
        accountService.deposit(user, from, new DepositRequest(new BigDecimal("10.00")));

        // Measured after the deposit, which legitimately writes its own row.
        long highestIdBefore = highestOutboxId();

        // More than the balance: the transaction must roll back and take its
        // outbox row with it. An outbox written outside the transaction would
        // publish an event for a transfer that never happened.
        assertThatThrownBy(() -> transferService.transfer(user,
                new TransferRequest(from, to, new BigDecimal("9999.00")), "ob-rb-" + UUID.randomUUID()))
                .isInstanceOf(Exception.class);

        assertThat(highestOutboxId())
                .as("a rolled-back transfer must not append an outbox row")
                .isEqualTo(highestIdBefore);
    }

    private long countForTransaction(UUID transactionId) {
        Long n = jdbc.queryForObject(
                "select count(*) from outbox_events where payload like ?",
                Long.class, "%\"transactionId\":\"" + transactionId + "\"%");
        return n == null ? 0 : n;
    }

    private long unpublishedForTransaction(UUID transactionId) {
        Long n = jdbc.queryForObject(
                "select count(*) from outbox_events where published_at is null and payload like ?",
                Long.class, "%\"transactionId\":\"" + transactionId + "\"%");
        return n == null ? 0 : n;
    }

    private long highestOutboxId() {
        Long n = jdbc.queryForObject(
                "select coalesce(max(id), 0) from outbox_events", Long.class);
        return n == null ? 0 : n;
    }
}
