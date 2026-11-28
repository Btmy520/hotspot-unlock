#!/usr/bin/env bash
# Host-only policy schema and lifecycle checks; no device, network, or setting writes.
set -euo pipefail
PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
TEST_DIR="$(mktemp -d)"
trap 'rm -rf "$TEST_DIR"' EXIT
javac --release 17 -d "$TEST_DIR" \
  "$PROJECT_DIR/app/src/main/java/com/btmy/wifi7hotspot/PrivilegeState.java" \
  "$PROJECT_DIR/app/src/main/java/com/btmy/wifi7hotspot/IdleTimeoutDuration.java" \
  "$PROJECT_DIR/app/src/main/java/com/btmy/wifi7hotspot/IdleTimeoutReport.java" \
  "$PROJECT_DIR/app/src/main/java/com/btmy/wifi7hotspot/IdleTimeoutState.java" \
  "$PROJECT_DIR/app/src/test/java/com/btmy/wifi7hotspot/IdleTimeoutTest.java"
java -cp "$TEST_DIR" com.btmy.wifi7hotspot.IdleTimeoutTest
