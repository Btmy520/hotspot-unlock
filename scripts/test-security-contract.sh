#!/usr/bin/env bash
# SDK contract check paired with the Rust payload/readback regression tests.
set -euo pipefail
PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck source=scripts/_resolve-android-sdk.sh
source "$PROJECT_DIR/scripts/_resolve-android-sdk.sh"
ANDROID_JAR="$(resolve_android_jar "$PROJECT_DIR")"
TEST_DIR="$(mktemp -d)"
trap 'rm -rf "$TEST_DIR"' EXIT
javac --release 17 -cp "$ANDROID_JAR" -d "$TEST_DIR" \
  "$PROJECT_DIR/app/src/test/java/com/btmy/wifi7hotspot/SecurityPlatformContractTest.java"
java -cp "$TEST_DIR:$ANDROID_JAR" \
  com.btmy.wifi7hotspot.SecurityPlatformContractTest
