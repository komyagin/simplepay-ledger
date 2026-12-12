#!/usr/bin/env bash
# Generate k8s/secrets.yaml with fresh random values.
#
# Refuses to overwrite an existing file: silently regenerating a signing key
# invalidates every issued token, and regenerating the Postgres password after
# the database has been initialised leaves the app unable to connect. If you
# really mean to rotate, delete the file first and re-apply deliberately.
#
# The JWT key is an RSA keypair, not a shared secret: auth-service signs with the
# private half and ledger-service verifies with the public half, so the service
# that moves money cannot mint tokens. Both halves live in one Secret because
# they are generated together; only the public half is mounted into the ledger.
set -euo pipefail

cd "$(dirname "$0")"
OUT=secrets.yaml

if [ -e "$OUT" ]; then
    echo "$OUT already exists - refusing to overwrite." >&2
    echo "To rotate on purpose: rm $OUT, run this again, then kubectl apply -f $OUT" >&2
    echo "and restart the deployments so they pick up the new values." >&2
    exit 1
fi

# 2048 rather than 4096: the signature travels in an Authorization header on
# every request, and 2048 is still the widely accepted floor. Bump it only if you
# also want to stop accepting tokens issued before the change.
priv=$(openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 2>/dev/null)
pub=$(printf '%s\n' "$priv" | openssl pkey -pubout 2>/dev/null)
pg=$(openssl rand -base64 24 | tr -d '/+=' | cut -c1-24)

if [ -z "$priv" ] || [ -z "$pub" ]; then
    echo "openssl did not produce a keypair (is openssl installed?)" >&2
    exit 1
fi

# A YAML block scalar needs every PEM line indented; a single line at the wrong
# column turns the key into a truncated string and the failure surfaces as an
# unparseable token far away from here.
indent() { printf '%s\n' "$1" | sed 's/^/    /'; }

umask 077
cat > "$OUT" <<EOF
apiVersion: v1
kind: Secret
metadata:
  name: simplepay-secrets
  namespace: simplepay
type: Opaque
stringData:
  # RSA private key (PKCS#8). Mounted into auth-service only.
  jwt-private-key: |
$(indent "$priv")
  # The matching public key. Mounted into every service that verifies tokens.
  jwt-public-key: |
$(indent "$pub")
  postgres-user: "simplepay"
  postgres-password: "${pg}"
EOF

chmod 600 "$OUT"
echo "wrote $OUT (mode 600). Apply with: kubectl apply -f k8s/secrets.yaml"
