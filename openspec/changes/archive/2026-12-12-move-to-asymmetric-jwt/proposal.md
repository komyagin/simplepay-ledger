# Move token signing to an asymmetric key

## Why

`auth-service` and `ledger-service` shared one HMAC secret. That means the ledger
could verify tokens and also mint them, so any compromise of the service that
moves money was also a compromise of authentication - which is the exact boundary
the split into two services was meant to draw. It was listed as a known gap rather
than discovered late; it is fixed here because the fix is small and the property is
worth more than the effort.

## What changes

- `auth-service` signs with an RSA private key, algorithm named explicitly (RS256)
  rather than inferred from a key length the way HS512 was chosen by accident.
- `ledger-service` verifies with the public half only.
- Key parsing lives in a new `common-security` module: the parser must agree between
  signer and verifier, and two copies is how you get a failure that appears only in
  the environment where the halves came from different revisions.
- `k8s/gen-secrets.sh` generates a keypair; the manifests inject the matching half
  into each service.
- Test keypairs are generated at runtime. No private key is committed, not even a
  throwaway, so gitleaks keeps treating a PEM block as a finding.

## Outcomes

- A token declaring `alg=HS256`, signed with the public key used as an HMAC secret,
  is refused. This is a property of `verifyWith(PublicKey)` and is pinned by a test
  that fails if the verifier is changed to pick the algorithm from the header.
- Compromising the ledger yields the ability to verify, not to issue.
