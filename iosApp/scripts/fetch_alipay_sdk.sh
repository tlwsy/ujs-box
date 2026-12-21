#!/usr/bin/env bash
set -euo pipefail

# Official Ant Group AlipaySDK-iOS 15.8.30 (XCFramework + AlipaySDK.bundle)
# Source matches CocoaPods Specs: Specs/7/c/2/AlipaySDK-iOS/15.8.30/AlipaySDK-iOS.podspec.json
SDK_VERSION="15.8.30"
SDK_URL="https://mdn.alipayobjects.com/mobilecashier_res/afts/file/lEoLQ64WOGAAAAAAAAAAAAAADnW6AQBr"
EXPECTED_SHA256="9391ce3555c86321d19a67eaf6b8a04702582476a90e19e3b75e141a33d98e70"

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
IOS_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
DEST_DIR="$IOS_DIR/Vendor/AlipaySDK"
MARKER="$DEST_DIR/.version"

if [[ -d "$DEST_DIR/AlipaySDK.xcframework" && -d "$DEST_DIR/AlipaySDK.bundle" && -f "$MARKER" ]] && [[ "$(cat "$MARKER")" == "$SDK_VERSION" ]]; then
  echo "AlipaySDK-iOS $SDK_VERSION already present at $DEST_DIR"
  exit 0
fi

TMP_DIR="$(mktemp -d)"
trap 'rm -rf "$TMP_DIR"' EXIT

ZIP_PATH="$TMP_DIR/AlipaySDK-$SDK_VERSION.zip"
echo "Downloading official AlipaySDK-iOS $SDK_VERSION..."
curl -fsSL --retry 3 --retry-delay 2 "$SDK_URL" -o "$ZIP_PATH"

ACTUAL_SHA256="$(shasum -a 256 "$ZIP_PATH" | awk '{print $1}')"
if [[ "$ACTUAL_SHA256" != "$EXPECTED_SHA256" ]]; then
  echo "SHA-256 mismatch for AlipaySDK-iOS $SDK_VERSION!" >&2
  echo "Expected: $EXPECTED_SHA256" >&2
  echo "Actual:   $ACTUAL_SHA256" >&2
  exit 1
fi

EXTRACT_DIR="$TMP_DIR/extracted"
mkdir -p "$EXTRACT_DIR"
unzip -q "$ZIP_PATH" -d "$EXTRACT_DIR"

rm -rf "$DEST_DIR"
mkdir -p "$DEST_DIR"
cp -R "$EXTRACT_DIR/AlipaySDK.xcframework" "$DEST_DIR/"
cp -R "$EXTRACT_DIR/AlipaySDK.bundle" "$DEST_DIR/"
printf '%s\n' "$SDK_VERSION" > "$MARKER"

echo "Installed AlipaySDK-iOS $SDK_VERSION into $DEST_DIR"
