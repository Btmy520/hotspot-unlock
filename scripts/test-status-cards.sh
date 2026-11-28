#!/usr/bin/env bash
# Host-only display-state tests; no Android, Root or Wi-Fi changes.
set -euo pipefail
PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
TEST_DIR="$(mktemp -d)"
trap 'rm -rf "$TEST_DIR"' EXIT
javac --release 17 -d "$TEST_DIR" \
  "$PROJECT_DIR/app/src/main/java/com/btmy/wifi7hotspot/HotspotCardState.java" \
  "$PROJECT_DIR/app/src/test/java/com/btmy/wifi7hotspot/HotspotCardStateTest.java"
java -cp "$TEST_DIR" com.btmy.wifi7hotspot.HotspotCardStateTest
