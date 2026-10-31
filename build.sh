#!/usr/bin/env bash
set -e

PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
TOOLS_DIR="$PROJECT_DIR/tools"
BUILD_DIR="$PROJECT_DIR/build"
OUTPUT_APK="$PROJECT_DIR/hotspot-unlock.apk"

echo "=== hotspot unlock (OPPO/OnePlus) Build Pipeline ==="

# Check Java
JAVA_BIN="/opt/openjdk/jdk-17.0.2/bin/java"
JAVAC_BIN="/opt/openjdk/jdk-17.0.2/bin/javac"
if [ ! -f "$JAVAC_BIN" ]; then
    JAVAC_BIN="$(which javac || true)"
    JAVA_BIN="$(which java || true)"
fi

if [ -z "$JAVAC_BIN" ]; then
    echo "Error: Java compiler (javac) not found."
    exit 1
fi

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

echo "-> [3/6] Compiling Java sources..."
"$JAVAC_BIN" -source 1.8 -target 1.8 \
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

echo "-> Compiling binderbridge.dex..."
mkdir -p "$BUILD_DIR/binderbridge_classes" "$BUILD_DIR/binderbridge_out"
"$JAVAC_BIN" -source 1.8 -target 1.8 \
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
"$JAVA_BIN" -jar "$TOOLS_DIR/uber-apk-signer.jar" \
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
