# Design

## Approach

Testcontainers rather than H2. The whole point is to exercise real PostgreSQL
constraints — H2 does not reproduce unique-index behaviour under concurrency
faithfully, and a test that passes on H2 but not on Postgres is worse than none.

## Driving the race

A race that depends on thread interleaving is flaky and, worse, can pass forever
without ever racing. Two options, in order of preference:

1. **Deterministic barrier.** Use a `CyclicBarrier` so both threads reach the
   debit at the same instant, and repeat enough times that a missing lock fails
   with probability near one.
2. **Seam injection.** If the barrier proves unreliable through the JPA proxy
   layer, inject a latch between the read and the write in a test-only profile.

Option 1 first. Option 2 only if 1 proves flaky, and then documented as such.

## Proving the tests are real

Each race test must be shown to fail when its subject is removed:

- comment out `@Version` on `Account` → optimistic-lock test must fail
- drop the unique index in a throwaway migration → idempotency test must fail

Record the observed failure output in the PR. A concurrency test that has never
been seen to fail is not evidence of anything.

## Rejected alternatives

- **Mock the repository.** Proves nothing about the constraint being tested.
- **Rely on the e2e suite.** Sequential by construction; cannot produce a race.
- **Test only the happy path.** The current situation, described more politely.
