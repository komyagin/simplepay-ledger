# Tasks

## 1. Bounded retry

- [x] 1.1 `simplepay.outbox.max-attempts` (default 10) parks a row past the limit
      and lets the rows behind it publish
- [x] 1.2 Park permanently-rejected records on the first attempt, with a short and
      deliberately conservative classification list
- [x] 1.3 Stop `park()` counting as a publish attempt

## 2. Operability

- [x] 2.1 `simplepay.outbox.parked` gauge over parked-row count
- [x] 2.2 Release procedure documented where the config lives, not only in a log line

## 3. Proof

- [x] 3.1 Test: a row that never publishes is parked and the row behind it goes out
- [x] 3.2 Test: a too-large record is parked on the first attempt
- [x] 3.3 Mutation: remove the bound and the classification - both tests fail
- [x] 3.4 Existing test still holds: one transient failure does not park the row
