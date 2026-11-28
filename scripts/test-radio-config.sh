#!/usr/bin/env bash
# Host-only frequency/PSC display checks; no device or radio changes.
set -euo pipefail
PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck source=scripts/_resolve-android-sdk.sh
source "$PROJECT_DIR/scripts/_resolve-android-sdk.sh"
ANDROID_JAR="$(resolve_android_jar "$PROJECT_DIR")"
TEST_DIR="$(mktemp -d)"
trap 'rm -rf "$TEST_DIR"' EXIT
javac --release 17 -cp "$ANDROID_JAR" -d "$TEST_DIR" \
  "$PROJECT_DIR/app/src/main/java/com/btmy/wifi7hotspot/R.java" \
  "$PROJECT_DIR/app/src/main/java/com/btmy/wifi7hotspot/RadioConfig.java" \
  "$PROJECT_DIR/app/src/test/java/com/btmy/wifi7hotspot/RadioConfigTest.java"
java -cp "$TEST_DIR:$ANDROID_JAR" com.btmy.wifi7hotspot.RadioConfigTest
