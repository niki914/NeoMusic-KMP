#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")" && pwd)"
cd "$ROOT_DIR"

CONFIG="Release"
CONFIG_LOWER="release"
SKIP_KMP=false
CLEAN_BUILD=false
VPHONE=false
OUTPUT_DIR="dist"

EXPECTED_BUNDLE_ID="com.elsterlee.NeoMusic.kmp"
EXPECTED_WIDGET_BUNDLE_ID="com.elsterlee.NeoMusic.kmp.Widget"
EXPECTED_DISPLAY_NAME="NeoMusic"

usage() {
  cat <<'EOF'
Usage: ./build-ipa.sh [options]

Options:
  --configuration <Release|Debug>  Build configuration (default: Release)
  --skip-kmp                       Reuse existing NeoMusicCore.xcframework
  --clean                          Remove .build-ipa/DerivedData and re-run SPM resolution
  --output-dir <dir>               Output directory for IPA (default: dist)
  --vphone                         Ad-hoc sign the app so vphoned's re-sign keeps its entitlements (incl. keychain-access-groups); output suffix -vphone instead of -unsigned
  -h, --help                       Show this help
EOF
}

while [ "$#" -gt 0 ]; do
  case "$1" in
    --configuration)
      if [ "$#" -lt 2 ]; then
        echo "Error: --configuration requires Release or Debug" >&2
        exit 2
      fi
      case "$2" in
        Release|release)
          CONFIG="Release"
          CONFIG_LOWER="release"
          ;;
        Debug|debug)
          CONFIG="Debug"
          CONFIG_LOWER="debug"
          ;;
        *)
          echo "Error: Invalid configuration '$2' (expected Release or Debug)" >&2
          exit 2
          ;;
      esac
      shift
      ;;
    --skip-kmp)
      SKIP_KMP=true
      ;;
    --clean)
      CLEAN_BUILD=true
      ;;
    --output-dir)
      if [ "$#" -lt 2 ]; then
        echo "Error: --output-dir requires a directory path" >&2
        exit 2
      fi
      OUTPUT_DIR="$2"
      shift
      ;;
    --vphone)
      VPHONE=true
      ;;
    -h|--help)
      usage
      exit 0
      ;;
    *)
      echo "Error: Unknown argument '$1'" >&2
      usage >&2
      exit 2
      ;;
  esac
  shift
done

BUILD_ROOT="$ROOT_DIR/.build-ipa"
DERIVED_DATA="$BUILD_ROOT/DerivedData"
SPM_CACHE="$BUILD_ROOT/SourcePackages"
XCFRAMEWORK_PATH="$ROOT_DIR/shared-apple/build/XCFrameworks/NeoMusicCore.xcframework"

if [[ "$OUTPUT_DIR" != /* ]]; then
  OUTPUT_DIR="$ROOT_DIR/$OUTPUT_DIR"
fi

echo "================================================="
echo " NeoMusic Unsigned IPA Builder"
echo " Configuration : $CONFIG"
echo " Skip KMP      : $SKIP_KMP"
echo " VPhone channel: $VPHONE"
echo " Clean build   : $CLEAN_BUILD"
echo " Output dir    : $OUTPUT_DIR"
echo "================================================="

if [ "$SKIP_KMP" = false ]; then
  echo "==> [1/4] Building NeoMusicCore.xcframework (--$CONFIG_LOWER)..."
  bash "$ROOT_DIR/scripts/build-apple-xcframework.sh" "--$CONFIG_LOWER"
else
  echo "==> [1/4] Skipping KMP build (--skip-kmp)"
fi

if [ ! -d "$XCFRAMEWORK_PATH" ]; then
  echo "Error: Missing XCFramework at '$XCFRAMEWORK_PATH'" >&2
  exit 1
fi

if [ "$CLEAN_BUILD" = true ]; then
  rm -rf "$DERIVED_DATA"
fi

mkdir -p "$BUILD_ROOT" "$OUTPUT_DIR"

XCODE_ARGS=(
  -project "$ROOT_DIR/NeoMusic.xcodeproj"
  -scheme NeoMusic
  -configuration "$CONFIG"
  -sdk iphoneos
  -destination "generic/platform=iOS"
  -derivedDataPath "$DERIVED_DATA"
  -clonedSourcePackagesDirPath "$SPM_CACHE"
)

if [ "$CLEAN_BUILD" = false ] && { [ -d "$SPM_CACHE/repositories" ] || [ -d "$SPM_CACHE/checkouts" ]; }; then
  XCODE_ARGS+=(-disableAutomaticPackageResolution)
fi

XCODE_ARGS+=(
  CODE_SIGNING_ALLOWED=NO
  CODE_SIGNING_REQUIRED=NO
  CODE_SIGN_IDENTITY=""
  AD_HOC_CODE_SIGNING_ALLOWED=YES
  build
)

echo "==> [2/4] Building NeoMusic.app ($CONFIG / iphoneos)..."
xcodebuild "${XCODE_ARGS[@]}"

APP_PATH="$DERIVED_DATA/Build/Products/${CONFIG}-iphoneos/NeoMusic.app"
INFO_PLIST="$APP_PATH/Info.plist"
if [ ! -d "$APP_PATH" ] || [ ! -f "$INFO_PLIST" ]; then
  echo "Error: Built app or Info.plist not found at '$APP_PATH'" >&2
  exit 1
fi

BUNDLE_ID="$(/usr/libexec/PlistBuddy -c "Print :CFBundleIdentifier" "$INFO_PLIST")"
DISPLAY_NAME="$(/usr/libexec/PlistBuddy -c "Print :CFBundleDisplayName" "$INFO_PLIST")"
VERSION="$(/usr/libexec/PlistBuddy -c "Print :CFBundleShortVersionString" "$INFO_PLIST")"
BUILD_NUM="$(/usr/libexec/PlistBuddy -c "Print :CFBundleVersion" "$INFO_PLIST")"

if [ "$BUNDLE_ID" != "$EXPECTED_BUNDLE_ID" ]; then
  echo "Error: Unexpected CFBundleIdentifier '$BUNDLE_ID' (expected '$EXPECTED_BUNDLE_ID')" >&2
  exit 1
fi

if [ "$DISPLAY_NAME" != "$EXPECTED_DISPLAY_NAME" ]; then
  echo "Error: Unexpected CFBundleDisplayName '$DISPLAY_NAME' (expected '$EXPECTED_DISPLAY_NAME')" >&2
  exit 1
fi

WIDGET_INFO_PLIST="$APP_PATH/PlugIns/NeoMusicWidget.appex/Info.plist"
if [ ! -f "$WIDGET_INFO_PLIST" ]; then
  echo "Error: Widget Info.plist not found at '$WIDGET_INFO_PLIST'" >&2
  exit 1
fi
WIDGET_BUNDLE_ID="$(/usr/libexec/PlistBuddy -c "Print :CFBundleIdentifier" "$WIDGET_INFO_PLIST")"
if [ "$WIDGET_BUNDLE_ID" != "$EXPECTED_WIDGET_BUNDLE_ID" ]; then
  echo "Error: Unexpected Widget CFBundleIdentifier '$WIDGET_BUNDLE_ID' (expected '$EXPECTED_WIDGET_BUNDLE_ID')" >&2
  exit 1
fi

SIGN_STAGE=""
IPA_SUFFIX="unsigned"
if [ "$VPHONE" = true ]; then
  IPA_SUFFIX="vphone"
  echo "==> [3/4] Ad-hoc signing for vphone (preserves entitlements through vphoned re-sign)..."
  SIGN_STAGE="$(mktemp -d)"
  trap 'rm -rf "$SIGN_STAGE"' EXIT
  # Expand $(AppIdentifierPrefix) to empty for ad-hoc signing: the keychain
  # group becomes the bare bundle id, matching the application-identifier
  # an ad-hoc signature carries.
  python3 - "$ROOT_DIR/NeoMusic/NeoMusic.entitlements" "$SIGN_STAGE/main-entitlements.plist" <<'PY'
import plistlib, sys
src, dst = sys.argv[1], sys.argv[2]
with open(src, "rb") as f:
    data = plistlib.load(f)
def expand(value):
    if isinstance(value, str):
        return value.replace("$(AppIdentifierPrefix)", "")
    if isinstance(value, list):
        return [expand(v) for v in value]
    if isinstance(value, dict):
        return {k: expand(v) for k, v in value.items()}
    return value
data = {k: expand(v) for k, v in data.items()}
with open(dst, "wb") as f:
    plistlib.dump(data, f)
PY
  while IFS= read -r framework; do
    codesign --sign - --force --timestamp=none "$framework"
  done < <(find "$APP_PATH/Frameworks" -maxdepth 1 -name "*.framework" 2>/dev/null || true)
  codesign --sign - --force --timestamp=none \
    --entitlements "$ROOT_DIR/NeoMusicWidget/NeoMusicWidget.entitlements" \
    "$APP_PATH/PlugIns/NeoMusicWidget.appex"
  codesign --sign - --force --timestamp=none --identifier "$BUNDLE_ID" \
    --entitlements "$SIGN_STAGE/main-entitlements.plist" "$APP_PATH"
  codesign -d --entitlements - "$APP_PATH" 2>/dev/null | grep -A2 -i "keychain-access-groups" || true
fi

OUT_IPA="$OUTPUT_DIR/NeoMusic-${VERSION}-b${BUILD_NUM}-${CONFIG_LOWER}-${IPA_SUFFIX}.ipa"

echo "==> [4/4] Packaging $IPA_SUFFIX IPA..."
STAGING_DIR="$(mktemp -d)"
trap 'rm -rf "$STAGING_DIR" "$SIGN_STAGE"' EXIT

mkdir -p "$STAGING_DIR/Payload"
ditto "$APP_PATH" "$STAGING_DIR/Payload/NeoMusic.app"
if [ "$VPHONE" = false ]; then
  find "$STAGING_DIR/Payload/NeoMusic.app" -type d -name "_CodeSignature" -exec rm -rf {} +
fi
rm -f "$OUT_IPA"

(
  cd "$STAGING_DIR"
  zip -qry "$OUT_IPA" Payload
)

IPA_SHA256="$(shasum -a 256 "$OUT_IPA" | awk '{print $1}')"
IPA_SIZE="$(du -h "$OUT_IPA" | awk '{print $1}')"
echo "================================================="
echo " IPA ready : $OUT_IPA"
echo " SHA-256   : $IPA_SHA256"
echo " Size      : $IPA_SIZE"
echo "================================================="
