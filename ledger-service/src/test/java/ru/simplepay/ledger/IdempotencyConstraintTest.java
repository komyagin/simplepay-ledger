package ru.simplepay.ledger;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import ru.simplepay.ledger.dto.LedgerDtos.CreateAccountRequest;
import ru.simplepay.ledger.dto.LedgerDtos.TransferRequest;
import ru.simplepay.ledger.model.Transaction;
import ru.simplepay.ledger.repo.TransactionRepository;
import ru.simplepay.ledger.service.AccountService;
import ru.simplepay.ledger.service.TransferService;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The database UNIQUE index is the idempotency guarantee, not the application
 * lookup and not Redis.
 *
 * {@code TransferService} reads the key first and returns the existing
 * transaction, which handles a sequential retry. Two requests that arrive at the
 * same time both pass that read, so only the constraint can stop the second
 * insert. These tests exercise the constraint directly, bypassing the lookup, so
 * they fail when the index is dropped rather than quietly falling back to the
 * application check.
 */
class IdempotencyConstraintTest extends LedgerIntegrationTest {

    @Autowired private TransactionRepository transactions;
    @Autowired private AccountService accountService;
    @Autowired private TransferService transferService;
    @Autowired private JdbcTemplate jdbc;

    @Test
    void duplicateIdempotencyKeyIsRejectedByTheDatabase() {
        String user = "owner-" + UUID.randomUUID();
        UUID from = accountService.createAccount(user, new CreateAccountRequest("RUB")).id();
        UUID to = accountService.createAccount(user, new CreateAccountRequest("RUB")).id();
        String key = "dup-" + UUID.randomUUID();

        transactions.saveAndFlush(new Transaction(from, to, new BigDecimal("10.00"),
                "RUB", Transaction.Status.COMPLETED, key));

        assertThatThrownBy(() -> transactions.saveAndFlush(new Transaction(from, to,
                new BigDecimal("7.00"), "RUB", Transaction.Status.COMPLETED, key)))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("idempotency_key");

        assertThat(countByKey(key)).isEqualTo(1);
    }

    @Test
    void simultaneousTransfersSharingOneKeyProduceOneRow() throws Exception {
        String user = "racer-" + UUID.randomUUID();
        UUID from = accountService.createAccount(user, new CreateAccountRequest("RUB")).id();
        UUID to = accountService.createAccount(user, new CreateAccountRequest("RUB")).id();
        accountService.deposit(user, from,
                new ru.simplepay.ledger.dto.LedgerDtos.DepositRequest(new BigDecimal("100.00")));

        String key = "race-" + UUID.randomUUID();
        CyclicBarrier barrier = new CyclicBarrier(2);
        List<Throwable> failures = Collections.synchronizedList(new ArrayList<>());

        Runnable task = () -> {
            try {
                barrier.await(10, TimeUnit.SECONDS);
                transferService.transfer(user,
                        new TransferRequest(from, to, new BigDecimal("30.00")), key);
            } catch (Throwable t) {
                failures.add(t);
            }
        };

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> a = pool.submit(task);
            Future<?> b = pool.submit(task);
            a.get(30, TimeUnit.SECONDS);
            b.get(30, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }

        assertThat(countByKey(key))
                .as("exactly one transaction row must exist for one key; failures were %s",
                        failures.stream().map(t -> t.getClass().getSimpleName()).toList())
                .isEqualTo(1);
    }

    private long countByKey(String key) {
        Long n = jdbc.queryForObject(
                "select count(*) from transactions where idempotency_key = ?",
                Long.class, key);
        return n == null ? 0 : n;
    }
}
