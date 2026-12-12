# Design

## Outbox table

```sql
create table outbox_events (
    id            bigserial primary key,
    aggregate_id  uuid         not null,
    topic         text         not null,
    payload       text         not null,
    created_at    timestamptz  not null default now(),
    published_at  timestamptz,
    attempts      integer      not null default 0,
    last_error    text,
    failed_at     timestamptz
);
create index outbox_unpublished on outbox_events (id)
    where published_at is null and failed_at is null;
```

`payload` is `text` rather than `jsonb`: Hibernate binds a `String` as VARCHAR
and PostgreSQL refuses the insert into a jsonb column, and nothing queries
inside the payload, so the typing would only add a failure mode.

`attempts` and `last_error` exist so a stuck row is diagnosable from the database
alone. `failed_at` is the parked state, described under failure handling.

The partial index keeps the relay's polling query cheap as the table grows.
Rows are kept after publishing rather than deleted: they are the audit trail for
"was this event ever sent", and pruning is a separate retention decision.

## Writer

`TransferService.transfer` and `AccountService.deposit` insert the outbox row
with the same `@Transactional` boundary as the balance change. No Kafka call
happens inside the transaction.

## Relay

```sql
select id, topic, payload from outbox_events
where published_at is null and failed_at is null
order by id
for update skip locked
limit 50;
```

`FOR UPDATE SKIP LOCKED` is what makes the relay safe to run in more than one
replica: two pollers never take the same row, and neither blocks the other. Each
batch is claimed in a short transaction, published outside it, then marked.

Failure handling splits into two classes, and conflating them is a bug that was
actually found running this system rather than in a test:

- **The payload cannot be read.** No retry can help. The row is *parked*
  (`failed_at` set, `last_error` recorded) and the relay moves on. Parking is not
  optional: the claim is `order by id`, so a row that is retried forever is a row
  that blocks every row behind it. A hand-inserted malformed row sat at the head of
  the live queue and was retried once a second, and nothing behind it could go out.
  The test suite passed the whole time, because a mocked producer never fails to
  parse anything.
- **The broker did not take the message.** The row stays claimable and the tick
  returns early rather than spending a publish timeout on every remaining row.
  Parking here would be wrong: a one-minute Kafka outage would silently convert
  into rows that need manual unparking, which is a worse failure than a backlog.

A permanently rejected message (too large, topic gone) therefore still needs
manual intervention. `attempts` and `last_error` make it findable, and clearing
`failed_at` releases a parked row. A dead-letter path is out of scope, but this is
the seam where one would go.

The blocking `publishAndAwait` inside the transaction is a deliberate trade. It
is what keeps the row lock for the duration of the publish, which is what stops a
second replica from sending the same row. The cost is a transaction open for as
long as the broker takes to acknowledge. That is bounded in practice: the first
failure aborts the batch and returns, so a dead broker costs one timeout per tick
rather than one per row. The alternative - a claim-then-publish split with a lease
timeout - removes the long transaction and adds a state machine that has to be
right. For one or two replicas the lock is the simpler correct answer.

Scheduling: `@Scheduled(fixedDelayString = "${simplepay.outbox.poll-ms:1000}")`.
Requires `@EnableScheduling` on the application class.

## Consumer idempotency

`ReplacingMergeTree` with `ORDER BY transaction_id` collapses duplicate inserts
during merges. Two consequences that are easy to get wrong:

- Merges are asynchronous, so an immediate `SELECT` can still see two rows.
  Aggregates must therefore read with `FINAL`, or deduplicate explicitly.
- `PARTITION BY toYYYYMM(created_at)` stays: the same transaction always lands in
  the same partition because `created_at` comes from the event, not from insert
  time, so dedup is not split across partitions.

Aggregate queries switch to `FROM transactions FINAL`. On a learning-scale table
the cost is irrelevant; correctness is the point.

## Why not Kafka transactions

A transactional producer would give exactly-once into Kafka but still needs the
outbox to survive a crash between commit and `commitTransaction()`, and it makes
the broker part of the database transaction. At-least-once with an idempotent
consumer is the more transferable lesson.
