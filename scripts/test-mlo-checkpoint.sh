#!/usr/bin/env bash
# Host-only wire parser and lifecycle ownership regression; no device operations.
set -euo pipefail
PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
TEST_DIR="$(mktemp -d)"
trap 'rm -rf "$TEST_DIR"' EXIT
javac --release 17 -d "$TEST_DIR" \
  "$PROJECT_DIR/app/src/main/java/com/btmy/wifi7hotspot/PrivilegeState.java" \
  "$PROJECT_DIR/app/src/main/java/com/btmy/wifi7hotspot/FlatReportJson.java" \
  "$PROJECT_DIR/app/src/main/java/com/btmy/wifi7hotspot/CheckpointReport.java" \
  "$PROJECT_DIR/app/src/main/java/com/btmy/wifi7hotspot/CheckpointState.java" \
  "$PROJECT_DIR/app/src/test/java/com/btmy/wifi7hotspot/CheckpointTest.java"
java -cp "$TEST_DIR" com.btmy.wifi7hotspot.CheckpointTest "$PROJECT_DIR/rust/wifi7core/tests/fixtures/mlo-checkpoint-reports.jsonl"
