# Add direct tests for transfer concurrency and idempotency

## Why

`TransferService` carries two guarantees that nothing currently tests:

- `@Version` on `Account` prevents a lost update when two debits race.
- The `UNIQUE` constraint on `idempotency_key` makes replay safe even when the
  Redis check is bypassed by timing.

Both are invisible when they work and catastrophic when they break. Today they
are protected only by a reader noticing the annotation. A refactor that removes
`@Version`, or a migration that drops the index, would pass the entire existing
suite: the e2e tests replay requests sequentially, which never exercises a race.

## What changes

Add JVM-level tests that drive the races directly, using Testcontainers for
PostgreSQL so the database constraints are the real ones.

Out of scope: changing any production behaviour. If a test finds a real defect,
that becomes its own change proposal.

## Success criteria

- A test that issues two concurrent debits on one account and asserts exactly
  one commits and the final balance is correct.
- A test that submits two requests sharing an idempotency key concurrently and
  asserts one transaction row exists.
- Both tests fail if `@Version` or the unique index is removed — verified by
  temporarily removing each and observing the failure.
