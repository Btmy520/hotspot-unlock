#!/usr/bin/env bash
# Pure host tests. Does not request root or communicate with Android devices.
set -euo pipefail
PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
TEST_DIR="$(mktemp -d)"
trap 'rm -rf "$TEST_DIR"' EXIT
SOURCE_DIR="$PROJECT_DIR/app/src/main/java/com/btmy/wifi7hotspot"
javac --release 17 -d "$TEST_DIR" \
  "$SOURCE_DIR/PrivilegeState.java" \
  "$SOURCE_DIR/ShellSession.java" \
  "$PROJECT_DIR/app/src/test/java/com/btmy/wifi7hotspot/ShellSessionTest.java"
java -cp "$TEST_DIR" com.btmy.wifi7hotspot.ShellSessionTest
