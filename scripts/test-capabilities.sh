#!/usr/bin/env bash
# Host-only capability schema and lifecycle checks; no device or radio changes.
set -euo pipefail
PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
TEST_DIR="$(mktemp -d)"
trap 'rm -rf "$TEST_DIR"' EXIT
javac --release 17 -d "$TEST_DIR" \
  "$PROJECT_DIR/app/src/main/java/com/btmy/wifi7hotspot/PrivilegeState.java" \
  "$PROJECT_DIR/app/src/main/java/com/btmy/wifi7hotspot/CapabilityReport.java" \
  "$PROJECT_DIR/app/src/main/java/com/btmy/wifi7hotspot/CapabilityQueryState.java" \
  "$PROJECT_DIR/app/src/test/java/com/btmy/wifi7hotspot/CapabilityReportTest.java"
java -cp "$TEST_DIR" com.btmy.wifi7hotspot.CapabilityReportTest
