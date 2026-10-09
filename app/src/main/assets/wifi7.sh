#!/system/bin/sh
# All-in-One Wi-Fi 7 Hotspot Manager for Find X7 Ultra

ACTION="$1"

case "$ACTION" in
    160m|160M|5g-160m|36)
        echo "[+] Configuring 5 GHz Channel 36 (160 MHz Band) Wi-Fi 7 Hotspot..."
        cmd wifi force-overlay-config-value bool config_wifiSoftapIeee80211beSupported enabled true >/dev/null 2>&1
        cmd wifi force-overlay-config-value bool config_wifiSoftapAcsIncludeDfs enabled true >/dev/null 2>&1
        CLASSPATH=/data/local/tmp/wifi7ap.dex app_process /data/local/tmp EnableWifi7Hotspot 160m
        echo "[+] Restarting hotspot on Channel 36 (160 MHz)..."
        CLASSPATH=/data/local/tmp/stoptether.dex app_process /data/local/tmp StopTethering >/dev/null 2>&1
        sleep 1
        CLASSPATH=/data/local/tmp/startsimple.dex app_process /data/local/tmp StartTetheringSimple >/dev/null 2>&1
        echo "[✓] 160 MHz Channel 36 Wi-Fi 7 Hotspot is RUNNING!"
        ;;
    6g|6G)
        echo "[+] Configuring 6 GHz (Wi-Fi 6E/7) Hotspot with WPA3-SAE..."
        cmd wifi force-overlay-config-value bool config_wifiSoftapIeee80211beSupported enabled true >/dev/null 2>&1
        cmd wifi force-overlay-config-value bool config_wifiSoftap6ghzSupported enabled true >/dev/null 2>&1
        CLASSPATH=/data/local/tmp/wifi7ap.dex app_process /data/local/tmp EnableWifi7Hotspot 6g
        echo "[+] Restarting hotspot on 6 GHz..."
        CLASSPATH=/data/local/tmp/stoptether.dex app_process /data/local/tmp StopTethering >/dev/null 2>&1
        sleep 1
        CLASSPATH=/data/local/tmp/startsimple.dex app_process /data/local/tmp StartTetheringSimple >/dev/null 2>&1
        echo "[✓] 6 GHz Wi-Fi 7 Hotspot is RUNNING!"
        ;;
    5g|5G)
        echo "[+] Configuring 5 GHz Wi-Fi 7 Hotspot..."
        cmd wifi force-overlay-config-value bool config_wifiSoftapIeee80211beSupported enabled true >/dev/null 2>&1
        CLASSPATH=/data/local/tmp/wifi7ap.dex app_process /data/local/tmp EnableWifi7Hotspot 5g
        echo "[+] Restarting hotspot on 5 GHz..."
        CLASSPATH=/data/local/tmp/stoptether.dex app_process /data/local/tmp StopTethering >/dev/null 2>&1
        sleep 1
        CLASSPATH=/data/local/tmp/startsimple.dex app_process /data/local/tmp StartTetheringSimple >/dev/null 2>&1
        echo "[✓] 5 GHz Wi-Fi 7 Hotspot is RUNNING!"
        ;;
    2.4g|2.4G|2g|2G)
        echo "[+] Configuring 2.4 GHz Wi-Fi 7 Hotspot..."
        cmd wifi force-overlay-config-value bool config_wifiSoftapIeee80211beSupported enabled true >/dev/null 2>&1
        CLASSPATH=/data/local/tmp/wifi7ap.dex app_process /data/local/tmp EnableWifi7Hotspot 2.4g
        echo "[+] Restarting hotspot on 2.4 GHz..."
        CLASSPATH=/data/local/tmp/stoptether.dex app_process /data/local/tmp StopTethering >/dev/null 2>&1
        sleep 1
        CLASSPATH=/data/local/tmp/startsimple.dex app_process /data/local/tmp StartTetheringSimple >/dev/null 2>&1
        echo "[✓] 2.4 GHz Wi-Fi 7 Hotspot is RUNNING!"
        ;;
    on|start)
        echo "[+] Starting Wi-Fi 7 Hotspot..."
        cmd wifi force-overlay-config-value bool config_wifiSoftapIeee80211beSupported enabled true >/dev/null 2>&1
        CLASSPATH=/data/local/tmp/wifi7ap.dex app_process /data/local/tmp EnableWifi7Hotspot keep
        CLASSPATH=/data/local/tmp/startsimple.dex app_process /data/local/tmp StartTetheringSimple >/dev/null 2>&1
        echo "[✓] Wi-Fi 7 Hotspot started!"
        ;;
    off|stop)
        echo "[+] Stopping Hotspot..."
        CLASSPATH=/data/local/tmp/stoptether.dex app_process /data/local/tmp StopTethering >/dev/null 2>&1
        echo "[✓] Hotspot stopped."
        ;;
    status|"")
        echo "=== Current Hotspot Status ==="
        dumpsys wifi | grep -i 'mCurrentSoftApInfoMap' | head -n 1
        dumpsys wifi | grep -i 'mCurrentSoftApConfiguration' -A 18 | head -n 19 | grep -E 'ssid|bssid|Channels|Ieee80211|SecurityType'
        ;;
    *)
        echo "Usage: sh /data/local/tmp/wifi7.sh [160m | 6g | 5g | 2.4g | on | off | status]"
        ;;
esac
