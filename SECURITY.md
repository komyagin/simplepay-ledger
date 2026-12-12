# Security policy

This is a learning project, not a hosted service. There is no production, no
user data, and no public instance to test against.

## Reporting a vulnerability

Use **private vulnerability reporting** on this repository
(Security → Report a vulnerability). It reaches only the maintainer and keeps the
details out of public issues until a fix exists.

Please do not open a public issue for anything that lets an attacker forge a
token, read another user's data, or move money they do not own. Ordinary bugs,
even bad ones, are fine as regular issues.

## What is in scope

- Authentication and authorisation: JWT issuance and verification, and the rule
  that a user may only address their own accounts.
- The transfer invariants: no negative balances, no lost updates under
  concurrency, and idempotency of a retried transfer.
- Injection into the ClickHouse or PostgreSQL paths.
- Anything that makes the published images unsafe to run.

## What is not a vulnerability

These are deliberate scope decisions, documented in the README, not oversights:

- **No double-entry bookkeeping.** Balances are mutated in place. This is a
  teaching simplification; the project does not claim accounting correctness.
- **Single currency, no fees, no rounding policy** beyond `BigDecimal` scale.
- **At-least-once event delivery.** Consumers deduplicate; the guarantee is
  stated in the specification rather than being exactly-once.
- **Self-hosted deployment with your own keys.** The manifests require
  `k8s/gen-secrets.sh`; the services refuse to start rather than falling back to a
  committed default, so a missing key is a crash on boot, not a forgeable token.

## Notes for anyone deploying this

- Generate fresh keys with `k8s/gen-secrets.sh`; never reuse an example value.
- Tokens are signed RS256. `auth-service` gets `JWT_PRIVATE_KEY`; every other
  service gets `JWT_PUBLIC_KEY`. That split is the point: compromising the service
  that moves money does not let an attacker mint tokens. Rotating the pair
  invalidates every issued token, so roll the issuer and the verifiers together.
- The verifier is deliberately given a `PublicKey` rather than an algorithm name.
  That is what makes a token declaring `alg=HS256` — signed with the public key
  used as an HMAC secret, the classic confusion attack — fail. A test asserts it,
  because the defence is a property of how the parser is built and would vanish in
  a tidy-up.
- The ClickHouse, Kafka, Postgres and Redis manifests are single-node and
  unauthenticated by design. They are meant for a private network, not the
  internet.
