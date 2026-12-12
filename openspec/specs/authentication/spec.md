# authentication Specification

## Purpose

Issues the credentials that every other capability depends on: registration,
login, and JWT issuance. `ledger-service` and `analytics-service` trust the
token produced here, so this spec is the security boundary for the whole system.

## Requirements

### Requirement: Registration

The system SHALL create a user from a username and password, and SHALL reject a
username that is already taken.

#### Scenario: Successful registration

- **WHEN** `POST /api/auth/register` is called with a new username and a
  password of at least 8 characters
- **THEN** the response is `201 Created`

#### Scenario: Duplicate username

- **WHEN** `POST /api/auth/register` is called with a username that already exists
- **THEN** the response is `409 Conflict`
- **AND** no second account is created

#### Scenario: Password too short

- **WHEN** `POST /api/auth/register` is called with a password shorter than the
  configured minimum
- **THEN** the response is `400 Bad Request`

### Requirement: Login

The system SHALL return a signed access token for correct credentials and SHALL
not distinguish, in a way observable to the client, between a wrong password and
an unknown user.

#### Scenario: Correct credentials

- **WHEN** `POST /api/auth/login` is called with valid credentials
- **THEN** the response is `200 OK`
- **AND** the body contains a non-empty `accessToken`

#### Scenario: Wrong password

- **WHEN** `POST /api/auth/login` is called with an existing username and a wrong
  password
- **THEN** the response is `401 Unauthorized`
- **AND** no token is issued

### Requirement: Token signing is asymmetric

The system SHALL sign tokens with an RSA private key (RS256) held only by
`auth-service`, and SHALL verify them with the matching public key. No service
other than the issuer holds material that can create an accepted token.

This replaces a shared HMAC secret. Under that scheme `ledger-service` could
verify tokens and also mint them, so compromising the service that moves money
also compromised authentication - the boundary the service split existed to draw.

The algorithm is named in code rather than derived from the key length, which is
how the previous scheme chose HS512 by accident.

#### Scenario: The verifier cannot mint

- **WHEN** an attacker holds everything `ledger-service` holds
- **THEN** they can verify a token
- **AND** they cannot produce one that would be accepted

#### Scenario: Algorithm is declared, not inferred

- **WHEN** a token is issued
- **THEN** the JWT header declares `RS256`
- **AND** the value does not depend on the length of a configuration string

#### Scenario: Keys are not in version control

- **WHEN** the repository is searched for signing key material
- **THEN** no private key is present, not even a test fixture
- **AND** test keypairs are generated at runtime
- **AND** the real pair arrives from `k8s/secrets.yaml`, which is generated locally

#### Scenario: A public key used as an HMAC secret is refused

- **WHEN** a token arrives whose header declares a symmetric algorithm and whose
  signature was made using the public key as that symmetric key
- **THEN** the request is rejected with `403 Forbidden`
- **AND** this holds because the verifier is given a `PublicKey`, not because the
  token was checked for a plausible algorithm name

### Requirement: Downstream services validate the token

`ledger-service` SHALL reject requests carrying a missing, malformed, or
wrongly-signed token before any business logic runs.

#### Scenario: Missing token

- **WHEN** `GET /api/accounts/my` is called with no `Authorization` header
- **THEN** the response is `403 Forbidden`

#### Scenario: Malformed token

- **WHEN** `GET /api/accounts/my` is called with an unparseable bearer token
- **THEN** the response is `403 Forbidden`
