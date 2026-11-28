#!/usr/bin/env bash
# Host-only frequency/PSC display checks; no device or radio changes.
set -euo pipefail
PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
TEST_DIR="$(mktemp -d)"
trap 'rm -rf "$TEST_DIR"' EXIT
javac --release 17 -cp "$PROJECT_DIR/tools/android.jar" -d "$TEST_DIR" \
  "$PROJECT_DIR/app/src/main/java/com/btmy/wifi7hotspot/R.java" \
  "$PROJECT_DIR/app/src/main/java/com/btmy/wifi7hotspot/RadioConfig.java" \
  "$PROJECT_DIR/app/src/test/java/com/btmy/wifi7hotspot/RadioConfigTest.java"
java -cp "$TEST_DIR:$PROJECT_DIR/tools/android.jar" com.btmy.wifi7hotspot.RadioConfigTest
