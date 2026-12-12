package ru.simplepay.ledger.repo;

import org.springframework.data.jpa.repository.JpaRepository;
import ru.simplepay.ledger.model.Transaction;

import java.util.Optional;
import java.util.UUID;

public interface TransactionRepository extends JpaRepository<Transaction, UUID> {

    Optional<Transaction> findByIdempotencyKey(String idempotencyKey);
}
