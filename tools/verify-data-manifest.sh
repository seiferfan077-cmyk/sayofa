#!/bin/bash
# Checks a manifest signature against the app certificate's public key, from the keystore.
# usage: tools/verify-data-manifest.sh <manifest.json> <manifest.sig>
set -euo pipefail
MANIFEST="${1:?usage: verify-data-manifest.sh <manifest.json> <manifest.sig>}"
SIG="${2:?usage: verify-data-manifest.sh <manifest.json> <manifest.sig>}"
: "${SIGNING_KEYSTORE_PATH:?SIGNING_KEYSTORE_PATH is not set}"
ALIAS="${SIGNING_KEY_ALIAS:-sayofa}"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
keytool -exportcert -rfc -keystore "$SIGNING_KEYSTORE_PATH" -alias "$ALIAS" \
  -storepass "${SIGNING_STORE_PASSWORD:?SIGNING_STORE_PASSWORD is not set}" -file "$TMP/cert.pem" >/dev/null 2>&1
openssl x509 -in "$TMP/cert.pem" -pubkey -noout > "$TMP/pub.pem"
if openssl dgst -sha256 -verify "$TMP/pub.pem" -signature "$SIG" "$MANIFEST" >/dev/null 2>&1; then
  echo "VERIFIED"
else
  echo "REJECTED"; exit 6
fi
