#!/bin/bash
# Negative tests for tools/verify-data-manifest.sh.
#
# The verifier is the gate between a downloaded bundle and the app installing it, so the test that
# matters is the one where the gate has to say NO. A test that only proves a good signature passes
# would still be green if the script always printed VERIFIED.
#
# Everything here is generated in a throwaway temp dir: two keystores, two keys, one manifest.
# No real keystore, no real password, nothing committed, no network, no Android SDK.
#
#
# exit codes (what each one means to a caller, so CI does not read a config failure as a rejection):
#   0  every case behaved as required
#   1  at least one case did not behave as required (this script)
#   2  the harness could not run: missing verifier, or keytool/openssl not installed
# The verifier under test answers:
#   0  VERIFIED  - the signature matches the manifest
#   6  REJECTED  - the signature does not match (this is a result, not an error)
#   1  could not verify at all (missing or wrong keystore password, missing alias, no env)
# usage: tools/test-verify-data-manifest.sh
set -uo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
VERIFY="$ROOT/tools/verify-data-manifest.sh"
[ -x "$VERIFY" ] || { echo "missing or not executable: $VERIFY" >&2; exit 2; }
for bin in keytool openssl; do
  command -v "$bin" >/dev/null 2>&1 || { echo "required tool not found: $bin" >&2; exit 2; }
done

TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
PASS=0
FAIL=0

ok()   { PASS=$((PASS+1)); printf 'PASS  %s\n' "$1"; }
bad()  { FAIL=$((FAIL+1)); printf 'FAIL  %s\n' "$1"; }

# make_keystore <path> <password>
make_keystore() {
  keytool -genkeypair -noprompt -alias sayofa -keyalg RSA -keysize 2048 -validity 1 \
    -dname "CN=test-only, O=not-a-real-key" -storetype PKCS12 \
    -keystore "$1" -storepass "$2" -keypass "$2" >/dev/null 2>&1
}

# run_verify <expected-exit> <expected-stdout-token> <label> <keystore> <manifest> <sig>
run_verify() {
  local want_code="$1" want_token="$2" label="$3" ks="$4" man="$5" sig="$6" out code
  out="$(SIGNING_KEYSTORE_PATH="$ks" SIGNING_STORE_PASSWORD=testpass SIGNING_KEY_ALIAS=sayofa \
         "$VERIFY" "$man" "$sig" 2>&1)"
  code=$?
  if [ "$code" -ne "$want_code" ]; then
    bad "$label (exit $code, wanted $want_code; output: $(printf '%s' "$out" | tr '\n' ' '))"
    return
  fi
  case "$out" in
    *"$want_token"*) ok "$label (exit $code, '$want_token')" ;;
    *) bad "$label (exit $code ok but output lacks '$want_token': $(printf '%s' "$out" | tr '\n' ' '))" ;;
  esac
}

KS_A="$TMP/a.p12"; KS_B="$TMP/b.p12"; PW=testpass
make_keystore "$KS_A" "$PW" || { echo "could not create test keystore A" >&2; exit 2; }
make_keystore "$KS_B" "$PW" || { echo "could not create test keystore B" >&2; exit 2; }

MAN="$TMP/manifest.json"
cat > "$MAN" <<'JSON'
{"seq":7,"min_code":1,"max_code":9999999,"files":[{"path":"data/a.json","bytes":12,"sha256":"0000000000000000000000000000000000000000000000000000000000000000"}]}
JSON

# Sign with A only. The test never signs with the key it verifies against for the tampered cases,
# so a REJECTED result cannot be an accident of the signing step.
SIGN="$ROOT/tools/sign-data-manifest.sh"
SIG_A="$TMP/manifest.sig"
SIGNING_KEYSTORE_PATH="$KS_A" SIGNING_STORE_PASSWORD="$PW" SIGNING_KEY_ALIAS=sayofa \
  "$SIGN" "$MAN" "$SIG_A" >/dev/null 2>&1 || { echo "sign step failed; cannot test the verifier" >&2; exit 2; }

echo "== positive control =="
run_verify 0 VERIFIED "signed manifest verifies" "$KS_A" "$MAN" "$SIG_A"
echo
echo "== negative cases (the gate must say NO) =="

# 1. one byte changed inside a value, still valid JSON: the signature no longer covers the content
cp "$MAN" "$TMP/tampered.json"
python3 - "$TMP/tampered.json" <<'PY'
import json, sys
p = sys.argv[1]
d = json.load(open(p))
d["files"][0]["bytes"] = 13          # 12 -> 13, one character
json.dump(d, open(p, "w"), separators=(",", ":"))
PY
run_verify 6 REJECTED "content changed after signing is rejected" "$KS_A" "$TMP/tampered.json" "$SIG_A"

# 2. same length, same JSON shape, different value: catches a verifier that compares sizes or parses
cp "$MAN" "$TMP/samesize.json"
sed 's/"seq":7/"seq":8/' "$MAN" > "$TMP/samesize.json"
run_verify 6 REJECTED "same-size edit is rejected" "$KS_A" "$TMP/samesize.json" "$SIG_A"

# 3. byte appended to the manifest (prefix unchanged): signature is over the whole file
cp "$MAN" "$TMP/appended.json"; printf '\n' >> "$TMP/appended.json"
run_verify 6 REJECTED "trailing byte after signing is rejected" "$KS_A" "$TMP/appended.json" "$SIG_A"

# 4. signature made by a different key
SIG_B="$TMP/other.sig"
SIGNING_KEYSTORE_PATH="$KS_B" SIGNING_STORE_PASSWORD="$PW" SIGNING_KEY_ALIAS=sayofa \
  "$SIGN" "$MAN" "$SIG_B" >/dev/null 2>&1
run_verify 6 REJECTED "signature from another key is rejected" "$KS_A" "$MAN" "$SIG_B"

# 5. truncated signature
head -c 64 "$SIG_A" > "$TMP/trunc.sig"
run_verify 6 REJECTED "truncated signature is rejected" "$KS_A" "$MAN" "$TMP/trunc.sig"

# 6. empty signature file
: > "$TMP/empty.sig"
run_verify 6 REJECTED "empty signature is rejected" "$KS_A" "$MAN" "$TMP/empty.sig"

# 7. swapped signature: right key, wrong manifest
cp "$MAN" "$TMP/other-manifest.json"; sed 's/"seq":7/"seq":9/' "$MAN" > "$TMP/other-manifest.json"
run_verify 6 REJECTED "signature from a different manifest is rejected" "$KS_A" "$TMP/other-manifest.json" "$SIG_A"

echo
echo "== missing configuration must not pass =="
out="$(SIGNING_STORE_PASSWORD="$PW" "$VERIFY" "$MAN" "$SIG_A" 2>&1)"; code=$?
if [ "$code" -eq 1 ] && [ "${out#*SIGNING_KEYSTORE_PATH}" != "$out" ]; then
  ok "no keystore path: exit $code and names SIGNING_KEYSTORE_PATH"
else
  bad "no keystore path: exit $code, output: $(printf '%s' "$out" | tr '\n' ' ')"
fi

out="$(SIGNING_KEYSTORE_PATH="$KS_A" "$VERIFY" "$MAN" "$SIG_A" 2>&1)"; code=$?
if [ "$code" -eq 1 ] && [ "${out#*SIGNING_STORE_PASSWORD}" != "$out" ]; then
  ok "no store password: exit $code and names SIGNING_STORE_PASSWORD"
else
  bad "no store password: exit $code, output: $(printf '%s' "$out" | tr '\n' ' ')"
fi

out="$(SIGNING_KEYSTORE_PATH="$KS_A" SIGNING_STORE_PASSWORD="$PW" SIGNING_KEY_ALIAS=not-here \
       "$VERIFY" "$MAN" "$SIG_A" 2>&1)"; code=$?
if [ "$code" -eq 1 ] && [ "${out#*VERIFIED}" = "$out" ]; then
  ok "alias not in keystore: exit $code and never prints VERIFIED"
else
  bad "alias not in keystore: exit $code, output: $(printf '%s' "$out" | tr '\n' ' ')"
fi

# the case that matters for CI: a wrong password is "could not verify", not "rejected".
out="$(SIGNING_KEYSTORE_PATH="$KS_A" SIGNING_STORE_PASSWORD=wrong-password SIGNING_KEY_ALIAS=sayofa \
  "$VERIFY" "$MAN" "$SIG_A" 2>&1)"; code=$?
if [ "$code" -eq 1 ] && [ "${out#*VERIFIED}" = "$out" ] && [ "${out#*REJECTED}" = "$out" ]; then
  ok "wrong keystore password: exit 1 (could not verify), never 6 (rejected)"
else
  bad "wrong keystore password: exit $code, wanted 1; output: $(printf '%s' "$out" | tr '\n' ' ')"
fi

out="$(SIGNING_KEYSTORE_PATH="$TMP/does-not-exist.p12" SIGNING_STORE_PASSWORD="$PW" SIGNING_KEY_ALIAS=sayofa \
  "$VERIFY" "$MAN" "$SIG_A" 2>&1)"; code=$?
if [ "$code" -eq 1 ] && [ "${out#*VERIFIED}" = "$out" ] && [ "${out#*REJECTED}" = "$out" ]; then
  ok "missing keystore file: exit 1 (could not verify), never 6 (rejected)"
else
  bad "missing keystore file: exit $code, wanted 1; output: $(printf '%s' "$out" | tr '\n' ' ')"
fi

echo
printf '== %d passed, %d failed ==\n' "$PASS" "$FAIL"
[ "$FAIL" -eq 0 ]
