#!/usr/bin/env bash
# Host-only link observation/schema/lifecycle checks; no device or radio changes.
set -euo pipefail
PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
TEST_DIR="$(mktemp -d)"
trap 'rm -rf "$TEST_DIR"' EXIT
javac --release 17 -d "$TEST_DIR" \
  "$PROJECT_DIR/app/src/main/java/com/btmy/wifi7hotspot/PrivilegeState.java" \
  "$PROJECT_DIR/app/src/main/java/com/btmy/wifi7hotspot/LinkReport.java" \
  "$PROJECT_DIR/app/src/main/java/com/btmy/wifi7hotspot/LinkQueryState.java" \
  "$PROJECT_DIR/app/src/test/java/com/btmy/wifi7hotspot/LinkReportTest.java"
java -cp "$TEST_DIR" com.btmy.wifi7hotspot.LinkReportTest
