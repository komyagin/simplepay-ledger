# Tasks

## 1. Key handling

- [x] 1.1 Add `common-security` with PEM parsing for the private and public halves,
      tolerant of armour, CRLF and bare base64, and refusing an empty key at startup
      rather than booting a service that rejects everything
- [x] 1.2 Test the parser directly, including "a private key supplied where a public
      key is expected" - easy to get backwards when editing a Secret

## 2. Issuer and verifier

- [x] 2.1 `auth-service` signs RS256 with `JWT_PRIVATE_KEY`, algorithm named
- [x] 2.2 `ledger-service` verifies with `JWT_PUBLIC_KEY` only
- [x] 2.3 Both services refuse to start without their key - no committed default

## 3. Deployment

- [x] 3.1 `gen-secrets.sh` generates the pair and emits valid YAML block scalars
- [x] 3.2 Manifests inject the matching half into each service
- [x] 3.3 Live rollout: keys added to the Secret before the manifests referenced
      them, so no pod was ever created against a missing key
- [x] 3.4 The retired `jwt-secret` removed from the live Secret once nothing read
      it: a key that can still produce tokens an old deployment would accept has no
      reason to keep existing

## 4. Proof

- [x] 4.1 Algorithm-confusion test: public key used as an HMAC secret is rejected
- [x] 4.2 Mutation: make the verifier pick the algorithm from the token header and
      confirm 4.1 fails
- [x] 4.3 Issuer-side expiry test, mutation-proven by dropping `.expiration(...)`
- [x] 4.4 Live check: login issues RS256, balance read succeeds, and a token forged
      with the retired HMAC secret is rejected

      Verified against the running stack: `alg: RS256` in the issued header,
      `GET /api/accounts/my` 200, and tokens signed with the retired shared secret
      (both HS512 and HS256) rejected with 403. The confusion case was exercised
      live, not only in the suite.
