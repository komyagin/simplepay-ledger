# Delta: transfers

## MODIFIED Requirements

### Requirement: Completed transfers are recorded in an outbox

The existing requirement covered at-least-once delivery, parking unreadable rows,
and leaving broker failures retryable. Three scenarios are added:

- **Retries are bounded, because an unbounded retry is an unbounded block** — after
  `simplepay.outbox.max-attempts` a row is parked and later rows publish. The cost
  is stated rather than hidden: a long outage parks the backlog head, and releasing
  it is one `UPDATE`.
- **A record the broker will always reject is parked at once** — too-large or
  unserialisable records do not burn the retry budget. The classification is
  deliberately narrow, because parking something that would have gone through is
  the worse error.
- **Parked rows are visible, not just logged** — the count is a metric, and
  `attempts` counts publish attempts only.
