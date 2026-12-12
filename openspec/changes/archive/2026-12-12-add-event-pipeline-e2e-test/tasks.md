# Tasks

## 1. Module

- [x] 1.1 `e2e-events` module: both applications started in one JVM against real
      PostgreSQL, Redis, Kafka and ClickHouse, with the test acting as an HTTP client
- [x] 1.2 ClickHouse schema and image read out of `k8s/clickhouse.yaml` rather than
      copied, so the test cannot pass against a schema or engine version production
      does not run (the test had drifted to 24.8 while production ran 25.8, and 25.8
      is the version whose default system-log settings caused a merge storm)
- [x] 1.3 Background merges stopped before inserting, so "two physical rows" does not
      depend on when ClickHouse felt like merging

## 2. Scenario

- [x] 2.1 A transfer made over HTTP appears in ClickHouse — the whole path: outbox,
      relay, broker, consumer, INSERT
- [x] 2.2 The duplicate is produced by un-publishing the outbox row and letting the
      real relay republish it, not by inserting a second row
- [x] 2.3 The duplicate's physical presence is confirmed before the collapsed count is
      checked, and `summary` reports each transaction once with expected turnover

## 3. Proof

- [x] 3.1 Mutation: remove `FINAL` from the analytics queries — fails, `summary`
      reports the physical row count instead of the transaction count
- [x] 3.2 Mutation: change the engine to plain `MergeTree` in the manifest — fails,
      with ClickHouse refusing `FINAL` outright. Worth stating precisely: this is
      caught by the engine rejecting the query, not by numbers doubling, because
      identical duplicates cannot survive a `ReplacingMergeTree` sort key. The
      pairing is therefore enforced from both sides — 3.1 covers the read, 3.2 the
      storage
- [x] 3.3 Mutation: point the analytics consumer at a different topic — fails on the
      first wait, which is what shows the data really travelled through Kafka rather
      than being written directly
- [x] 3.4 Both pipelines run the module: GitLab `test-event-pipeline` (pipeline 58)
      and GitHub Actions `build` (run 49028255930, "detected 43 tests across 13
      classes"), so a broken event path cannot deploy

## 4. Notes found while building it

- [x] 4.1 Two Spring Boot applications in one JVM share a classpath and both ship
      `application.yml`; each context has to be pointed at its own resources or the
      second reads the first's config
- [x] 4.2 `SpringApplicationBuilder.properties()` lands in `defaultProperties`, which
      is below `application.yml`. Overrides must be command-line arguments or they are
      silently ignored
- [x] 4.3 A deposit publishes an event too, so "one transfer means one row" was wrong
      by construction; expected values are derived from the table instead of hardcoded
- [x] 4.4 Gradle treats a test task as up-to-date when only a manifest changes, so a
      mutation to `k8s/` reported green without running. Mutations against resources
      need `--rerun-tasks`
