#!/usr/bin/env bash
# SDK contract check paired with the Rust payload/readback regression tests.
set -euo pipefail
PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
TEST_DIR="$(mktemp -d)"
trap 'rm -rf "$TEST_DIR"' EXIT
javac --release 17 -cp "$PROJECT_DIR/tools/android.jar" -d "$TEST_DIR" \
  "$PROJECT_DIR/app/src/test/java/com/btmy/wifi7hotspot/SecurityPlatformContractTest.java"
java -cp "$TEST_DIR:$PROJECT_DIR/tools/android.jar" \
  com.btmy.wifi7hotspot.SecurityPlatformContractTest
