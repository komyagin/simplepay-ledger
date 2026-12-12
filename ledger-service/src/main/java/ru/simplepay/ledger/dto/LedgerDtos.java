package ru.simplepay.ledger.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public final class LedgerDtos {

    private LedgerDtos() {
    }

    public record CreateAccountRequest(
            @NotBlank @Pattern(regexp = "^[A-Z]{3}$", message = "Валюта — трёхбуквенный код, например RUB")
            String currency
    ) {
    }

    public record AccountResponse(
            UUID id,
            String currency,
            BigDecimal balance,
            Instant createdAt
    ) {
    }

    public record DepositRequest(
            @NotNull @DecimalMin(value = "0.01", message = "Сумма должна быть больше нуля")
            BigDecimal amount
    ) {
    }

    public record TransferRequest(
            @NotNull UUID fromAccountId,
            @NotNull UUID toAccountId,
            @NotNull @DecimalMin(value = "0.01", message = "Сумма должна быть больше нуля")
            BigDecimal amount
    ) {
    }

    public record TransferResponse(
            UUID transactionId,
            String status,
            String idempotencyKey,
            BigDecimal amount,
            String currency,
            Instant createdAt
    ) {
    }
}
