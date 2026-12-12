package ru.simplepay.auth.repo;

import org.springframework.data.jpa.repository.JpaRepository;
import ru.simplepay.auth.model.UserAccount;

import java.util.Optional;
import java.util.UUID;

public interface UserAccountRepository extends JpaRepository<UserAccount, UUID> {

    Optional<UserAccount> findByUsername(String username);

    boolean existsByUsername(String username);
}
