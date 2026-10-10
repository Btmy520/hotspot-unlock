#!/system/bin/sh
# All-in-One Wi-Fi 7 Hotspot Shell Wrapper (delegates to wifi7core native engine)

CORE="/data/local/tmp/wifi7core"

if [ ! -f "$CORE" ]; then
    echo "[!] Error: /data/local/tmp/wifi7core not found"
    exit 1
fi
chmod 755 "$CORE"

ACTION="$1"

case "$ACTION" in
    160m|160M|5g-160m)
        exec "$CORE" apply --band 5g --width 160 --sec wpa3 --be true
        ;;
    6g|6G)
        exec "$CORE" apply --band 6g --width 320 --sec wpa3 --be true
        ;;
    5g|5G)
        exec "$CORE" apply --band 5g --width 80 --channel 149 --sec wpa3 --be true
        ;;
    2.4g|2.4G|2g|2G)
        exec "$CORE" apply --band 2.4g --width 40 --channel 6 --sec wpa2 --be true
        ;;
    stop|off)
        exec "$CORE" stop
        ;;
    status|"")
        exec "$CORE" status
        ;;
    apply|tune|start)
        shift
        exec "$CORE" apply "$@"
        ;;
    *)
        exec "$CORE" "$@"
        ;;
esac
