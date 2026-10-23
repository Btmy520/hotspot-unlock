#!/system/bin/sh
# Root-only 6 GHz capability check. This does not change radio settings or start an AP.
set -eu
if [ "$(id -u)" != "0" ]; then
    echo "6 GHz testing requires Root (UID 0) / 6 GHz 测试需要 Root 权限" >&2
    exit 1
fi
CORE_PATH="${WIFI7CORE_PATH:-/data/local/tmp/wifi7core}"
echo "Current Wi-Fi country code:"
cmd wifi get-country-code
echo "Usable 6 GHz SAP primaries at 320 MHz (empty means unavailable):"
"$CORE_PATH" channels --device --json --band 6g --width 320
