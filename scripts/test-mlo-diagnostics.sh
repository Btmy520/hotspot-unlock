#!/usr/bin/env bash
# Host-only MLO report/schema/shared-owner regression; no radio or device commands.
set -euo pipefail
PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
TEST_DIR="$(mktemp -d)"
trap 'rm -rf "$TEST_DIR"' EXIT
javac --release 17 -d "$TEST_DIR" \
  "$PROJECT_DIR/app/src/main/java/com/btmy/wifi7hotspot/PrivilegeState.java" \
  "$PROJECT_DIR/app/src/main/java/com/btmy/wifi7hotspot/LinkReport.java" \
  "$PROJECT_DIR/app/src/main/java/com/btmy/wifi7hotspot/MloDiagnosticsReport.java" \
  "$PROJECT_DIR/app/src/main/java/com/btmy/wifi7hotspot/MloDiagnosticsState.java" \
  "$PROJECT_DIR/app/src/test/java/com/btmy/wifi7hotspot/MloDiagnosticsTest.java"
java -cp "$TEST_DIR" com.btmy.wifi7hotspot.MloDiagnosticsTest
