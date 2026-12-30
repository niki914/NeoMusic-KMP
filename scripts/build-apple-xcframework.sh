#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
VARIANT="debug"

usage() {
  cat <<'EOF'
Usage: ./scripts/build-apple-xcframework.sh [--debug|--release]

Options:
  --debug     Build and sync Debug NeoMusicCore.xcframework (default)
  --release   Build and sync Release NeoMusicCore.xcframework
  -h, --help  Show this help
EOF
}

while [ "$#" -gt 0 ]; do
  case "$1" in
    --debug)
      VARIANT="debug"
      ;;
    --release)
      VARIANT="release"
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

case "$VARIANT" in
  debug)
    TASK=":shared-apple:syncNeoMusicCoreDebugXCFramework"
    ;;
  release)
    TASK=":shared-apple:syncNeoMusicCoreReleaseXCFramework"
    ;;
esac

if [ -z "${JAVA_HOME:-}" ] && [ -d "/Library/Java/JavaVirtualMachines/openjdk-21.jdk/Contents/Home" ]; then
  export JAVA_HOME="/Library/Java/JavaVirtualMachines/openjdk-21.jdk/Contents/Home"
fi

OUT_DIR="$ROOT_DIR/shared-apple/build/XCFrameworks/NeoMusicCore.xcframework"

cd "$ROOT_DIR"
./gradlew "$TASK"

if [ ! -d "$OUT_DIR" ]; then
  echo "Error: Expected XCFramework not found at '$OUT_DIR'" >&2
  exit 1
fi

echo "XCFramework ready at: $OUT_DIR"
