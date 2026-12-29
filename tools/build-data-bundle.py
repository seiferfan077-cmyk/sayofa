#!/usr/bin/env python3
"""Builds the signed data-channel bundle: payload.zip, manifest.json, then manifest.sig.

The manifest lists every file with its sha256 and byte count, the payload's own sha256 and size, the
package it is for and the version codes that can read it. The signature is made afterwards by
tools/sign-data-manifest.sh with the app's release key.

usage: build-data-bundle.py <payload-dir> <out-dir> --package P --min-code N --max-code N --seq N [--note TEXT]
"""
import argparse, hashlib, json, os, sys, zipfile, datetime

def sha256_bytes(b):
    return hashlib.sha256(b).hexdigest()

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("payload_dir")
    ap.add_argument("out_dir")
    ap.add_argument("--package", required=True)
    ap.add_argument("--min-code", type=int, required=True)
    ap.add_argument("--max-code", type=int, required=True)
    ap.add_argument("--seq", type=int, required=True)
    ap.add_argument("--note", default="")
    args = ap.parse_args()

    root = os.path.abspath(args.payload_dir)
    files = []
    for dirpath, _dirnames, filenames in os.walk(root):
        for name in sorted(filenames):
            full = os.path.join(dirpath, name)
            rel = os.path.relpath(full, root).replace(os.sep, "/")
            if not rel.startswith(("models/", "identity/", "assets/")):
                sys.exit("path outside the allowed roots: " + rel)
            data = open(full, "rb").read()
            files.append((rel, data))
    if not files:
        sys.exit("payload is empty")
    files.sort()

    os.makedirs(args.out_dir, exist_ok=True)
    zip_path = os.path.join(args.out_dir, "payload.zip")
    with zipfile.ZipFile(zip_path, "w", zipfile.ZIP_DEFLATED) as z:
        for rel, data in files:
            info = zipfile.ZipInfo(rel, date_time=(2026, 1, 1, 0, 0, 0))
            info.compress_type = zipfile.ZIP_DEFLATED
            info.external_attr = 0o644 << 16
            z.writestr(info, data)
    payload = open(zip_path, "rb").read()

    manifest = {
        "schema": 1,
        "packageName": args.package,
        "minVersionCode": args.min_code,
        "maxVersionCode": args.max_code,
        "payloadSha256": sha256_bytes(payload),
        "payloadBytes": len(payload),
        "files": [{"path": rel, "sha256": sha256_bytes(data), "bytes": len(data)} for rel, data in files],
        "issuedAt": datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "note": args.note,
        "seq": args.seq,
    }
    manifest_path = os.path.join(args.out_dir, "manifest.json")
    with open(manifest_path, "w", encoding="utf-8") as f:
        json.dump(manifest, f, ensure_ascii=False, indent=2)
        f.write("\n")
    print("payload.zip", len(payload), sha256_bytes(payload))
    for rel, data in files:
        print("file", rel, len(data), sha256_bytes(data))
    print("manifest.json", os.path.getsize(manifest_path), sha256_bytes(open(manifest_path, "rb").read()))

if __name__ == "__main__":
    main()
