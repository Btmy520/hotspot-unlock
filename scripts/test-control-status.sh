#!/usr/bin/env bash
# Host-only control-fact and runtime-label checks; no Root, device or network calls.
set -euo pipefail
PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
TEST_DIR="$(mktemp -d)"
trap 'rm -rf "$TEST_DIR"' EXIT
javac --release 17 -d "$TEST_DIR" \
  "$PROJECT_DIR/app/src/main/java/com/btmy/wifi7hotspot/ControlOperationState.java" \
  "$PROJECT_DIR/app/src/main/java/com/btmy/wifi7hotspot/FrameworkChannelState.java" \
  "$PROJECT_DIR/app/src/test/java/com/btmy/wifi7hotspot/ControlOperationStateTest.java"
java -cp "$TEST_DIR" com.btmy.wifi7hotspot.ControlOperationStateTest
