# Delta: analytics

## ADDED Requirements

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

## MODIFIED Requirements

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
