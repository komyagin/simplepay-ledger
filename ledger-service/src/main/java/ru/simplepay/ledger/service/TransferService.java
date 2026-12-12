package ru.simplepay.ledger.service;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import ru.simplepay.common.events.TransactionEvent;
import ru.simplepay.ledger.dto.LedgerDtos.TransferRequest;
import ru.simplepay.ledger.dto.LedgerDtos.TransferResponse;
import ru.simplepay.ledger.model.Account;
import ru.simplepay.ledger.model.Transaction;
import ru.simplepay.ledger.repo.AccountRepository;
import ru.simplepay.ledger.repo.TransactionRepository;

@Service
public class TransferService {

    // The HTTP contract is exercised by e2e/api.spec.ts. That is not the same
    // as covering this method: the optimistic-lock race and concurrent
    // idempotency replays have no direct test yet.

    private final AccountRepository accountRepository;
    private final TransactionRepository transactionRepository;
    private final AccountService accountService;
    private final OutboxWriter outboxWriter;

    public TransferService(AccountRepository accountRepository,
                           TransactionRepository transactionRepository,
                           AccountService accountService,
                           OutboxWriter outboxWriter) {
        this.accountRepository = accountRepository;
        this.transactionRepository = transactionRepository;
        this.accountService = accountService;
        this.outboxWriter = outboxWriter;
    }

    @Transactional
    public TransferResponse transfer(String username, TransferRequest request, String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Требуется заголовок Idempotency-Key");
        }
        if (request.fromAccountId().equals(request.toAccountId())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Нельзя перевести на тот же счёт");
        }

        // Повторный запрос с тем же ключом — возвращаем уже созданную транзакцию
        var existingTx = transactionRepository.findByIdempotencyKey(idempotencyKey);
        if (existingTx.isPresent()) {
            return toResponse(existingTx.get());
        }

        Account from = accountService.findOwned(request.fromAccountId(), username);
        Account to = accountRepository.findById(request.toAccountId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Счёт получателя не найден"));

        if (!from.getCurrency().equals(to.getCurrency())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Мультивалютные переводы не поддерживаются в учебной версии");
        }

        try {
            from.debit(request.amount());
        } catch (IllegalStateException e) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, e.getMessage());
        }
        to.credit(request.amount());

        Transaction tx = new Transaction(from.getId(), to.getId(), request.amount(),
                from.getCurrency(), Transaction.Status.COMPLETED, idempotencyKey);
        transactionRepository.save(tx);

        // Инвалидируем кэш балансов обоих счетов
        accountService.evictBalanceCache(from.getId());
        accountService.evictBalanceCache(to.getId());

        // Событие кладётся в outbox в этой же транзакции: если коммит случился,
        // строка существует, и relay опубликует её позже. Прямой publish после
        // коммита терял событие при падении процесса в этом окне.
        outboxWriter.write(new TransactionEvent(
                tx.getId(), tx.getFromAccountId(), tx.getToAccountId(),
                tx.getAmount(), tx.getCurrency(), tx.getStatus(), tx.getCreatedAt()));

        return toResponse(tx);
    }

    private TransferResponse toResponse(Transaction tx) {
        return new TransferResponse(tx.getId(), tx.getStatus(), tx.getIdempotencyKey(),
                tx.getAmount(), tx.getCurrency(), tx.getCreatedAt());
    }
}
