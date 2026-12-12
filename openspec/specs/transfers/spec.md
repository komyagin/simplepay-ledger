# transfers Specification

## Purpose

Moves value between two accounts exactly once per client intent. This is the
capability the project exists to practise: idempotency under retry, and
correctness under concurrency.

## Requirements

### Requirement: Transfers require an idempotency key

The system SHALL reject a transfer request that carries no `Idempotency-Key`
header. The check lives in the service layer, not in the request binding, so the
header is declared optional at the HTTP layer and enforced below it.

#### Scenario: Missing key

- **WHEN** `POST /api/transfers` is called without an `Idempotency-Key` header
- **THEN** the response is `400 Bad Request`
- **AND** no money moves

### Requirement: Retrying a transfer does not move money twice

The system SHALL return the original transaction when the same idempotency key
is presented again, and SHALL NOT create a second transaction.

Redis is **not** part of this guarantee. `IdempotencyService` exists and is
injected into `TransferService`, but no method on it is ever called; the
mechanism is a `SELECT` by key plus the `UNIQUE` constraint. Redis is used only
for the balance cache.

#### Scenario: Same key replayed

- **WHEN** a transfer succeeds and the identical request is repeated with the
  same `Idempotency-Key`
- **THEN** the response contains the same `transactionId` as the first response
- **AND** the source balance has been debited once, not twice

#### Scenario: Uniqueness survives a race

- **WHEN** two concurrent requests arrive with the same idempotency key and both
  pass the application-level lookup before either commits
- **THEN** the `UNIQUE` constraint on `idempotency_key` rejects the second insert

#### Scenario: Redis being down does not affect transfers

- **WHEN** Redis is unavailable
- **THEN** transfers still commit and remain idempotent
- **AND** only the balance cache degrades to direct reads

### Requirement: Transfers are same-currency only

The system SHALL reject a transfer whose source and destination accounts have
different currencies, rather than applying an implicit exchange rate.

#### Scenario: Cross-currency attempt

- **WHEN** a transfer is requested from a RUB account to a USD account
- **THEN** the response is `400 Bad Request`
- **AND** neither balance changes

### Requirement: A transfer needs sufficient funds

The system SHALL reject a transfer that would make the source balance negative.

#### Scenario: Insufficient funds

- **WHEN** a transfer is requested for more than the available balance
- **THEN** the response is `422 Unprocessable Content`
- **AND** neither balance changes

#### Scenario: Distinguished from a malformed request

- **WHEN** a request fails validation (missing key, same account, cross-currency)
- **THEN** the response is `400 Bad Request`
- **AND** a client can therefore tell "fix the request" from "the account is
  empty", which is the distinction `422` exists to make

### Requirement: Self-transfers are rejected

The system SHALL reject a transfer whose source and destination are the same
account.

#### Scenario: Same account on both sides

- **WHEN** `fromAccountId` equals `toAccountId`
- **THEN** the response is `400 Bad Request`

### Requirement: Only the owner may spend an account

The system SHALL deny a transfer that debits an account the authenticated user
does not own.

#### Scenario: Attempting to spend another user's money

- **WHEN** user B requests a transfer from user A's account to user B's account
- **THEN** the response is `403 Forbidden`
- **AND** user A's balance is unchanged

### Requirement: Unknown accounts are not creatable by reference

The system SHALL reject a transfer naming an account id that does not exist.

#### Scenario: Nonexistent account id

- **WHEN** a transfer names a syntactically valid but unknown account id
- **THEN** the response is `404 Not Found`

### Requirement: Concurrent debits on one account must not lose an update

The system SHALL prevent two simultaneous debits on the same account from both
observing the same starting balance. `Account` carries a JPA `@Version` column
for this purpose.

#### Scenario: Optimistic lock fires

- **WHEN** two transactions read the same account version and both attempt to
  debit it
- **THEN** exactly one commits
- **AND** the other fails with an optimistic-lock exception rather than writing a
  stale balance

#### Scenario: The test is sensitive to its own subject

- **WHEN** `@Version` is removed from `Account`
- **THEN** `TransferConcurrencyTest` fails with `committed=2 successes=2`
- **AND** it does not silently pass because the race did not happen to occur
- **AND** the balances still sum to the deposit, so a lost update is detected as
  money appearing from nowhere rather than as a wrong number

### Requirement: Completed transfers are recorded in an outbox

The system SHALL record each completed transfer in an outbox table within the
same database transaction as the balance change, and SHALL publish it from that
table asynchronously. The delivery guarantee is at-least-once: an event may be
published more than once, and consumers must tolerate that.

#### Scenario: Crash after commit does not lose the event

- **WHEN** the process dies after the transfer commits but before Kafka receives
  the event
- **THEN** the outbox row still exists unpublished
- **AND** a later relay run publishes it

#### Scenario: Rollback leaves no event

- **WHEN** a transfer fails and its transaction rolls back
- **THEN** no outbox row exists for it
- **AND** nothing is published

#### Scenario: Duplicate publication is possible

- **WHEN** the relay publishes a row and dies before marking it
- **THEN** the row is published again on the next run
- **AND** no downstream aggregate changes as a result

#### Scenario: An unreadable row cannot stall the queue

- **WHEN** an outbox row's payload cannot be deserialized
- **THEN** the row is parked with the error recorded
- **AND** rows after it continue to be published

#### Scenario: A broker outage does not consume events

- **WHEN** the broker rejects a publish
- **THEN** the row stays claimable and is retried on a later run
- **AND** it is not parked, because the failure is not the row's

#### Scenario: Retries are bounded, because an unbounded retry is an unbounded block

- **WHEN** a row fails to publish `simplepay.outbox.max-attempts` times
- **THEN** the row is parked rather than retried forever
- **AND** the rows behind it are published, which is the reason parking exists:
  the relay claims in id order, so a permanently stuck head stalls the queue
- **AND** the accepted cost is stated: an outage longer than
  `max-attempts x poll-ms` parks the head of the backlog, and releasing it is one
  `update ... set failed_at = null`

#### Scenario: A record the broker will always reject is parked at once

- **WHEN** the broker rejects the record for a reason no retry can fix, such as a
  payload over `message.max.bytes`
- **THEN** the row is parked on the first attempt
- **AND** the classification is deliberately narrow, because parking something that
  would have gone through is the worse error

#### Scenario: Parked rows are visible, not just logged

- **WHEN** rows are parked
- **THEN** the count is exposed as a metric
- **AND** `attempts` counts publish attempts only, so a parked row reports the
  number of tries an operator actually made, not that plus one
