#!/usr/bin/env bash
# Build a distribution-signed TestFlight IPA without uploading.
# The IPA is for internal testers only. EXTERNAL=1 also allows external testers and a public link.
set -euo pipefail
cd "$(dirname "$0")/../ios"
export RUSTUP_TOOLCHAIN=1.95.0
[[ -f Config/Local.xcconfig ]] || { echo "Configure signing in ios/Config/Local.xcconfig first." >&2; exit 1; }
if [[ ! -d .build/devicehub/Rust/Artifacts/DeviceHubFFI.xcframework ]]; then
  python3 Scripts/bootstrap.py
  bash Scripts/build-native.sh
fi
[[ -d .build/sdk/WebRTC.xcframework ]] || bash Scripts/prepare-webrtc.sh
xcodegen generate --spec project.yml
out="$PWD/DerivedData/Internal"
mkdir -p "$out"
archive="$out/Sayofa.xcarchive"
internal_only=true
[[ "${EXTERNAL:-0}" == 1 ]] && internal_only=false
version="CURRENT_PROJECT_VERSION=${BUILD_NUMBER:-2}"
xcodebuild -project Sayofa.xcodeproj -scheme Sayofa -destination 'generic/platform=iOS' \
  -configuration Release -skipMacroValidation -derivedDataPath DerivedData -allowProvisioningUpdates \
  -archivePath "$archive" SAYOFA_SEED_GEMINI_KEY= SAYOFA_SEED_DEEPSEEK_KEY= \
  "$version" archive
app="$archive/Products/Applications/Sayofa.app"
for key in SayofaSeedGeminiKey SayofaSeedDeepSeekKey; do
  value=$(plutil -extract "$key" raw -o - "$app/Info.plist")
  [[ -z "$value" ]] || { echo "Refusing to export a seeded app." >&2; exit 1; }
done
cat > "$out/ExportOptions.plist" <<PLIST
<?xml version="1.0" encoding="UTF-8"?>
<plist version="1.0"><dict>
  <key>method</key><string>app-store-connect</string>
  <key>destination</key><string>export</string>
  <key>signingStyle</key><string>automatic</string>
  <key>testFlightInternalTestingOnly</key><$internal_only/>
  <key>manageAppVersionAndBuildNumber</key><false/>
</dict></plist>
PLIST
xcodebuild -exportArchive -archivePath "$archive" -allowProvisioningUpdates \
  -exportPath "$out/export" -exportOptionsPlist "$out/ExportOptions.plist"
