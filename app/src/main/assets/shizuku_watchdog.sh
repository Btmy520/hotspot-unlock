#!/system/bin/sh
# Autonomous Shizuku Wireless Watchdog & Keep-Alive Daemon

export PATH="/system/bin:/system/xbin:/data/local/tmp:$PATH"

# 1. Lock ADB TCP port 5555 so phone is always accessible wirelessly
setprop service.adb.tcp.port 5555

# 2. Infinite keep-alive loop
while true; do
    # Check if shizuku_server process is currently running
    if ! ps -ef | grep -v grep | grep -q "shizuku_server"; then
        # Dynamically locate Shizuku native starter binary across architectures
        APK_PATH=$(pm path moe.shizuku.privileged.api 2>/dev/null | head -n 1 | sed 's/package://')
        if [ -n "$APK_PATH" ]; then
            APK_DIR=$(dirname "$APK_PATH")
            STARTER=$(find "$APK_DIR/lib" -name "libshizuku.so" 2>/dev/null | head -n 1)
            if [ -n "$STARTER" ] && [ -x "$STARTER" ]; then
                "$STARTER" >/dev/null 2>&1
            fi
        fi
    fi
    sleep 8
done
