#!/usr/bin/env bash
# Host-only App protocol and lifecycle tests against shared Rust/Bridge fixtures.
set -euo pipefail
PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
TEST_DIR="$(mktemp -d)"
trap 'rm -rf "$TEST_DIR"' EXIT
PACKAGE_DIR="$PROJECT_DIR/app/src/main/java/com/btmy/wifi7hotspot"
javac --release 17 -d "$TEST_DIR/classes" \
  "$PACKAGE_DIR/PrivilegeState.java" "$PACKAGE_DIR/FlatReportJson.java" \
  "$PACKAGE_DIR/TransactionRequest.java" "$PACKAGE_DIR/TransactionReport.java" \
  "$PACKAGE_DIR/TransactionState.java" \
  "$PROJECT_DIR/app/src/test/java/com/btmy/wifi7hotspot/TransactionTest.java"
java -cp "$TEST_DIR/classes" com.btmy.wifi7hotspot.TransactionTest \
  "$PROJECT_DIR/rust/wifi7core/tests/fixtures/config-transaction-reports.jsonl"
