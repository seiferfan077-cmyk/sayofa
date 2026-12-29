#!/bin/bash
# Signs the data-channel manifest with the app's own release key, so the app can verify it against the
# certificate it was installed with. Nothing secret is written to a tracked file: the keystore is opened
# in a temporary PKCS12 copy that is deleted before the script exits.
#
# usage: tools/sign-data-manifest.sh <manifest.json> <output.sig>
set -euo pipefail
MANIFEST="${1:?usage: sign-data-manifest.sh <manifest.json> <output.sig>}"
OUT="${2:?usage: sign-data-manifest.sh <manifest.json> <output.sig>}"
: "${SIGNING_KEYSTORE_PATH:?SIGNING_KEYSTORE_PATH is not set}"
: "${SIGNING_STORE_PASSWORD:?SIGNING_STORE_PASSWORD is not set}"
ALIAS="${SIGNING_KEY_ALIAS:-sayofa}"
KEY_PASS="${SIGNING_KEY_PASSWORD:-$SIGNING_STORE_PASSWORD}"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
keytool -importkeystore -noprompt \
  -srckeystore "$SIGNING_KEYSTORE_PATH" -srcstorepass "$SIGNING_STORE_PASSWORD" -srcalias "$ALIAS" \
  -destkeystore "$TMP/key.p12" -deststoretype PKCS12 -deststorepass "$KEY_PASS" -destkeypass "$KEY_PASS" >/dev/null 2>&1
openssl pkcs12 -in "$TMP/key.p12" -nocerts -nodes -passin "pass:$KEY_PASS" -out "$TMP/key.pem" >/dev/null 2>&1
openssl dgst -sha256 -sign "$TMP/key.pem" -out "$OUT" "$MANIFEST"
echo "signed: $OUT ($(stat -c%s "$OUT") bytes)"
