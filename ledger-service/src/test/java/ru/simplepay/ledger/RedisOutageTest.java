package ru.simplepay.ledger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import ru.simplepay.ledger.dto.LedgerDtos.CreateAccountRequest;
import ru.simplepay.ledger.dto.LedgerDtos.DepositRequest;
import ru.simplepay.ledger.dto.LedgerDtos.TransferRequest;
import ru.simplepay.ledger.service.AccountService;
import ru.simplepay.ledger.service.TransferService;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.when;

/**
 * Redis is down. The ledger must not be.
 *
 * This is the regression the refactor exists to prevent. Eviction runs inside the
 * transfer transaction, so before {@code BalanceCache} swallowed failures, a
 * Redis outage rolled back transfers: a cache going away would have taken the
 * product with it. The read path was the smaller half of the same mistake.
 *
 * The mock replaces the template the cache was built with, so every Redis call
 * the service makes really does throw - this is not a test of a code path that
 * production cannot reach.
 */
class RedisOutageTest extends LedgerIntegrationTest {


    @MockitoBean
    private StringRedisTemplate redis;

    @Autowired private AccountService accountService;
    @Autowired private TransferService transferService;

    @BeforeEach
    void makeRedisThrow() {
        when(redis.opsForValue()).thenThrow(new RuntimeException("Unable to connect to Redis"));
        when(redis.delete(org.mockito.ArgumentMatchers.anyString()))
                .thenThrow(new RuntimeException("Unable to connect to Redis"));
    }

    @Test
    void aBalanceIsStillReadFromTheDatabase() {
        String user = "outage-" + UUID.randomUUID();
        UUID id = accountService.createAccount(user, new CreateAccountRequest("RUB")).id();
        accountService.deposit(user, id, new DepositRequest(new BigDecimal("250.00")));

        assertThat(accountService.getBalance(id, user))
                .as("with no cache available the database answer is the answer")
                .isEqualByComparingTo("250.00");
    }

    @Test
    void transfersStillSucceed() {
        String user = "outage-tx-" + UUID.randomUUID();
        UUID from = accountService.createAccount(user, new CreateAccountRequest("RUB")).id();
        UUID to = accountService.createAccount(user, new CreateAccountRequest("RUB")).id();
        accountService.deposit(user, from, new DepositRequest(new BigDecimal("250.00")));

        assertThatCode(() -> transferService.transfer(user,
                new TransferRequest(from, to, new BigDecimal("100.00")), "outage-" + UUID.randomUUID()))
                .as("a cache outage must not roll back money movement")
                .doesNotThrowAnyException();

        assertThat(accountService.getBalance(from, user)).isEqualByComparingTo("150.00");
        assertThat(accountService.getBalance(to, user)).isEqualByComparingTo("100.00");
    }
}
