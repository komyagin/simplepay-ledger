# Tasks

## 1. Test infrastructure

- [x] 1.1 Add Testcontainers PostgreSQL and JUnit 5 to `ledger-service` test scope (Spring Boot 4 no longer manages the Testcontainers version, so the BOM is explicit)
- [x] 1.2 Point the context at the container — done with `@DynamicPropertySource`, not a static yaml: a file cannot name a port Testcontainers assigns at runtime
- [x] 1.3 Rely on Testcontainers alone (one JVM-wide singleton pair, see `Containers`)

## 2. Optimistic locking

- [x] 2.1 Write a test that loads one account in two threads and debits both
- [x] 2.2 Assert exactly one commit succeeds and at least one attempt raises an optimistic-lock failure — the second half is what stops the test passing quietly when the race does not happen to land
- [x] 2.3 Assert the two balances still sum to the deposit, i.e. money is neither created nor destroyed
- [x] 2.4 Prove the test is real: removing `@Version` fails it with `committed=2 successes=2` — both debits commit and money appears from nowhere

## 3. Idempotency under concurrency

- [x] 3.1 Write a test that fires two transfers with the same key simultaneously
- [x] 3.2 Assert exactly one `Transaction` row exists for that key
- [x] 3.3 Prove the test is real: dropping `unique = true` from `idempotency_key` fails it

## 4. Boundaries

- [x] 4.1 Insufficient funds returns 422 and leaves both balances unchanged
- [x] 4.2 Cross-currency transfer is rejected with 400 before any write
- [x] 4.3 A transfer naming another user's account is rejected with 403

## 5. Wire into CI

- [x] 5.1 GitLab CI runs `:ledger-service:test` in its own stage with a JUnit report — the build jobs had been running with `-x test`, so the suite had never run in CI
- [x] 5.2 Ensure the GitHub Actions build runs them too — `./gradlew build` does run `:ledger-service:test`, but the log printed no counts and Gradle does not fail on an empty test task, so the build job now reads the JUnit XML and fails below 20 tests. Confirmed in CI: `detected 25 tests across 9 classes`
