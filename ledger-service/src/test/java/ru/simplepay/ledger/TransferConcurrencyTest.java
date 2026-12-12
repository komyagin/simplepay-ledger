package ru.simplepay.ledger;

import jakarta.persistence.OptimisticLockException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import ru.simplepay.ledger.dto.LedgerDtos.CreateAccountRequest;
import ru.simplepay.ledger.dto.LedgerDtos.DepositRequest;
import ru.simplepay.ledger.dto.LedgerDtos.TransferRequest;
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
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The optimistic-lock race on {@code Account.@Version}.
 *
 * Two debits that both read the same starting balance must not both commit: if
 * they did, one update would be silently overwritten and money would appear out
 * of nowhere. This is the single most valuable test in the repository, because
 * nothing else in the suite can notice {@code @Version} being removed.
 *
 * A race cannot be forced deterministically through the service layer, so the
 * test repeats the attempt and asserts three separate things:
 *   - every attempt commits exactly one transfer,
 *   - the two balances still add up to the deposited amount, and
 *   - at least one attempt actually produced a version conflict.
 * The middle one is the property a reader cares about - money is neither created
 * nor destroyed - and the last is what makes removing {@code @Version} fail the
 * test rather than merely make it quieter.
 */
class TransferConcurrencyTest extends LedgerIntegrationTest {

    private static final int ATTEMPTS = 25;

    @Autowired private TransferService transferService;
    @Autowired private AccountService accountService;
    @Autowired private JdbcTemplate jdbc;

    @Test
    void concurrentDebitsNeverLoseAnUpdate() throws Exception {
        int versionConflicts = 0;
        List<String> badAttempts = new ArrayList<>();

        for (int i = 0; i < ATTEMPTS; i++) {
            String user = "racer-" + i;
            UUID from = accountService.createAccount(user, new CreateAccountRequest("RUB")).id();
            UUID to = accountService.createAccount(user, new CreateAccountRequest("RUB")).id();
            accountService.deposit(user, from, new DepositRequest(new BigDecimal("100.00")));

            // 60 each, so the account can fund exactly one of the two.
            Outcome outcome = race(user, from, to, new BigDecimal("60.00"));

            long committed = countTransfers(from);
            if (committed != 1) {
                badAttempts.add("attempt " + i + ": committed=" + committed
                        + " successes=" + outcome.successes()
                        + " failures=" + outcome.describe());
            }

            // The invariant that actually matters: money is neither created nor
            // destroyed. A lost update is invisible in the committed count when
            // both debits happen to be recorded, but the total always moves.
            BigDecimal total = balance(from).add(balance(to));
            if (total.compareTo(new BigDecimal("100.00")) != 0) {
                badAttempts.add("attempt " + i + ": balance leaked to " + total
                        + " (from=" + balance(from) + ", to=" + balance(to) + ")");
            }

            if (outcome.hadVersionConflict()) {
                versionConflicts++;
            }
        }

        assertThat(badAttempts)
                .as("every attempt must commit exactly one transfer; a lost update means "
                        + "@Version is not being honoured")
                .isEmpty();

        assertThat(versionConflicts)
                .as("no attempt produced a version conflict in %d tries - the test is not "
                        + "exercising the race, or @Version is missing", ATTEMPTS)
                .isGreaterThan(0);
    }

    private record Outcome(int successes, List<Throwable> failures) {

        boolean hadVersionConflict() {
            return failures.stream().anyMatch(t ->
                    t instanceof ObjectOptimisticLockingFailureException
                            || t instanceof OptimisticLockException
                            || hasCause(t, OptimisticLockException.class));
        }

        String describe() {
            return failures.stream().map(t -> t.getClass().getSimpleName()).toList().toString();
        }

        private static boolean hasCause(Throwable t, Class<?> type) {
            for (Throwable c = t; c != null && c != c.getCause(); c = c.getCause()) {
                if (type.isInstance(c)) {
                    return true;
                }
            }
            return false;
        }
    }

    private Outcome race(String user, UUID from, UUID to, BigDecimal amount) throws Exception {
        CyclicBarrier barrier = new CyclicBarrier(2);
        AtomicInteger successes = new AtomicInteger();
        List<Throwable> failures = Collections.synchronizedList(new ArrayList<>());

        Runnable task = () -> {
            try {
                barrier.await(10, TimeUnit.SECONDS);
            } catch (Exception e) {
                failures.add(e);
                return;
            }
            try {
                transferService.transfer(user,
                        new TransferRequest(from, to, amount),
                        "race-" + UUID.randomUUID());
                successes.incrementAndGet();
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

        return new Outcome(successes.get(), List.copyOf(failures));
    }

    private long countTransfers(UUID fromAccountId) {
        Long n = jdbc.queryForObject(
                "select count(*) from transactions where from_account_id = ?",
                Long.class, fromAccountId);
        return n == null ? 0 : n;
    }

    private BigDecimal balance(UUID accountId) {
        return jdbc.queryForObject(
                "select balance from accounts where id = ?", BigDecimal.class, accountId);
    }
}
