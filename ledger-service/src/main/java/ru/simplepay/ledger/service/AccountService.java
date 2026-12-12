package ru.simplepay.ledger.service;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import ru.simplepay.common.events.TransactionEvent;
import ru.simplepay.ledger.dto.LedgerDtos.AccountResponse;
import ru.simplepay.ledger.dto.LedgerDtos.CreateAccountRequest;
import ru.simplepay.ledger.dto.LedgerDtos.DepositRequest;
import ru.simplepay.ledger.model.Account;
import ru.simplepay.ledger.model.Transaction;
import ru.simplepay.ledger.repo.AccountRepository;
import ru.simplepay.ledger.repo.TransactionRepository;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

@Service
public class AccountService {

    private static final UUID SYSTEM_ACCOUNT = new UUID(0, 0);

    private final AccountRepository accountRepository;
    private final TransactionRepository transactionRepository;
    private final OutboxWriter outboxWriter;
    private final BalanceCache balanceCache;

    public AccountService(AccountRepository accountRepository,
                          TransactionRepository transactionRepository,
                          OutboxWriter outboxWriter,
                          BalanceCache balanceCache) {
        this.accountRepository = accountRepository;
        this.transactionRepository = transactionRepository;
        this.outboxWriter = outboxWriter;
        this.balanceCache = balanceCache;
    }

    @Transactional
    public AccountResponse createAccount(String ownerUsername, CreateAccountRequest request) {
        Account account = new Account(ownerUsername, request.currency());
        accountRepository.save(account);
        return toResponse(account);
    }

    @Transactional(readOnly = true)
    public List<AccountResponse> getMyAccounts(String ownerUsername) {
        return accountRepository.findByOwnerUsername(ownerUsername).stream()
                .map(this::toResponse)
                .toList();
    }

    /**
     * Баланс с кэшированием в Redis (cache-aside).
     */
    @Transactional(readOnly = true)
    public BigDecimal getBalance(UUID accountId, String requester) {
        Account account = findOwned(accountId, requester);

        // The cache is best-effort; see BalanceCache for why a failure there is
        // not allowed to reach the caller.
        var cached = balanceCache.find(accountId);
        if (cached.isPresent()) {
            return cached.get();
        }
        BigDecimal balance = account.getBalance();
        balanceCache.put(accountId, balance);
        return balance;
    }

    public void evictBalanceCache(UUID accountId) {
        balanceCache.evict(accountId);
    }

    /**
     * Пополнение счёта (учебный эквивалент зачисления от внешней системы).
     * Создаёт транзакцию от системного счёта и событие в Kafka.
     */
    @Transactional
    public AccountResponse deposit(String username, UUID accountId, DepositRequest request) {
        Account account = findOwned(accountId, username);
        account.credit(request.amount());

        Transaction tx = new Transaction(SYSTEM_ACCOUNT, account.getId(), request.amount(),
                account.getCurrency(), Transaction.Status.COMPLETED, "deposit-" + UUID.randomUUID());
        transactionRepository.save(tx);

        evictBalanceCache(account.getId());
        outboxWriter.write(new TransactionEvent(
                tx.getId(), tx.getFromAccountId(), tx.getToAccountId(),
                tx.getAmount(), tx.getCurrency(), tx.getStatus(), tx.getCreatedAt()));

        return toResponse(account);
    }

    public Account findOwned(UUID accountId, String requester) {
        Account account = accountRepository.findById(accountId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Счёт не найден"));
        if (!account.getOwnerUsername().equals(requester)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Счёт принадлежит другому пользователю");
        }
        return account;
    }

    private AccountResponse toResponse(Account account) {
        return new AccountResponse(account.getId(), account.getCurrency(),
                account.getBalance(), account.getCreatedAt());
    }
}
