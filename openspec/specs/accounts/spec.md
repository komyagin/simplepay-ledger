# accounts Specification

## Purpose

Accounts hold a balance in a single currency and are the units that transfers
move value between. Ownership is defined by the authenticated user, not by
anything the client sends in the body.

## Requirements

### Requirement: Open an account

The system SHALL open an account in a caller-chosen currency, denominated in a
fixed-point decimal type, and SHALL start its balance at zero.

#### Scenario: Open account

- **WHEN** an authenticated user calls `POST /api/accounts` with `{"currency":"RUB"}`
- **THEN** the response is `201 Created`
- **AND** the body contains an account `id` and `balance` of `0`

#### Scenario: Amounts are exact decimals

- **WHEN** balances are stored and returned
- **THEN** they are represented as `BigDecimal`, never as `double`
- **AND** repeated arithmetic does not accumulate binary floating-point error

### Requirement: Deposit

The system SHALL increase an account's balance by a strictly positive amount.

#### Scenario: Valid deposit

- **WHEN** the owner calls `POST /api/accounts/{id}/deposit` with `{"amount":1000.00}`
- **THEN** the response is `200 OK`
- **AND** the returned balance reflects the increase

#### Scenario: Zero or negative amount

- **WHEN** a deposit is requested with `amount` of `0` or less
- **THEN** the response is `400 Bad Request`
- **AND** the balance is unchanged

### Requirement: Accounts are private to their owner

The system SHALL deny any operation on an account owned by a different user,
regardless of whether the attacker knows the account id.

#### Scenario: Reading another user's balance

- **WHEN** user B calls `GET /api/accounts/{id}/balance` for user A's account
- **THEN** the response is `403 Forbidden`

#### Scenario: Depositing into another user's account

- **WHEN** user B calls `POST /api/accounts/{id}/deposit` for user A's account
- **THEN** the response is `403 Forbidden`
- **AND** user A's balance is unchanged

#### Scenario: Listing accounts

- **WHEN** a user calls `GET /api/accounts/my`
- **THEN** only that user's own accounts are returned

### Requirement: Balance query

The system SHALL report an account's current balance to its owner.

The answer may come from a cache, and the cache is an optimisation only: no
balance query and no transfer may fail because the cache was unavailable. This
matters more than it looks, because eviction runs inside the transfer
transaction, so a cache failure allowed to propagate would roll back money
movement. The accepted trade is a balance that is stale by at most the cache TTL
after a failed eviction, instead of a ledger that refuses to work.

#### Scenario: Owner queries balance

- **WHEN** the owner calls `GET /api/accounts/{id}/balance`
- **THEN** the response is `200 OK` with the current `balance`

#### Scenario: A cached balance is served from the cache

- **WHEN** a balance has been read within the TTL
- **AND** the row changes underneath without going through the service
- **THEN** the previously cached value is returned
- **AND** after eviction the database is authoritative again

#### Scenario: The cache is unavailable

- **WHEN** any cache call fails during a balance query
- **THEN** the response is `200 OK` with the value read from the database
- **AND** the failure is logged, not surfaced

#### Scenario: Eviction fails after a transfer

- **WHEN** a transfer commits but the cache cannot be evicted
- **THEN** the transfer still commits
- **AND** the cached balance may be stale for at most the TTL
