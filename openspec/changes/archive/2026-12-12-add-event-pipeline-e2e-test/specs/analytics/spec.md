# Delta: analytics

## MODIFIED Requirements

### Requirement: Duplicate events do not change aggregates

The requirement itself is unchanged; what changes is that it is now demonstrated
rather than asserted. Two scenarios are added:

- **Redelivery is produced, not simulated** — the duplicate arrives by un-publishing
  the outbox row and letting the relay send it again, so the replay path is part of
  what is covered. A test that inserted a second row directly would pass while the
  actual replay path was broken.
- **The duplicate is shown to be physically present** — the count without `FINAL` is
  confirmed to be two before the count with `FINAL` is asserted to be one, with
  background merges stopped. Checking only the deduplicated number would pass
  against a plain `MergeTree`, and against a query that had lost `FINAL` whenever
  ClickHouse happened to merge.

The schema under test is read from the deployment manifest, so the engine the test
exercises is the engine that gets deployed.
