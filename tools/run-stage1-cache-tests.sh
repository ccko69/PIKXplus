#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
BUILD_DIR="${TMPDIR:-/tmp}/pikx-stage1-cache-tests"
mkdir -p "$BUILD_DIR"

kotlinc \
  "$ROOT/app/src/main/kotlin/com/ccko/pikxplus/shared/cache/ThumbnailCachePolicy.kt" \
  "$ROOT/tools/tests/ThumbnailCachePolicy.kt" \
  -include-runtime \
  -d "$BUILD_DIR/thumbnail-cache-tests.jar"

java -jar "$BUILD_DIR/thumbnail-cache-tests.jar"
