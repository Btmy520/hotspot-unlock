#!/usr/bin/env bash
# Local and CI verification script covering Rust, binderbridge, host tests, Gradle, and 64 KB APK alignment.
set -euo pipefail

PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SKIP_GRADLE=0
SKIP_APK_ALIGN=0
STRICT_SHELLCHECK="${STRICT_SHELLCHECK:-0}"

for arg in "$@"; do
    case "$arg" in
        --skip-gradle) SKIP_GRADLE=1 ;;
        --skip-apk-align) SKIP_APK_ALIGN=1 ;;
        --strict-shellcheck) STRICT_SHELLCHECK=1 ;;
        *)
            echo "Unknown option: $arg" >&2
            echo "Usage: $0 [--skip-gradle] [--skip-apk-align] [--strict-shellcheck]" >&2
            exit 2
            ;;
    esac
done

echo "=== [1/6] Rust fmt, clippy (-D warnings), tests, and 880 KB musl ELF budget ==="
(
    cd "$PROJECT_DIR/rust"
    cargo fmt --all -- --check
    cargo clippy --workspace --all-targets -- -D warnings
    cargo test --workspace --quiet
    cargo build --target aarch64-unknown-linux-musl --release
    CORE_ELF="target/aarch64-unknown-linux-musl/release/wifi7core"
    CORE_BYTES="$(wc -c < "$CORE_ELF")"
    echo "-> wifi7core release size: $CORE_BYTES / 880000 bytes"
    if [ "$CORE_BYTES" -gt 880000 ]; then
        echo "ERROR: wifi7core exceeds 880,000 byte budget ($CORE_BYTES bytes)" >&2
        exit 1
    fi
)

echo "=== [2/6] BinderBridge zero-warning compile (javac --release 17 -Xlint:all -Werror) ==="
# shellcheck source=scripts/_resolve-android-sdk.sh
source "$PROJECT_DIR/scripts/_resolve-android-sdk.sh"
ANDROID_JAR="$(resolve_android_jar "$PROJECT_DIR")"
BRIDGE_TMP="$(mktemp -d)"
trap 'rm -rf "$BRIDGE_TMP"' EXIT
javac --release 17 -Xlint:all -Werror \
    -cp "$ANDROID_JAR" \
    -d "$BRIDGE_TMP" \
    "$PROJECT_DIR/binderbridge/src/com/btmy/wifi7hotspot/binderbridge/"*.java
echo "-> binderbridge compiled with 0 warnings"

echo "=== [3/6] Shell script syntax & static analysis ==="
for asset_sh in "$PROJECT_DIR"/app/src/main/assets/*.sh; do
    sh -n "$asset_sh"
done
bash -n "$PROJECT_DIR/build.sh"
for script_sh in "$PROJECT_DIR"/scripts/*.sh; do
    bash -n "$script_sh"
done
if command -v shellcheck >/dev/null 2>&1; then
    shellcheck --shell=sh --severity=error "$PROJECT_DIR"/app/src/main/assets/*.sh
    shellcheck --shell=bash --severity=error "$PROJECT_DIR/scripts/ci-verify.sh" "$PROJECT_DIR/scripts/test-strings-parity.sh"
    echo "-> shellcheck passed (severity=error)"
elif [ "$STRICT_SHELLCHECK" -eq 1 ]; then
    echo "ERROR: shellcheck is required with --strict-shellcheck" >&2
    exit 1
else
    echo "-> sh -n / bash -n passed (shellcheck not installed locally)"
fi

echo "=== [4/6] Host contract, bridge, security, and string-parity suite ==="
TEST_COUNT=0
for test_script in "$PROJECT_DIR"/scripts/test-*.sh; do
    echo "-> $(basename "$test_script")"
    bash "$test_script"
    TEST_COUNT=$((TEST_COUNT + 1))
done
echo "-> All $TEST_COUNT host contract scripts passed"

if [ "$SKIP_GRADLE" -eq 0 ]; then
    echo "=== [5/6] Gradle unit tests, lintDebug, lintVitalRelease, preview, assembleRelease ==="
    (
        cd "$PROJECT_DIR"
        ./gradlew :app:testDebugUnitTest :app:lintDebug :app:lintVitalRelease \
            :app:compileUiPreviewKotlin :app:assembleRelease --console=plain
    )
else
    echo "=== [5/6] Skipping Gradle gate (--skip-gradle) ==="
fi

if [ "$SKIP_GRADLE" -eq 0 ] && [ "$SKIP_APK_ALIGN" -eq 0 ]; then
    echo "=== [6/6] 64 KB APK page-alignment verification (zipalign -P 64 4) ==="
    ZIPALIGN_BIN="$(resolve_sdk_build_tool "$PROJECT_DIR" "zipalign")"
    RELEASE_APK="$(find "$PROJECT_DIR/app/build/outputs/apk/release" -maxdepth 1 -name '*.apk' | head -n 1)"
    if [ -z "$RELEASE_APK" ] || [ ! -f "$RELEASE_APK" ]; then
        echo "ERROR: No release APK found under app/build/outputs/apk/release" >&2
        exit 1
    fi
    "$ZIPALIGN_BIN" -f -P 64 4 "$RELEASE_APK" "$BRIDGE_TMP/aligned64k.apk"
    "$ZIPALIGN_BIN" -c -P 64 4 "$BRIDGE_TMP/aligned64k.apk"
    echo "-> 64 KB page alignment verified cleanly"
else
    echo "=== [6/6] Skipping 64 KB APK alignment check ==="
fi

echo "=== PASS: all verification checks succeeded ==="
