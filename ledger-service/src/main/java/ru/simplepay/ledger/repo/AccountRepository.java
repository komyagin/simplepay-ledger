package ru.simplepay.ledger.repo;

import org.springframework.data.jpa.repository.JpaRepository;
import ru.simplepay.ledger.model.Account;

import java.util.List;
import java.util.UUID;

public interface AccountRepository extends JpaRepository<Account, UUID> {

    List<Account> findByOwnerUsername(String ownerUsername);
}
