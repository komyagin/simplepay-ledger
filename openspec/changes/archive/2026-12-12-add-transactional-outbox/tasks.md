# Tasks

## 1. Schema

- [x] 1.1 Add `outbox_events` table — done via the JPA entity and `ddl-auto: update`, matching the rest of the project; introducing Flyway is a separate decision
- [x] 1.2 Add the partial index on unpublished rows
- [x] 1.3 Change the ClickHouse table to `ReplacingMergeTree` ordered by `transaction_id`

## 2. Writer

- [x] 2.1 Add `OutboxEvent` entity and repository
- [x] 2.2 Insert the outbox row inside `TransferService.transfer`
- [x] 2.3 Insert the outbox row inside `AccountService.deposit`
- [x] 2.4 Remove the direct `eventProducer.publish` calls from both

## 3. Relay

- [x] 3.1 Implement the claim query with `FOR UPDATE SKIP LOCKED`
- [x] 3.2 Publish outside the claim transaction, mark on success
- [x] 3.3 Add `@EnableScheduling` and the scheduled poll method
- [x] 3.4 Log at error level with the row id when a publish fails

## 4. Consumer dedup

- [x] 4.1 Switch analytics aggregates to `FROM transactions FINAL`
- [x] 4.2 Verify a duplicate insert does not change `summary`, `daily`, or `top-accounts` — verified at the query level: with a duplicate present, a plain read reports 99 rows / 23610 while `FINAL` reports 98 / 23570

## 5. Tests

- [x] 5.1 Test: a transfer writes an outbox row in the same transaction as the balance change
- [x] 5.2 Test: rolling back the transfer leaves no outbox row
- [x] 5.3 Test: the relay publishes an unpublished row and marks it (second tick publishes nothing)
- [x] 5.4 Test: two relay instances do not publish the same row twice
- [x] 5.5 Test: publishing the same event twice leaves analytics aggregates unchanged
- [x] 5.6 Prove 5.5 is real: with plain `MergeTree` the duplicate is counted twice (2 rows, sum 80), and ClickHouse rejects `FINAL` outright — `Storage MergeTree doesn't support FINAL` — so keeping the old engine was never an option
- [x] 5.7 Test: a row with an unreadable payload is parked and the rows behind it still publish — found live, the mocked producer could never have caught it
- [x] 5.8 Test: a broker failure leaves the row claimable for the next tick instead of parking it
- [x] 5.9 Prove 5.7 is real: make the relay retry a poison row instead of parking it and confirm the test fails

## 6. Rollout

- [x] 6.1 Migrate the ClickHouse table to `ReplacingMergeTree` — done with the 98 existing rows copied across and verified, rather than dropped
- [x] 6.2 Watch the relay on the running stack and confirm the backlog drains — verified live: the malformed row that had been stalling the queue is now `parked` with its error recorded, and `pending = 0`
