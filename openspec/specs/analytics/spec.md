# analytics Specification

## Purpose

Projects transfer events from Kafka into ClickHouse and answers analytical
queries from there. It exists to make the event path real rather than decorative:
a consumer, a column store, and eventual consistency.

## Requirements

### Requirement: Transfer events are consumed into ClickHouse

The system SHALL consume from the `simplepay.transactions` topic and insert one
row per event into a `ReplacingMergeTree` keyed on `transaction_id`.

#### Scenario: Transfer becomes queryable

- **WHEN** a transfer completes and the consumer has processed its event
- **THEN** the transaction appears in ClickHouse
- **AND** `GET /api/analytics/summary` reflects it

#### Scenario: Consumption is eventually consistent

- **WHEN** a transfer has just committed
- **THEN** analytics may lag by the consumer's poll interval
- **AND** callers must not treat an immediate read as authoritative

### Requirement: Analytical queries

The system SHALL expose aggregate views over the projected data.

#### Scenario: Summary

- **WHEN** `GET /api/analytics/summary` is called
- **THEN** the response reports transaction count and total turnover

#### Scenario: Daily series

- **WHEN** `GET /api/analytics/daily?days=7` is called
- **THEN** the response reports per-day aggregates for the requested window

#### Scenario: Top accounts

- **WHEN** `GET /api/analytics/top-accounts?limit=5` is called
- **THEN** the response ranks accounts by activity, limited to `limit`

### Requirement: Analytics is read-only with respect to balances

The system SHALL NOT let any analytics endpoint change a balance.

#### Scenario: No write path

- **WHEN** the analytics service's dependencies are reviewed
- **THEN** it holds no write access to the ledger database

### Requirement: Duplicate events do not change aggregates

The system SHALL store one logical row per `transaction_id` and SHALL compute
aggregates over deduplicated data, so that redelivery of the same event leaves
every reported number unchanged.

#### Scenario: Same event inserted twice

- **WHEN** an event for a transaction already present is inserted again
- **THEN** `summary`, `daily`, and `top-accounts` report the same values as a
  single insert

#### Scenario: Dedup is not instantaneous

- **WHEN** a duplicate has been inserted but ClickHouse has not merged the parts
- **THEN** aggregate queries still return deduplicated results
- **AND** this relies on reading with `FINAL` rather than on merge timing

#### Scenario: Redelivery is produced, not simulated

- **WHEN** the end-to-end test needs a duplicate
- **THEN** it un-publishes the outbox row and lets the real relay send it again
- **AND** the replay path is part of what the test covers, because a test that
  inserted a second row directly would pass while the actual replay path was
  broken

#### Scenario: The duplicate is shown to be physically present

- **WHEN** the duplicate has been redelivered and background merges are stopped
- **THEN** the test confirms the physical row count exceeds the distinct
  transaction count before asserting that the endpoint reports each transaction
  once
- **AND** the schema and the ClickHouse image under test are read from the
  deployment manifest, so the engine exercised is the engine deployed
