package ru.simplepay.ledger;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;

import ru.simplepay.ledger.dto.LedgerDtos.CreateAccountRequest;
import ru.simplepay.ledger.dto.LedgerDtos.DepositRequest;
import ru.simplepay.ledger.service.AccountService;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Proof that the balance cache is actually consulted, not just written to.
 *
 * A cache that is populated but never read would pass every "does it work"
 * smoke test and do nothing except add a dependency and a stale-read window. The
 * way to tell the difference is to change the database behind its back: if the
 * service still reports the old number, something is being served from Redis.
 */
class BalanceCacheIntegrationTest extends LedgerIntegrationTest {

    @Autowired private AccountService accountService;
    @Autowired private StringRedisTemplate redis;
    @Autowired private JdbcTemplate jdbc;

    @Test
    void aCachedBalanceIsServedFromRedisRatherThanTheDatabase() {
        String user = "cache-" + UUID.randomUUID();
        UUID id = accountService.createAccount(user, new CreateAccountRequest("RUB")).id();
        accountService.deposit(user, id, new DepositRequest(new BigDecimal("100.00")));

        BigDecimal first = accountService.getBalance(id, user);
        assertThat(first).isEqualByComparingTo("100.00");
        assertThat(redis.hasKey("balance:" + id))
                .as("the read should have populated the cache")
                .isTrue();

        // Move the money without going through the service, so nothing evicts.
        jdbc.update("update accounts set balance = balance + 500 where id = ?", id);

        assertThat(accountService.getBalance(id, user))
                .as("still the cached value - if this returns 600 the cache is not being read")
                .isEqualByComparingTo("100.00");

        accountService.evictBalanceCache(id);

        assertThat(accountService.getBalance(id, user))
                .as("after eviction the database is authoritative again")
                .isEqualByComparingTo("600.00");
    }
}
