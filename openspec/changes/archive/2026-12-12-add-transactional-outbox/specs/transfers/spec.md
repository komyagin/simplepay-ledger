# Delta: transfers

## REMOVED Requirements

### Requirement: Completed transfers are published to Kafka

**Reason**: the requirement documented the gap as behaviour. Its only scenario,
"Event loss window", stated that a process dying between the commit and the
publish loses the analytics event and called it a known gap. Closing the gap
means the requirement itself no longer describes the system, so it is removed
rather than modified - keeping the scenario would assert a bug that no longer
exists.

**Migration**: see the added requirement "Completed transfers are recorded in an
outbox". The delivery guarantee moves from at-most-once to at-least-once, which
consumers must tolerate; see the analytics spec.

## ADDED Requirements

### Requirement: Completed transfers are recorded in an outbox

The system SHALL record each completed transfer in an outbox table within the
same database transaction as the balance change, and SHALL publish it from that
table asynchronously. The delivery guarantee is at-least-once: an event may be
published more than once, and consumers must tolerate that.

#### Scenario: Crash after commit does not lose the event

- **WHEN** the process dies after the transfer commits but before Kafka receives
  the event
- **THEN** the outbox row still exists unpublished
- **AND** a later relay run publishes it

#### Scenario: Rollback leaves no event

- **WHEN** a transfer fails and its transaction rolls back
- **THEN** no outbox row exists for it
- **AND** nothing is published

#### Scenario: Duplicate publication is possible

- **WHEN** the relay publishes a row and dies before marking it
- **THEN** the row is published again on the next run
- **AND** no downstream aggregate changes as a result

#### Scenario: An unreadable row cannot stall the queue

- **WHEN** an outbox row's payload cannot be deserialized
- **THEN** the row is parked with the error recorded
- **AND** rows after it continue to be published

#### Scenario: A broker outage does not consume events

- **WHEN** the broker rejects a publish
- **THEN** the row stays claimable and is retried on a later run
- **AND** it is not parked, because the failure is not the row's
