# Bound outbox retries and park what will never publish

## Why

The relay claims rows `order by id`. A row that is retried forever is therefore a
row that blocks every row behind it - found live when a hand-inserted malformed
row stalled the queue for as long as it sat there. Unreadable payloads were already
parked, but two cases were still retried without end:

- a broker that rejects one specific record permanently, e.g. a payload over
  `message.max.bytes`;
- a broker that is simply unavailable for longer than anyone is watching.

The second is the interesting one: from where the relay sits, "unavailable forever"
and "this row is poison" look identical.

## What changes

- `simplepay.outbox.max-attempts` (default 10) bounds retries. Past it, the row is
  parked and the queue moves.
- Failures that cannot be fixed by retrying - record too large, serialisation
  failure, `IllegalArgumentException` - park on the first attempt. The list is
  deliberately short: parking something that would have gone through is the worse
  error, so anything ambiguous stays retryable.
- Parked rows are a gauge (`simplepay.outbox.parked`), not only a log line. Parking
  is safe precisely because it is quiet; the metric is what makes it survivable.
- `park()` no longer increments `attempts`. Parking is a decision about a row, not
  another publish attempt, and counting it made `attempts` mean "attempts plus one"
  on exactly the rows an operator would read.

## Accepted cost

An outage longer than `max-attempts x poll-ms` parks the head of the backlog.
Releasing it is one `update outbox_events set failed_at = null where id = ?`. A
bounded queue that surfaces a problem beats an unbounded one that hides it.
