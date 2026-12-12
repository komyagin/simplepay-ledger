# Transactional outbox for transfer events

## Why

`TransferService` publishes to Kafka after the database commit. If the process
dies between the commit and the publish, the transfer is permanent but the
analytics event never exists. The gap is small and therefore invisible in
testing and permanent in production: nobody notices a number that was never
counted.

The same gap exists in `AccountService.deposit`.

## What changes

Write the event into an `outbox_events` table inside the same database
transaction as the balance change. A relay polls unpublished rows, publishes
them, and marks them sent. A crash after commit but before publish now leaves a
row that the relay will pick up.

The delivery guarantee changes from **at-most-once** to **at-least-once**: a row
published but not yet marked can be sent twice. That is only safe if the consumer
is idempotent, and today it is not — ClickHouse uses plain `MergeTree`, so a
duplicate event is double-counted in every aggregate.

So this change has two halves and neither is optional:

1. ledger-service: outbox table, writer inside the transaction, polling relay.
2. analytics: ClickHouse table becomes `ReplacingMergeTree` keyed on
   `transaction_id`, and the aggregate queries deduplicate.

## Out of scope

- Exactly-once delivery (Kafka transactions with a transactional producer).
  At-least-once plus an idempotent consumer is the usual engineering answer and
  is what this project should demonstrate.
- Outbox ordering guarantees beyond per-aggregate order.

## Success criteria

- Killing the process after commit and before publish does not lose the event.
- Publishing the same event twice does not change any analytics aggregate.
- The relay survives a restart without re-sending already-marked rows.
