#!/usr/bin/env bash
# Creates the downloadable APKs from the Gradle-signed release build.
# The stable asset names are used by the GitHub "latest release" links.
set -euo pipefail
cd "$(dirname "$0")/.."

if ! command -v java >/dev/null 2>&1; then
  if [ -n "${JAVA_HOME:-}" ]; then
    export PATH="$JAVA_HOME/bin:$PATH"
  else
    echo "java not found. Set JAVA_HOME or install JDK 17."
    exit 1
  fi
fi

SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}"
BT="${BUILD_TOOLS:-$SDK/build-tools/35.0.0}"
PROPS="signing/keystore.properties"
SIGNED="app/build/outputs/apk/release/app-release.apk"
UNSIGNED="app/build/outputs/apk/release/app-release-unsigned.apk"

for tool in "$BT/apksigner" "$BT/zipalign"; do
  [ -x "$tool" ] || { echo "Missing $tool (set ANDROID_HOME or BUILD_TOOLS)"; exit 1; }
done
if [ ! -f "$SIGNED" ] && [ ! -f "$UNSIGNED" ]; then
  echo "Build the release APK first: ./gradlew assembleRelease"
  exit 1
fi

if [ -f "$PROPS" ]; then
  KS="${RIDEDISTANCE_KEYSTORE:-$(sed -n 's/^storeFile=//p' "$PROPS")}"
  KS_PASS="${RIDEDISTANCE_STORE_PASS:-$(sed -n 's/^storePassword=//p' "$PROPS")}"
  ALIAS="${RIDEDISTANCE_KEY_ALIAS:-$(sed -n 's/^keyAlias=//p' "$PROPS")}"
  KEY_PASS="${RIDEDISTANCE_KEY_PASS:-$(sed -n 's/^keyPassword=//p' "$PROPS")}"
else
  KS="${RIDEDISTANCE_KEYSTORE:-$HOME/.android/debug.keystore}"
  KS_PASS="${RIDEDISTANCE_STORE_PASS:-android}"
  ALIAS="${RIDEDISTANCE_KEY_ALIAS:-androiddebugkey}"
  KEY_PASS="${RIDEDISTANCE_KEY_PASS:-android}"
fi
[ -f "$KS" ] || { echo "Keystore not found: $KS"; exit 1; }

mkdir -p dist
rm -f dist/RideDistance-arm64.apk dist/RideDistance-universal.apk

if [ -f "$SIGNED" ]; then
  echo "Using Gradle-signed release APK."
  SRC="$SIGNED"
  cp "$SRC" dist/RideDistance-universal.apk
else
  echo "Signing universal release APK..."
  SRC="$UNSIGNED"
  "$BT/apksigner" sign \
    --ks "$KS" --ks-key-alias "$ALIAS" \
    --ks-pass "pass:$KS_PASS" --key-pass "pass:$KEY_PASS" \
    --out dist/RideDistance-universal.apk "$SRC"
fi

echo "Creating arm64-v8a-only APK..."
cp "$SRC" dist/RideDistance-arm64.apk
zip -q -d dist/RideDistance-arm64.apk \
  "lib/x86/*" "lib/x86_64/*" "lib/armeabi-v7a/*"
"$BT/zipalign" -f -p 4 dist/RideDistance-arm64.apk dist/.arm64-aligned.apk
mv dist/.arm64-aligned.apk dist/RideDistance-arm64.apk
"$BT/apksigner" sign \
  --ks "$KS" --ks-key-alias "$ALIAS" \
  --ks-pass "pass:$KS_PASS" --key-pass "pass:$KEY_PASS" \
  dist/RideDistance-arm64.apk

echo "Verifying signatures..."
"$BT/apksigner" verify --print-certs dist/RideDistance-universal.apk | grep -E "Signer #1 certificate (DN|SHA-256)"
"$BT/apksigner" verify --print-certs dist/RideDistance-arm64.apk | grep -E "Signer #1 certificate (DN|SHA-256)"
ls -lh dist/*.apk
