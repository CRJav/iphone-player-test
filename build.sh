#!/usr/bin/env bash
# Builds the unsigned iPhone app and packs it as build/PlayerTest-unsigned.ipa.
set -euo pipefail
cd "$(dirname "$0")"
xcodegen generate
# SWIFT_ENABLE_BATCH_MODE=NO: Xcode 27 has crashed optimizing the engine in Release without it.
xcodebuild archive -project PlayerTest.xcodeproj -scheme PlayerTest -configuration Release \
  -destination 'generic/platform=iOS' -archivePath build/PlayerTest.xcarchive \
  CURRENT_PROJECT_VERSION="${BUILD_NUMBER:-1}" \
  CODE_SIGNING_ALLOWED=NO CODE_SIGNING_REQUIRED=NO CODE_SIGN_IDENTITY="" \
  SWIFT_ENABLE_BATCH_MODE=NO -quiet
APP=build/PlayerTest.xcarchive/Products/Applications/PlayerTest.app
xcrun vtool -show-build "$APP/PlayerTest" | grep -E 'platform|minos'
# Every non-system library the app and its frameworks need must be inside it.
BINARIES=("$APP/PlayerTest")
for fw in "$APP"/Frameworks/*.framework; do BINARIES+=("$fw/$(basename "$fw" .framework)"); done
for lib in $(otool -L "${BINARIES[@]}" | awk '/@rpath/ && !/libswift/ {print $1}'); do
  test -e "$APP/Frameworks/${lib#@rpath/}" || { echo "missing from app: $lib"; exit 1; }
done
ls "$APP" "$APP/Frameworks"
mkdir -p build/Payload && cp -R "$APP" build/Payload/
(cd build && zip -qry PlayerTest-unsigned.ipa Payload)
ls -l build/PlayerTest-unsigned.ipa
