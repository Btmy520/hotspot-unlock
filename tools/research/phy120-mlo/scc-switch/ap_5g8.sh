#!/system/bin/sh
# Root-only 5.8 GHz AP attempt inside an already-held SCC=0 session.
# The caller owns SCC reload/restore; this script owns only its AP and netdev.
set -u
umask 077
STAGE=${1:-}
[ -n "$STAGE" ] || exit 1
HOSTAPD=/vendor/bin/hw/hostapd
CLI=/vendor/bin/hostapd_cli
IW=/system/bin/iw
IP=/system/bin/ip
NL=/data/adb/hu-mlo-research/hu-mlo-nl
SESSION=/data/vendor/wifi/hostapd/hu-scc-ap-$(basename "$STAGE" | cut -c1-24)
IFACE=''
PID=''
START=''
SOCKET=''
ENABLED=0
exec 2> "$STAGE/ap-private.stderr"

emit() { printf '%s\n' "$1"; }
fail() { emit "{\"schema_version\":1,\"operation\":\"scc_ap_5g8\",\"status\":\"failed\",\"error\":\"$1\",\"detail\":\"$2\"}"; exit 1; }
identity() { [ -n "$PID" ] && [ -n "$START" ] && [ -r "/proc/$PID/stat" ] &&
    [ "$(readlink "/proc/$PID/exe" 2>/dev/null)" = "$HOSTAPD" ] &&
    [ "$(awk '{print $22}' "/proc/$PID/stat" 2>/dev/null)" = "$START" ] &&
    [ "$(awk '/^Uid:/ {print $2}' "/proc/$PID/status" 2>/dev/null)" = 1010 ]; }
stop_ap() {
    if identity; then
        kill -TERM "$PID" 2>/dev/null || true
        for n in 1 2 3 4 5 6 7 8; do identity || break; sleep 0.25; done
    fi
    [ -n "$IFACE" ] && [ -e "/sys/class/net/$IFACE" ] && timeout 5 "$IW" dev "$IFACE" del >/dev/null 2>&1 || true
    rm -rf "$SESSION" 2>/dev/null || true
}
cleanup() { R=$?; trap - EXIT HUP INT TERM; stop_ap; exit "$R"; }
trap cleanup EXIT
trap 'exit 1' HUP INT TERM

[ "$(id -u)" = 0 ] || fail root_required direct_root_required
[ -d "$STAGE" ] && [ "$(stat -c '%u:%g:%a' "$STAGE")" = '0:0:700' ] || fail stage invalid_stage
[ -z "$(pidof hostapd 2>/dev/null)" ] || fail baseline active_daemon
timeout 5 "$IW" dev > "$STAGE/ap-iw-before.txt" 2>&1 || fail baseline iw_unavailable
! grep -q 'type AP' "$STAGE/ap-iw-before.txt" || fail baseline active_ap

PHY=$(basename "$(readlink -f /sys/class/net/wlan0/phy80211)")
WIPHY=$(cat "/sys/class/ieee80211/$PHY/index" 2>/dev/null)
case "$WIPHY" in ''|*[!0-9]*) fail baseline wiphy_missing ;; esac
TOKEN=$(basename "$STAGE" | cut -c1-8)
IFACE="hmloa$TOKEN"
[ ! -e "/sys/class/net/$IFACE" ] || fail baseline interface_collision
SSID="hotspot-unlock-scc-$(od -An -N3 -tx1 /dev/urandom 2>/dev/null | tr -d ' \n')"
PASSWORD=$(od -An -N16 -tx1 /dev/urandom 2>/dev/null | tr -d ' \n')
[ ${#PASSWORD} -eq 32 ] || fail prepare credential_failed

mkdir -p "$SESSION/ctrl" || fail prepare storage_failed
chmod 770 "$SESSION" "$SESSION/ctrl" || fail prepare storage_failed
chown wifi:wifi "$SESSION" "$SESSION/ctrl" || fail prepare storage_failed
cat > "$SESSION/ap.conf" <<EOF
interface=$IFACE
driver=nl80211
ctrl_interface=$SESSION/ctrl
ssid=$SSID
hw_mode=a
channel=149
ieee80211n=1
ht_capab=[HT40+]
ieee80211ac=1
vht_oper_chwidth=1
vht_oper_centr_freq_seg0_idx=155
ieee80211ax=1
he_oper_chwidth=1
he_oper_centr_freq_seg0_idx=155
ieee80211be=1
eht_oper_chwidth=1
eht_oper_centr_freq_seg0_idx=155
mld_ap=1
mld_id=17
wpa=2
wpa_key_mgmt=SAE SAE-EXT-KEY
rsn_pairwise=CCMP
ieee80211w=2
sae_pwe=2
wpa_passphrase=$PASSWORD
EOF
chown wifi:wifi "$SESSION/ap.conf" || fail prepare storage_failed
chmod 600 "$SESSION/ap.conf" || fail prepare storage_failed
restorecon -R "$SESSION" 2>/dev/null || true

timeout 5 "$IW" phy "$PHY" interface add "$IFACE" type __ap >/dev/null 2>&1 ||
    fail create driver_rejected
IFINDEX=$(cat "/sys/class/net/$IFACE/ifindex" 2>/dev/null)
case "$IFINDEX" in ''|*[!0-9]*) fail create missing_ifindex ;; esac
# Leave the interface down; hostapd installs its link address during ADD.
setsid "$HOSTAPD" -dd -g "$SESSION/global" > "$STAGE/ap-daemon.log" 2>&1 < /dev/null &
for n in 1 2 3 4 5 6 7 8 9 10; do
    PID=$(pidof hostapd 2>/dev/null)
    [ -n "$PID" ] && [ -S "$SESSION/global" ] && break
    sleep 0.3
done
case "$PID" in ''|*' '*) fail start no_unique_pid ;; esac
START=$(awk '{print $22}' "/proc/$PID/stat" 2>/dev/null)
identity || fail start identity_mismatch
SOCKET=$(stat -c '%u:%d:%i' "$SESSION/global")
case "$SOCKET" in 1010:*) ;; *) fail start socket_owner ;; esac
[ "$(timeout 5 "$CLI" -p "$SESSION" -i global ping 2>/dev/null)" = PONG ] || fail start no_pong
ADD=$(timeout 10 "$CLI" -p "$SESSION" -i global raw ADD "$IFACE" "config=$SESSION/ap.conf" 2>&1)
[ "$ADD" = OK ] || fail add configuration_rejected
timeout 5 "$CLI" -p "$SESSION/ctrl" -i "$IFACE" enable >/dev/null 2>&1 || fail enable command_rejected
for n in 1 2 3 4 5 6 7 8 9 10 11 12 13 14 15; do
    STATE=$(timeout 5 "$CLI" -p "$SESSION/ctrl" -i "$IFACE" status 2>/dev/null | awk -F= '$1=="state"{print $2; exit}')
    [ "$STATE" = ENABLED ] && break
    sleep 1
done
timeout 5 "$CLI" -p "$SESSION/ctrl" -i "$IFACE" status 2>/dev/null |
    awk -F= '$1=="state" || $1 ~ /^(freq|channel|secondary_channel|vht_oper_chwidth|he_oper_chwidth|eht_oper_chwidth|mld_id|mld_link_id|mld_addr)\[[0-9]+\]$/ {print}' > "$STAGE/ap-status.txt"
FREQ=$(awk -F= '$1=="freq"{print $2; exit}' "$STAGE/ap-status.txt")
CHANNEL=$(awk -F= '$1=="channel"{print $2; exit}' "$STAGE/ap-status.txt")
KERNEL='null'
if [ -x "$NL" ]; then
    KERNEL=$(timeout 5 "$NL" get "$IFINDEX" "$WIPHY" 2>/dev/null || echo null)
fi
if [ "$STATE" = ENABLED ]; then ENABLED=1; fi
K_OK=0
case "$KERNEL" in
    *'"frequency_mhz":5745'*'"channel_width_enum":3'*) K_OK=1 ;;
esac
emit "{\"schema_version\":1,\"operation\":\"scc_ap_5g8\",\"status\":\"completed\",\"enabled\":$ENABLED,\"native_state\":\"${STATE:-unknown}\",\"freq\":${FREQ:-null},\"channel\":${CHANNEL:-null},\"ifindex\":$IFINDEX,\"wiphy\":$WIPHY,\"kernel\":${KERNEL}}"
[ "$ENABLED" = 1 ] && [ "$K_OK" = 1 ] && exit 0
exit 1
