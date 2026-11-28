#!/usr/bin/env bash
# Host-only request/report/state regression for the root-only MLO control; no radio or device commands.
set -euo pipefail
PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
TEST_DIR="$(mktemp -d)"
trap 'rm -rf "$TEST_DIR"' EXIT
javac --release 17 -d "$TEST_DIR" \
  "$PROJECT_DIR/app/src/main/java/com/btmy/wifi7hotspot/PrivilegeState.java" \
  "$PROJECT_DIR/app/src/main/java/com/btmy/wifi7hotspot/FlatReportJson.java" \
  "$PROJECT_DIR/app/src/main/java/com/btmy/wifi7hotspot/MloActivationRequest.java" \
  "$PROJECT_DIR/app/src/main/java/com/btmy/wifi7hotspot/MloActivationReport.java" \
  "$PROJECT_DIR/app/src/main/java/com/btmy/wifi7hotspot/MloActivationState.java" \
  "$PROJECT_DIR/app/src/main/java/com/btmy/wifi7hotspot/MloActivationJson.java" \
  "$PROJECT_DIR/app/src/main/java/com/btmy/wifi7hotspot/MloAggregationProfile.java" \
  "$PROJECT_DIR/app/src/test/java/com/btmy/wifi7hotspot/MloActivationTest.java"
java -cp "$TEST_DIR" com.btmy.wifi7hotspot.MloActivationTest
