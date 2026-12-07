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

# shellcheck source=scripts/_resolve-android-sdk.sh
source "$PROJECT_DIR/scripts/_resolve-android-sdk.sh"
ANDROID_JAR="$(resolve_android_jar "$PROJECT_DIR")"
AAPT2_BIN="$(resolve_aapt2 "$PROJECT_DIR")"
D8_JAR="$(resolve_d8_jar "$PROJECT_DIR")"
echo "-> Using android.jar: $ANDROID_JAR"
echo "-> Using aapt2:       $AAPT2_BIN"
echo "-> Using d8/r8:       $D8_JAR"

rm -rf "$BUILD_DIR"
mkdir -p "$BUILD_DIR/classes"

mapfile -t SHIZUKU_JARS < <(resolve_shizuku_jars "$PROJECT_DIR" "$BUILD_DIR/shizuku-jars")
SHIZUKU_CP="$(IFS=:; echo "${SHIZUKU_JARS[*]}")"

echo "-> [1/6] Compiling resources with AAPT2..."
"$AAPT2_BIN" compile \
  --dir "$PROJECT_DIR/app/src/main/res" \
  -o "$BUILD_DIR/resources.zip"

echo "-> [2/6] Linking APK with AAPT2..."
"$AAPT2_BIN" link \
  -I "$ANDROID_JAR" \
  --manifest "$PROJECT_DIR/app/src/main/AndroidManifest.xml" \
  --min-sdk-version 29 \
  --target-sdk-version 34 \
  --version-code 15 \
  --version-name "1.10.0" \
  -o "$BUILD_DIR/unaligned.apk" \
  --java "$PROJECT_DIR/app/src/main/java" \
  --auto-add-overlay \
  "$BUILD_DIR/resources.zip"

echo "-> [3/6] Compiling Java sources (--release 17)..."
"$JAVAC_BIN" --release 17 \
  -cp "$ANDROID_JAR:$SHIZUKU_CP" \
  -d "$BUILD_DIR/classes" \
  "$PROJECT_DIR/app/src/main/java/com/btmy/wifi7hotspot"/*.java

echo "-> [4/6] Converting bytecode with D8..."
find "$BUILD_DIR/classes" -name "*.class" > "$BUILD_DIR/classes.list"
"$JAVA_BIN" -cp "$D8_JAR" com.android.tools.r8.D8 \
  --min-api 29 \
  --lib "$ANDROID_JAR" \
  --output "$BUILD_DIR/" \
  @"$BUILD_DIR/classes.list" \
  "${SHIZUKU_JARS[@]}"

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
"$JAVAC_BIN" --release 17 -Xlint:all -Werror \
  -cp "$ANDROID_JAR" \
  -d "$BUILD_DIR/binderbridge_classes" \
  "$PROJECT_DIR/binderbridge/src/com/btmy/wifi7hotspot/binderbridge/"*.java
find "$BUILD_DIR/binderbridge_classes" -name "*.class" > "$BUILD_DIR/binderbridge_classes.list"
"$JAVA_BIN" -cp "$D8_JAR" com.android.tools.r8.D8 \
  --min-api 29 \
  --lib "$ANDROID_JAR" \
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

SIGNER_JAR="${UBER_APK_SIGNER:-}"
if [ -z "$SIGNER_JAR" ] && [ -f "$TOOLS_DIR/uber-apk-signer.jar" ]; then
    SIGNER_JAR="$TOOLS_DIR/uber-apk-signer.jar"
fi

ZIPALIGN_BIN="$(resolve_sdk_build_tool "$PROJECT_DIR" "zipalign" 2>/dev/null || true)"
ALIGNED_APK="$BUILD_DIR/unaligned.apk"
SKIP_SIGNER_ALIGN=()
if [ -n "$ZIPALIGN_BIN" ] && [ -x "$ZIPALIGN_BIN" ]; then
    echo "-> Aligning APK to 64 KB page boundaries (zipalign -P 64)..."
    if "$ZIPALIGN_BIN" -f -P 64 4 "$BUILD_DIR/unaligned.apk" "$BUILD_DIR/aligned64k.apk"; then
        ALIGNED_APK="$BUILD_DIR/aligned64k.apk"
        SKIP_SIGNER_ALIGN=(--skipZipAlign)
    fi
fi

if [ -n "$SIGNER_JAR" ] && [ -f "$SIGNER_JAR" ]; then
    echo "-> [6/6] Signing APK with uber-apk-signer (v1/v2/v3)..."
    SIGN_JAVA_OPTS=()
    if "$JAVA_BIN" -version 2>&1 | grep -Eq '"(2[4-9]|[3-9][0-9])'; then
        SIGN_JAVA_OPTS+=(--enable-native-access=ALL-UNNAMED)
    fi
    "$JAVA_BIN" "${SIGN_JAVA_OPTS[@]}" -jar "$SIGNER_JAR" \
      --apks "$ALIGNED_APK" \
      --out "$BUILD_DIR" \
      "${SKIP_SIGNER_ALIGN[@]}" \
      --allowResign > /dev/null
    SIGNED_OUT="$(find "$BUILD_DIR" -maxdepth 1 -name '*debugSigned.apk' | head -n 1)"
    cp "$SIGNED_OUT" "$OUTPUT_APK"
else
    echo "-> [6/6] Aligning & Signing APK with Android SDK zipalign + apksigner..."
    APKSIGNER_BIN="$(resolve_sdk_build_tool "$PROJECT_DIR" "apksigner")"
    DEBUG_KS="${ANDROID_DEBUG_KEYSTORE:-$HOME/.android/debug.keystore}"
    if [ ! -f "$DEBUG_KS" ]; then
        mkdir -p "$(dirname "$DEBUG_KS")"
        "$(dirname "$JAVA_BIN")/keytool" -genkeypair -v \
          -keystore "$DEBUG_KS" -storepass android -alias androiddebugkey \
          -keypass android -keyalg RSA -keysize 2048 -validity 10000 \
          -dname "CN=Android Debug,O=Android,C=US" >/dev/null 2>&1
    fi
    if [ "$ALIGNED_APK" = "$BUILD_DIR/unaligned.apk" ]; then
        "$ZIPALIGN_BIN" -f -p 4 "$BUILD_DIR/unaligned.apk" "$BUILD_DIR/aligned.apk"
        ALIGNED_APK="$BUILD_DIR/aligned.apk"
    fi
    "$APKSIGNER_BIN" sign --ks "$DEBUG_KS" --ks-pass pass:android \
      --ks-key-alias androiddebugkey --key-pass pass:android \
      --out "$OUTPUT_APK" "$ALIGNED_APK"
fi

echo "SUCCESS: APK created at: $OUTPUT_APK"

if [ "$1" == "--install" ] || [ "$1" == "-i" ]; then
    echo "Installing to connected ADB device..."
    adb install -r "$OUTPUT_APK"
    echo "Installed successfully!"
fi
