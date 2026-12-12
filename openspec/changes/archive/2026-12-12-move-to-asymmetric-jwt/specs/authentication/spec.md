# Delta: authentication

## MODIFIED Requirements

### Requirement: Token signing is asymmetric

Replaces "Token format and signing", which specified a shared HMAC key and an
algorithm derived from the key length.

The system SHALL sign tokens with an RSA private key (RS256) held only by
`auth-service`, and SHALL verify them with the matching public key. No service
other than the issuer holds material that can create an accepted token.

Scenarios added:

- **The verifier cannot mint** — holding everything the ledger holds grants the
  ability to verify, not to issue.
- **Algorithm is declared, not inferred** — the header says `RS256` regardless of
  key size.
- **Keys are not in version control** — including test fixtures, which are
  generated at runtime.
- **A public key used as an HMAC secret is refused** — the algorithm-confusion
  case, rejected because the verifier holds a `PublicKey`, not because the header
  was inspected.
