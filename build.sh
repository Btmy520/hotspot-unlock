#!/usr/bin/env bash
set -e

PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
TOOLS_DIR="$PROJECT_DIR/tools"
BUILD_DIR="$PROJECT_DIR/build"
OUTPUT_APK="$PROJECT_DIR/hotspot-unlock.apk"

echo "=== hotspot unlock (OPPO/OnePlus) Build Pipeline ==="

# Resolve JDK (prefer JAVA_HOME, then JDK 25, then JDK 21/17, then PATH)
JAVA_BIN=""
JAVAC_BIN=""
for candidate_home in "${JAVA_HOME:-}" "/usr/lib/jvm/java-25" "/opt/openjdk/jdk-21.0.2" "/opt/openjdk/jdk-17.0.2"; do
    if [ -n "$candidate_home" ] && [ -x "$candidate_home/bin/javac" ] && [ -x "$candidate_home/bin/java" ]; then
        JAVAC_BIN="$candidate_home/bin/javac"
        JAVA_BIN="$candidate_home/bin/java"
        break
    fi
done
if [ -z "$JAVAC_BIN" ]; then
    JAVAC_BIN="$(command -v javac || true)"
    JAVA_BIN="$(command -v java || true)"
fi

if [ -z "$JAVAC_BIN" ] || [ -z "$JAVA_BIN" ]; then
    echo "Error: Java compiler (javac) not found."
    exit 1
fi
echo "-> Using javac: $("$JAVAC_BIN" -version 2>&1)"

rm -rf "$BUILD_DIR"
mkdir -p "$BUILD_DIR/classes"

echo "-> [1/6] Compiling resources with AAPT2..."
"$TOOLS_DIR/aapt2" compile \
  --dir "$PROJECT_DIR/app/src/main/res" \
  -o "$BUILD_DIR/resources.zip"

echo "-> [2/6] Linking APK with AAPT2..."
"$TOOLS_DIR/aapt2" link \
  -I "$TOOLS_DIR/android.jar" \
  --manifest "$PROJECT_DIR/app/src/main/AndroidManifest.xml" \
  --min-sdk-version 29 \
  --target-sdk-version 34 \
  --version-code 13 \
  --version-name "1.10.0" \
  -o "$BUILD_DIR/unaligned.apk" \
  --java "$PROJECT_DIR/app/src/main/java" \
  --auto-add-overlay \
  "$BUILD_DIR/resources.zip"

echo "-> [3/6] Compiling Java sources (--release 17)..."
"$JAVAC_BIN" --release 17 \
  -cp "$TOOLS_DIR/android.jar:$TOOLS_DIR/shizuku-api/classes.jar:$TOOLS_DIR/shizuku-provider/classes.jar:$TOOLS_DIR/shizuku-aidl/classes.jar:$TOOLS_DIR/shizuku-shared/classes.jar" \
  -d "$BUILD_DIR/classes" \
  "$PROJECT_DIR/app/src/main/java/com/btmy/wifi7hotspot"/*.java

echo "-> [4/6] Converting bytecode with D8..."
find "$BUILD_DIR/classes" -name "*.class" > "$BUILD_DIR/classes.list"
"$JAVA_BIN" -cp "$TOOLS_DIR/r8.jar" com.android.tools.r8.D8 \
  --min-api 29 \
  --lib "$TOOLS_DIR/android.jar" \
  --output "$BUILD_DIR/" \
  @"$BUILD_DIR/classes.list" \
  "$TOOLS_DIR/shizuku-api/classes.jar" \
  "$TOOLS_DIR/shizuku-provider/classes.jar" \
  "$TOOLS_DIR/shizuku-aidl/classes.jar" \
  "$TOOLS_DIR/shizuku-shared/classes.jar"

echo "-> Compiling wifi7core native ELF (aarch64-unknown-linux-musl)..."
CARGO_BIN="$HOME/.cargo/bin/cargo"
if [ ! -f "$CARGO_BIN" ]; then
    CARGO_BIN="$(which cargo || true)"
fi
(cd "$PROJECT_DIR/rust" && "$CARGO_BIN" build --target aarch64-unknown-linux-musl --release)
CORE_ELF="$PROJECT_DIR/rust/target/aarch64-unknown-linux-musl/release/wifi7core"
CORE_BYTES=$(wc -c < "$CORE_ELF")
if [ "$CORE_BYTES" -gt 880000 ]; then
    echo "Error: wifi7core is $CORE_BYTES bytes; the release budget is 880000 bytes."
    exit 1
fi
echo "-> wifi7core: $CORE_BYTES / 880000 bytes"
cp -f "$CORE_ELF" "$PROJECT_DIR/app/src/main/assets/wifi7core"
chmod 755 "$PROJECT_DIR/app/src/main/assets/wifi7core"

echo "-> Compiling binderbridge.dex (--release 17)..."
mkdir -p "$BUILD_DIR/binderbridge_classes" "$BUILD_DIR/binderbridge_out"
"$JAVAC_BIN" --release 17 \
  -cp "$TOOLS_DIR/android.jar" \
  -d "$BUILD_DIR/binderbridge_classes" \
  "$PROJECT_DIR/binderbridge/src/com/btmy/wifi7hotspot/binderbridge/"*.java
find "$BUILD_DIR/binderbridge_classes" -name "*.class" > "$BUILD_DIR/binderbridge_classes.list"
"$JAVA_BIN" -cp "$TOOLS_DIR/r8.jar" com.android.tools.r8.D8 \
  --min-api 29 \
  --lib "$TOOLS_DIR/android.jar" \
  --output "$BUILD_DIR/binderbridge_out" \
  @"$BUILD_DIR/binderbridge_classes.list"
cp -f "$BUILD_DIR/binderbridge_out/classes.dex" "$PROJECT_DIR/app/src/main/assets/binderbridge.dex"

echo "-> [5/6] Packaging dex and assets..."
(
  cd "$BUILD_DIR"
  zip -q unaligned.apk classes.dex
  cd "$PROJECT_DIR/app/src/main"
  zip -r -q "$BUILD_DIR/unaligned.apk" assets/
)

echo "-> [6/6] Aligning & Signing APK with uber-apk-signer (v1/v2/v3)..."
SIGN_JAVA_OPTS=()
if "$JAVA_BIN" -version 2>&1 | grep -Eq '"(2[4-9]|[3-9][0-9])'; then
    SIGN_JAVA_OPTS+=(--enable-native-access=ALL-UNNAMED)
fi
"$JAVA_BIN" "${SIGN_JAVA_OPTS[@]}" -jar "$TOOLS_DIR/uber-apk-signer.jar" \
  --apks "$BUILD_DIR/unaligned.apk" \
  --out "$BUILD_DIR" \
  --allowResign > /dev/null

cp "$BUILD_DIR/unaligned-aligned-debugSigned.apk" "$OUTPUT_APK"

echo "SUCCESS: APK created at: $OUTPUT_APK"

if [ "$1" == "--install" ] || [ "$1" == "-i" ]; then
    echo "Installing to connected ADB device..."
    adb install -r "$OUTPUT_APK"
    echo "Installed successfully!"
fi
