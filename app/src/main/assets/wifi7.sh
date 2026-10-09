#!/system/bin/sh
# All-in-One Wi-Fi 7 Hotspot Manager for Find X7 Ultra

ACTION="$1"
ENGINE_DEX="/data/local/tmp/hotspotengine.dex"

# If hotspotengine.dex is missing, fall back if any
ensure_engine() {
    if [ ! -f "$ENGINE_DEX" ]; then
        if [ -f "/data/local/tmp/wifi7ap.dex" ]; then
            ENGINE_DEX="/data/local/tmp/wifi7ap.dex"
        fi
    fi
}

ensure_engine

case "$ACTION" in
    tune|apply|start)
        shift
        cmd wifi force-overlay-config-value bool config_wifiSoftapIeee80211beSupported enabled true >/dev/null 2>&1
        cmd wifi force-overlay-config-value bool config_wifiSoftapAcsIncludeDfs enabled true >/dev/null 2>&1
        CLASSPATH="$ENGINE_DEX" app_process /data/local/tmp com.btmy.wifi7hotspot.HotspotEngine start "$@"
        ;;
    160m|160M|5g-160m|36)
        cmd wifi force-overlay-config-value bool config_wifiSoftapIeee80211beSupported enabled true >/dev/null 2>&1
        cmd wifi force-overlay-config-value bool config_wifiSoftapAcsIncludeDfs enabled true >/dev/null 2>&1
        CLASSPATH="$ENGINE_DEX" app_process /data/local/tmp com.btmy.wifi7hotspot.HotspotEngine start --band 5g --width 160 --channel 36 --sec wpa3 --be true
        ;;
    6g|6G)
        cmd wifi force-overlay-config-value bool config_wifiSoftapIeee80211beSupported enabled true >/dev/null 2>&1
        cmd wifi force-overlay-config-value bool config_wifiSoftap6ghzSupported enabled true >/dev/null 2>&1
        CLASSPATH="$ENGINE_DEX" app_process /data/local/tmp com.btmy.wifi7hotspot.HotspotEngine start --band 6g --width 320 --channel 0 --sec wpa3 --be true
        ;;
    5g|5G)
        cmd wifi force-overlay-config-value bool config_wifiSoftapIeee80211beSupported enabled true >/dev/null 2>&1
        CLASSPATH="$ENGINE_DEX" app_process /data/local/tmp com.btmy.wifi7hotspot.HotspotEngine start --band 5g --width 80 --channel 149 --sec wpa3 --be true
        ;;
    2.4g|2.4G|2g|2G)
        cmd wifi force-overlay-config-value bool config_wifiSoftapIeee80211beSupported enabled true >/dev/null 2>&1
        CLASSPATH="$ENGINE_DEX" app_process /data/local/tmp com.btmy.wifi7hotspot.HotspotEngine start --band 2.4g --width 40 --channel 6 --sec wpa2 --be true
        ;;
    on)
        cmd wifi force-overlay-config-value bool config_wifiSoftapIeee80211beSupported enabled true >/dev/null 2>&1
        CLASSPATH="$ENGINE_DEX" app_process /data/local/tmp com.btmy.wifi7hotspot.HotspotEngine start --band 5g --width 160 --channel 36 --sec wpa3 --be true
        ;;
    off|stop)
        CLASSPATH="$ENGINE_DEX" app_process /data/local/tmp com.btmy.wifi7hotspot.HotspotEngine stop
        ;;
    status|"")
        echo "=== Current Hotspot Status ==="
        dumpsys wifi | grep -i 'mCurrentSoftApInfoMap' | head -n 1
        dumpsys wifi | grep -i 'mCurrentSoftApConfiguration' -A 18 | head -n 19 | grep -E 'ssid|bssid|Channels|Ieee80211|SecurityType'
        ;;
    *)
        # Pass directly to HotspotEngine
        CLASSPATH="$ENGINE_DEX" app_process /data/local/tmp com.btmy.wifi7hotspot.HotspotEngine "$ACTION" "$@"
        ;;
esac
