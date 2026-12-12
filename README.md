# SimplePay Ledger

A learning project: a small multi-service money-transfer system built to
practise the parts of backend engineering that are easy to fake in a tutorial
and hard to get right in practice — idempotency, concurrent balance updates,
event propagation, and a deployment loop you can actually iterate on.

It is **not** a payment system and must not be used with real money. There is no
audit trail, no double-entry ledger, no PCI concerns, and no security review.

**Stack:** Java 25 · Spring Boot 4 · Gradle · Spring Security + JWT · PostgreSQL
· Redis · Kafka · ClickHouse · Kubernetes (k3s) · ArgoCD · GitLab CI · Playwright

## Architecture

```
                 ┌────────────┐
  HTTP  ───────► │  Traefik   │  (ingress)
                 └─────┬──────┘
        ┌──────────────┼──────────────────┬─────────────────┐
        ▼              ▼                  ▼                 ▼
  /api/auth      /api/accounts     /api/transfers     /api/analytics
 ┌───────────┐  ┌────────────────────────────────┐  ┌─────────────────┐
 │   auth-   │  │         ledger-service         │  │   analytics-    │
 │  service  │  │  accounts, transfers,          │  │    service      │
 │ JWT issue │  │  idempotency                   │  │ Kafka consumer  │
 └─────┬─────┘  └──────┬─────────┬───────────────┘  └────────┬────────┘
       │               │         │                           │
       ▼               ▼         ▼                           ▼
  PostgreSQL      PostgreSQL    Kafka ─────────────────► ClickHouse
  (authdb)        (ledgerdb)   simplepay.transactions   simplepay.transactions
                       │
                       ▼
                  Redis (balance cache)
```

| Service | Port | Responsibility |
|---|---|---|
| `auth-service` | 8081 | Registration, login, JWT issuance (RS256, holds the private key) |
| `ledger-service` | 8082 | Accounts, transfers, idempotency, publishes events |
| `analytics-service` | 8083 | Kafka consumer → ClickHouse, analytical queries |
| `web-ui` | 80 | Minimal React client |

### Design decisions worth pointing at

These are the choices I would defend in review, and the reason the project
exists.

- **Idempotent transfers.** `POST /api/transfers` requires an
  `Idempotency-Key` header. The guarantee is a lookup by key plus a `UNIQUE`
  constraint in Postgres. The lookup alone would let two concurrent retries both
  pass; the database constraint is what actually guarantees it. Redis is *not*
  involved in idempotency — an earlier version of this README claimed it was,
  and that was wrong. A dead `IdempotencyService` class implied otherwise and has
  been deleted; `IdempotencyConstraintTest` pins the real mechanism.
- **Optimistic locking on balances.** `Account` carries a JPA `@Version` column,
  so two concurrent debits on the same account cannot silently overwrite each
  other. One of them gets an `OptimisticLockException` instead of a wrong balance.
- **Money as `BigDecimal`, never `double`.**
- **Redis is an optimisation, not a dependency.** The balance cache is
  cache-aside with a 30 s TTL, and every Redis call is best-effort: a failure
  logs and falls back to Postgres. This matters more than it looks, because
  eviction runs *inside* the transfer transaction — a Redis outage that was
  allowed to throw would stop money moving. The accepted trade is a balance that
  can be up to 30 s stale after a failed eviction, instead of a ledger that
  refuses to work.
- **Same-currency transfers only.** Multi-currency is deliberately out of scope;
  the request is rejected with an explicit error rather than silently
  approximating an exchange rate.
- **Secrets are not in git.** `k8s/secrets.yaml` is generated locally and
  gitignored, and ArgoCD deliberately does not manage that Secret — you create it
  once with `k8s/gen-secrets.sh`, and a `git push` can never overwrite or delete
  it. The services refuse to start rather than falling back to a committed
  default, so a missing secret is a crash on boot, not a silently forgeable token.

## Requirements

- JDK 25
- Docker with Compose v2, or a Kubernetes cluster
- `kubectl` + `argocd` (only for the Kubernetes path)

## Quick start

```bash
git clone <this-repo>
cd simplepay-ledger
./gradlew build
```

The Kubernetes manifests expect a Secret that is not committed. Generate one:

```bash
./k8s/gen-secrets.sh          # writes k8s/secrets.yaml, mode 600
kubectl apply -f k8s/secrets.yaml
```

Then deploy the platform components and services:

```bash
kubectl apply -f k8s/namespace.yaml
kubectl apply -k k8s/
```

The manifests point at images published by CI to
`ghcr.io/<owner>/<repository>/<service>` — on this repository that is
`ghcr.io/komyagin/simplepay-ledger/ledger-service` and so on. They are public, so
`kubectl apply -k k8s/` works without building anything. To build your own
instead, retag the four services to a registry you control:

```bash
# Inspect what you are about to change first:
grep -n "image:" k8s/*.yaml
# Then replace the prefix with your own registry:
sed -i 's#ghcr.io/komyagin/simplepay-ledger#registry.example.com/you/simplepay#g' k8s/*.yaml
```

### Talking to it

```bash
export BASE=http://localhost:8000     # your ingress address

# Register and log in
curl -X POST $BASE/api/auth/register -H 'Content-Type: application/json' \
  -d '{"username":"alice","password":"secret123"}'

TOKEN=$(curl -s -X POST $BASE/api/auth/login -H 'Content-Type: application/json' \
  -d '{"username":"alice","password":"secret123"}' | jq -r .accessToken)

# Open an account and fund it
curl -X POST $BASE/api/accounts -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' -d '{"currency":"RUB"}'

curl -X POST $BASE/api/accounts/<id>/deposit -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' -d '{"amount":1000.00}'

# Transfer. Repeating with the same Idempotency-Key returns the same
# transaction instead of moving money twice.
curl -X POST $BASE/api/transfers -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' -H 'Idempotency-Key: tx-001' \
  -d '{"fromAccountId":"...","toAccountId":"...","amount":100.00}'

# Analytics, served from ClickHouse
curl "$BASE/api/analytics/summary"
curl "$BASE/api/analytics/daily?days=7"
curl "$BASE/api/analytics/top-accounts?limit=5"
```

## Testing

```bash
./gradlew :ledger-service:test     # JVM tests, needs Docker for Testcontainers
cd e2e && npm ci && npx playwright test   # against a running stack, set BASE_URL
```

43 tests across 13 classes and five modules. The CI build reads the JUnit result
files and fails if fewer than 40 ran, because Gradle reports success for a test
task that found nothing and the log prints no counts of its own.

The JVM tests run against a real PostgreSQL in a container, not an in-memory
substitute, because the two properties they protect are a JPA `@Version` conflict
and a database `UNIQUE` index — neither of which an embedded database reproduces
faithfully.

Each test was checked by removing the thing it claims to protect and confirming
the failure — a test that has never been seen to fail is a guess:

| what it protects | mutation that makes it fail |
|---|---|
| lost update on a concurrent debit | delete `@Version` from `Account` → `committed=2 successes=2`, money appears from nowhere |
| idempotency under a race | drop `unique = true` from `idempotency_key` |
| a poison row is parked, not retried forever | make the relay retry instead of park → 2 tests fail |
| the relay claim does not block | drop `FOR UPDATE SKIP LOCKED` → `TooManyActualInvocations` |
| retries stop at `max-attempts` instead of blocking the queue forever | remove the bound → the exhaustion test fails |
| a permanently rejected record is parked at once | remove the classification → parked-on-first-attempt fails |
| a Redis outage does not stop money | let cache eviction propagate → `transfersStillSucceed` fails |
| the balance cache is actually read | always serve from the database → the stale-value assertion fails |
| a public key cannot be used as an HMAC secret | let the verifier pick the algorithm from the token header → the confusion test fails |
| tokens actually expire | drop `.expiration(...)` at the issuer → the zero-TTL test fails |
| the ClickHouse payload stays one row | restore the hand-built `String.format` → both hostile-input tests fail |
| analytics deduplicates before it counts | remove `FINAL` from the queries → `summary` reports the physical row count |
| the schema under test is the schema deployed | change the engine to `MergeTree` in `k8s/clickhouse.yaml` → ClickHouse refuses `FINAL` outright and the test fails |
| the event really travelled through Kafka | point the consumer at a different topic → the row never arrives |

The outbox relay is tested at both ends: a row whose payload cannot be parsed is
parked with the error recorded, while a broker failure leaves the row claimable.
That distinction is the whole point of the relay — unreadable data will never
become readable on retry, so retrying it forever blocks the queue behind it.

Covered at their own level now: token issuance and expiry in `auth-service`, the
ClickHouse payload in `analytics-service`, key parsing in `common-security`. The
`e2e-events` module runs both services against a real broker and a real ClickHouse,
so the path from a committed transfer to a deduplicated analytics row is covered
end to end rather than inferred from two halves.

## Observability

Every service exposes `/actuator/prometheus` and a `ServiceMonitor`, so
kube-prometheus-stack picks them up without extra configuration. The
`k8s/grafana-dashboard.yaml` ConfigMap makes an "Overview" dashboard appear in
Grafana automatically.

Only `health`, `info` and `prometheus` are exposed over HTTP, so
`/actuator/metrics/<name>` returns 404 — a metric is read from
`/actuator/prometheus` by its Prometheus name (`simplepay.outbox.parked` appears
as `simplepay_outbox_parked`). Narrowing the exposure is the right default; it
just means the per-metric JSON endpoint is not the way to check one.

Custom metrics worth alerting on:

| metric | meaning |
|---|---|
| `simplepay_outbox_parked` | outbox rows that will never publish without an operator; any sustained non-zero value is an action item |

## CI/CD

`.github/workflows/ci.yml` runs on every push and PR:

1. **secret-scan** — gitleaks over the full history, before anything expensive runs;
2. **build** — `./gradlew build`, which includes the Testcontainers suite;
3. **images** — builds all four service images, and on `main` publishes them to
   ghcr under this repository's namespace.

The development repository is private and uses a GitLab pipeline instead: it runs
the same tests, builds images for a home-lab registry, restarts the deployments,
waits for rollout, and then runs Playwright against the freshly deployed stack.
`k8s/` is synchronised by ArgoCD from `main` (`argocd/application.yaml`).

The deployment loop is deliberately synchronous: the pipeline waits for rollout
completion before testing, so a green pipeline means the new code is actually
live.

## Known gaps

Stated plainly, because these are the next work items:

- `auth-service` has no test of its own HTTP flow against a real database:
  registration, login and password hashing are exercised by the Playwright suite
  against a deployed stack, not in the JVM suite. The e2e module mints tokens
  directly rather than going through the issuer.
- The end-to-end test asserts the `summary` endpoint. `daily` and `top-accounts`
  use the same `FINAL` pattern but are checked only by the test's own queries, not
  through their endpoints, so a `FINAL` dropped from those two specifically would
  not be caught.
- Parked outbox rows are surfaced by a metric and released by hand:
  `update outbox_events set failed_at = null where id = ?`. There is no automated
  replay, and no alert wired up in this repository — the gauge exists, pointing it
  at something is left to whoever deploys this.
- No double-entry bookkeeping; balances are mutated in place.
- No multi-currency, no fees, no rounding policy beyond `BigDecimal` scale.
- The balance cache can serve a value up to the TTL stale if eviction failed
  during a Redis outage. Bounded and deliberate, but it is a real staleness window
  rather than a theoretical one.

## Security

Found something that lets someone forge a token, read another user's balances,
or move money they do not own? Use [private vulnerability
reporting](SECURITY.md) rather than a public issue. The same file lists what is
deliberately out of scope, so documented simplifications are not filed as
findings.

## License

MIT — see [LICENSE](LICENSE).
