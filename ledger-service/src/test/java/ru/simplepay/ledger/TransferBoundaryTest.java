package ru.simplepay.ledger;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;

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
 * The rejections, pinned as status codes rather than as prose.
 *
 * These were first observed against the running stack with curl, which is how the
 * 422-vs-400 mistake got into a specification: a probe that tripped the currency
 * check was read as a probe of the funds check. Encoding them here means the next
 * person reads an assertion instead of my notes.
 */
class TransferBoundaryTest extends LedgerIntegrationTest {

    @Autowired private TransferService transferService;
    @Autowired private AccountService accountService;
    @Autowired private JdbcTemplate jdbc;

    @Test
    void insufficientFundsLeavesBothBalancesUntouched() {
        String user = "bnd-funds-" + UUID.randomUUID();
        UUID from = accountService.createAccount(user, new CreateAccountRequest("RUB")).id();
        UUID to = accountService.createAccount(user, new CreateAccountRequest("RUB")).id();
        accountService.deposit(user, from, new DepositRequest(new BigDecimal("10.00")));

        assertThatThrownBy(() -> transferService.transfer(user,
                new TransferRequest(from, to, new BigDecimal("9999.00")), "bnd-" + UUID.randomUUID()))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        // Not 400: the request is well-formed, the business rule
                        // refused it. Collapsing the two would make a client retry
                        // a transfer that can never succeed.
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY));

        assertThat(balance(from)).isEqualByComparingTo("10.00");
        assertThat(balance(to)).isEqualByComparingTo("0.00");
    }

    @Test
    void crossCurrencyTransferIsRejectedBeforeAnyWrite() {
        String user = "bnd-ccy-" + UUID.randomUUID();
        UUID rub = accountService.createAccount(user, new CreateAccountRequest("RUB")).id();
        UUID usd = accountService.createAccount(user, new CreateAccountRequest("USD")).id();
        accountService.deposit(user, rub, new DepositRequest(new BigDecimal("50.00")));

        assertThatThrownBy(() -> transferService.transfer(user,
                new TransferRequest(rub, usd, new BigDecimal("10.00")), "bnd-" + UUID.randomUUID()))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));

        assertThat(balance(rub)).isEqualByComparingTo("50.00");
        assertThat(balance(usd)).isEqualByComparingTo("0.00");
    }

    @Test
    void anotherUsersAccountIsNotAddressable() {
        String owner = "bnd-owner-" + UUID.randomUUID();
        String attacker = "bnd-attacker-" + UUID.randomUUID();
        UUID owned = accountService.createAccount(owner, new CreateAccountRequest("RUB")).id();
        UUID theirs = accountService.createAccount(attacker, new CreateAccountRequest("RUB")).id();
        accountService.deposit(owner, owned, new DepositRequest(new BigDecimal("50.00")));

        // 403 rather than 404: the account exists, the caller simply may not use
        // it. Deliberate, and worth pinning because the tempting "secure" change
        // to 404 would leak nothing but also buy nothing here.
        assertThatThrownBy(() -> transferService.transfer(attacker,
                new TransferRequest(owned, theirs, new BigDecimal("10.00")), "bnd-" + UUID.randomUUID()))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));

        assertThat(balance(owned)).isEqualByComparingTo("50.00");
    }

    private BigDecimal balance(UUID accountId) {
        return jdbc.queryForObject(
                "select balance from accounts where id = ?", BigDecimal.class, accountId);
    }
}
