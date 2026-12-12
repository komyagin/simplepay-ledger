# Delta: transfers

## ADDED Requirements

### Requirement: The lost-update guarantee is verified by a test

The project SHALL contain an automated test that drives two concurrent debits on
a single account, and that test SHALL fail if optimistic locking is removed.

#### Scenario: Concurrent debits serialise correctly

- **WHEN** two threads load the same account and both attempt to debit it
- **THEN** exactly one transaction commits
- **AND** the other fails with an optimistic-lock exception
- **AND** the resulting balance reflects exactly one debit

#### Scenario: The test is sensitive to its own subject

- **WHEN** `@Version` is removed from `Account`
- **THEN** this test fails
- **AND** it does not silently pass because the race did not happen to occur

### Requirement: Idempotency is verified under concurrency, not only replay

The project SHALL contain an automated test that submits two transfers sharing
an idempotency key at the same time, and SHALL assert a single transaction row
results.

#### Scenario: Simultaneous requests share a key

- **WHEN** two transfers with the same `Idempotency-Key` are submitted concurrently
- **THEN** exactly one `Transaction` row exists for that key
- **AND** the source account is debited once

#### Scenario: The database constraint is the guarantee

- **WHEN** the unique index on `idempotency_key` is dropped
- **THEN** this test fails
- **AND** the failure names the constraint, not the Redis cache
