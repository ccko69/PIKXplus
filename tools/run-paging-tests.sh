#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
BUILD_DIR="${TMPDIR:-/tmp}/pikx-paging-tests"
mkdir -p "$BUILD_DIR"

kotlinc \
  "$ROOT/app/src/main/kotlin/com/ccko/pikxplus/shared/data/MediaPaging.kt" \
  "$ROOT/tools/tests/MediaPagingTest.kt" \
  -include-runtime \
  -d "$BUILD_DIR/media-paging-tests.jar"

java -jar "$BUILD_DIR/media-paging-tests.jar"
