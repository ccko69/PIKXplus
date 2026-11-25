#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
BUILD_DIR="${TMPDIR:-/tmp}/pikx-stage2-browse-tests"
mkdir -p "$BUILD_DIR"

kotlinc \
  "$ROOT/app/src/main/kotlin/com/ccko/pikxplus/shared/data/MediaBrowseFilter.kt" \
  "$ROOT/tools/tests/MediaBrowseFilterTest.kt" \
  -include-runtime \
  -d "$BUILD_DIR/media-browse-tests.jar"

java -jar "$BUILD_DIR/media-browse-tests.jar"
