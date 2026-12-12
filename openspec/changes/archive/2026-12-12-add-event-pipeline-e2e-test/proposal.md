# Prove the event path end to end with real infrastructure

## Why

Every guarantee about events was checked in pieces. The ledger's suite proves the
outbox row is written and that the relay asks a producer to publish — with the
producer mocked. The analytics suite proves the INSERT payload is well-formed — as
a string. Neither proves the two services agree over a real broker, and that is
precisely the class of bug a mock cannot see: a serializer that only one side can
read, a topic name that drifted, a consumer group that never commits.

Deduplication was in the same position. The outbox is at-least-once, so a duplicate
is promised behaviour rather than an accident, and the only thing between a
duplicate and a wrong dashboard is `ReplacingMergeTree` plus `FINAL`. That had been
checked by hand once. "Checked once" is not a guarantee — removing `FINAL` from one
of the four analytics queries would have been invisible to every test in the
repository.

## What changes

- A new `e2e-events` module starts **both** applications in one JVM against four
  real containers — PostgreSQL, Redis, Kafka, ClickHouse — and behaves like a
  client: create accounts, fund one, transfer, then look for the row in ClickHouse.
- The duplicate is produced the way production produces it: the outbox row is put
  back into the state a crash between publish and commit leaves, and the real relay
  republishes it. The replay path is exercised, not assumed.
- The ClickHouse schema is read out of `k8s/clickhouse.yaml` instead of being
  copied into test resources. A copy would let the test pass while production ran a
  different engine, and the engine is the thing under test.
- Background merges are stopped before inserting. Otherwise ClickHouse may collapse
  the duplicate on its own schedule and "two rows without FINAL" would depend on
  merge timing.

## Outcomes

- The Kafka boundary between the two services is covered by a test, which was the
  last item in Known gaps that was only covered indirectly.
- Deduplication is asserted in the order that makes it meaningful: the duplicate's
  physical presence is confirmed first, and only then is the collapsed count
  checked. Asserting the collapsed count alone would pass with a plain `MergeTree`.
- `/api/analytics/summary` is asserted, not just a hand-written query, so dropping
  `FINAL` from the SQL in the controller fails the suite instead of quietly
  doubling reported turnover.
