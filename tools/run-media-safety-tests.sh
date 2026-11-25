#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
BUILD_DIR="${TMPDIR:-/tmp}/pikx-media-safety-tests"
mkdir -p "$BUILD_DIR"

kotlinc \
  "$ROOT/app/src/main/kotlin/com/ccko/pikxplus/shared/data/MediaOperationSafety.kt" \
  "$ROOT/tools/tests/MediaOperationSafety.kt" \
  -include-runtime \
  -d "$BUILD_DIR/media-operation-safety-tests.jar"

java -jar "$BUILD_DIR/media-operation-safety-tests.jar"
