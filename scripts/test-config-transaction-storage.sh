#!/usr/bin/env bash
# Real storage policy with complete synthetic records and filesystem fault injection.
set -euo pipefail
PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
TEST_DIR="$(mktemp -d)"
trap 'rm -rf "$TEST_DIR"' EXIT
PACKAGE_DIR="$PROJECT_DIR/binderbridge/src/com/btmy/wifi7hotspot/binderbridge"
TEST_PACKAGE="$PROJECT_DIR/binderbridge/test/com/btmy/wifi7hotspot/binderbridge"
javac --release 17 -d "$TEST_DIR/classes" \
  "$PACKAGE_DIR/CheckpointBridge.java" "$PACKAGE_DIR/CheckpointRecord.java" \
  "$PACKAGE_DIR/CheckpointBackend.java" "$PACKAGE_DIR/CheckpointStorage.java" \
  "$PACKAGE_DIR/CheckpointParcel.java" "$TEST_PACKAGE/CheckpointBridgeTest.java" \
  "$PACKAGE_DIR/TransactionBridge.java" "$PACKAGE_DIR/TransactionRecord.java" \
  "$PACKAGE_DIR/TransactionBackend.java" "$PACKAGE_DIR/TransactionStorage.java" \
  "$TEST_PACKAGE/TransactionStorageTest.java"
java -cp "$TEST_DIR/classes" com.btmy.wifi7hotspot.binderbridge.TransactionStorageTest
