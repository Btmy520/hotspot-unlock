#!/usr/bin/env bash
# Host-only typed plan/schema/command/shared-owner regression; no radio or device commands.
set -euo pipefail
PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
TEST_DIR="$(mktemp -d)"
trap 'rm -rf "$TEST_DIR"' EXIT
javac --release 17 -d "$TEST_DIR" \
  "$PROJECT_DIR/app/src/main/java/com/btmy/wifi7hotspot/PrivilegeState.java" \
  "$PROJECT_DIR/app/src/main/java/com/btmy/wifi7hotspot/CapabilityReport.java" \
  "$PROJECT_DIR/app/src/main/java/com/btmy/wifi7hotspot/CapabilityQueryState.java" \
  "$PROJECT_DIR/app/src/main/java/com/btmy/wifi7hotspot/MloExperimentRequest.java" \
  "$PROJECT_DIR/app/src/main/java/com/btmy/wifi7hotspot/MloExperimentReport.java" \
  "$PROJECT_DIR/app/src/main/java/com/btmy/wifi7hotspot/MloExperimentState.java" \
  "$PROJECT_DIR/app/src/test/java/com/btmy/wifi7hotspot/MloExperimentTest.java"
java -cp "$TEST_DIR" com.btmy.wifi7hotspot.MloExperimentTest
