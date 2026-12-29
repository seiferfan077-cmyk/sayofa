#!/bin/bash
# Builds, signs, checks and (only with --upload) publishes a data bundle to the channel.
#
# Dry run by default: it prints exactly which files are added, changed or removed compared with what is
# published now, and stops. Nothing is uploaded unless --upload is passed.
#
# usage: tools/publish-data-bundle.sh <payload-dir> --seq N --min-code N [--max-code N] [--note TEXT] [--upload]
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
PAYLOAD="${1:?usage: publish-data-bundle.sh <payload-dir> --seq N --min-code N [--upload]}"; shift
SEQ=""; MIN=""; MAX="9999999"; NOTE=""; UPLOAD="0"
while [ $# -gt 0 ]; do
  case "$1" in
    --seq) SEQ="$2"; shift 2;;
    --min-code) MIN="$2"; shift 2;;
    --max-code) MAX="$2"; shift 2;;
    --note) NOTE="$2"; shift 2;;
    --upload) UPLOAD="1"; shift;;
    *) echo "unknown option $1" >&2; exit 2;;
  esac
done
[ -n "$SEQ" ] && [ -n "$MIN" ] || { echo "--seq and --min-code are required" >&2; exit 2; }

REPO="seiferfan077-cmyk/sayofa-assistant-updates"
BASE="https://github.com/$REPO/releases/download/data-v1"
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT

python3 "$ROOT/tools/build-data-bundle.py" "$PAYLOAD" "$OUT" \
  --package com.sayofa.assistant --min-code "$MIN" --max-code "$MAX" --seq "$SEQ" --note "$NOTE"

echo
echo "== what changes against the published bundle =="
curl -sL -o "$OUT/published.json" "$BASE/manifest.json" || true
python3 - "$OUT/published.json" "$OUT/manifest.json" <<'PY'
import json, sys
old = json.load(open(sys.argv[1])) if __import__("os").path.getsize(sys.argv[1]) else {}
new = json.load(open(sys.argv[2]))
old_files = {f["path"]: f for f in old.get("files", [])}
new_files = {f["path"]: f for f in new.get("files", [])}
print("published seq:", old.get("seq"), "-> new seq:", new.get("seq"))
added = [p for p in new_files if p not in old_files]
changed = [p for p in new_files if p in old_files and new_files[p]["sha256"] != old_files[p]["sha256"]]
removed = [p for p in old_files if p not in new_files]
for p in added: print("  + added   ", p, new_files[p]["bytes"], "bytes")
for p in changed: print("  ~ changed ", p, old_files[p]["bytes"], "->", new_files[p]["bytes"], "bytes")
for p in removed: print("  - removed ", p)
if not (added or changed or removed): print("  (no file changes)")
PY

echo
echo "== signing =="
"$ROOT/tools/sign-data-manifest.sh" "$OUT/manifest.json" "$OUT/manifest.sig"
"$ROOT/tools/verify-data-manifest.sh" "$OUT/manifest.json" "$OUT/manifest.sig"

if [ "$UPLOAD" != "1" ]; then
  echo
  echo "dry run only. re-run with --upload to publish $OUT/{manifest.json,manifest.sig,payload.zip}"
  exit 0
fi

: "${GITHUB_TOKEN:?GITHUB_TOKEN is not set}"
echo
echo "== uploading =="
RID=$(curl -s -H "Authorization: Bearer $GITHUB_TOKEN" \
  "https://api.github.com/repos/$REPO/releases/tags/data-v1" | jq -r '.id // empty')
[ -n "$RID" ] || { echo "release data-v1 not found" >&2; exit 1; }
for a in $(curl -s -H "Authorization: Bearer $GITHUB_TOKEN" \
  "https://api.github.com/repos/$REPO/releases/$RID/assets" | jq -r '.[].id'); do
  curl -s -o /dev/null -X DELETE -H "Authorization: Bearer $GITHUB_TOKEN" \
    "https://api.github.com/repos/$REPO/releases/assets/$a"
done
for f in manifest.json manifest.sig payload.zip; do
  ct="text/plain"; [ "$f" = "payload.zip" ] && ct="application/zip"
  code=$(curl -s -o "$OUT/up.json" -w "%{http_code}" -X POST -H "Authorization: Bearer $GITHUB_TOKEN" \
    -H "Content-Type: $ct" --data-binary @"$OUT/$f" \
    "https://uploads.github.com/repos/$REPO/releases/$RID/assets?name=$f")
  echo "$f -> $code $(jq -r '.state // .message // ""' "$OUT/up.json")"
done
echo
echo "== verifying the published copies =="
for f in manifest.json manifest.sig payload.zip; do
  curl -sL -o "$OUT/dl_$f" "$BASE/$f"
  a=$(sha256sum "$OUT/$f" | cut -d' ' -f1); b=$(sha256sum "$OUT/dl_$f" | cut -d' ' -f1)
  [ "$a" = "$b" ] && echo "$f OK $a" || { echo "$f MISMATCH local=$a published=$b" >&2; exit 1; }
done
