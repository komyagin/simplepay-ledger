package ru.simplepay.ledger.controller;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import ru.simplepay.ledger.dto.LedgerDtos.AccountResponse;
import ru.simplepay.ledger.dto.LedgerDtos.CreateAccountRequest;
import ru.simplepay.ledger.dto.LedgerDtos.DepositRequest;
import ru.simplepay.ledger.service.AccountService;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/accounts")
public class AccountController {

    private final AccountService accountService;

    public AccountController(AccountService accountService) {
        this.accountService = accountService;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public AccountResponse createAccount(@AuthenticationPrincipal String username,
                                         @Valid @RequestBody CreateAccountRequest request) {
        return accountService.createAccount(username, request);
    }

    @GetMapping("/my")
    public List<AccountResponse> myAccounts(@AuthenticationPrincipal String username) {
        return accountService.getMyAccounts(username);
    }

    @PostMapping("/{id}/deposit")
    public AccountResponse deposit(@AuthenticationPrincipal String username,
                                   @PathVariable UUID id,
                                   @Valid @RequestBody DepositRequest request) {
        return accountService.deposit(username, id, request);
    }

    @GetMapping("/{id}/balance")
    public Map<String, Object> balance(@AuthenticationPrincipal String username,
                                       @PathVariable UUID id) {
        BigDecimal balance = accountService.getBalance(id, username);
        return Map.of("accountId", id, "balance", balance);
    }
}
