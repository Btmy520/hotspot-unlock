#!/system/bin/sh
# Root-only 2.4 + 5 GHz common-MLD AP experiment.
# A = 2.4 GHz ch6/20, B = 5 GHz ch36/80, same hostapd/mld_id.
set -u
umask 077
STAGE=${1:-/data/adb/hu-dualband-$(date +%s)}
HOSTAPD=${HOSTAPD:-/data/local/tmp/hostapd}
CLI=/vendor/bin/hostapd_cli
IW=/system/bin/iw
IP=/system/bin/ip
KR=/data/adb/hu-mlo/hu-mlo-kernel-read
PHY=$(basename "$(readlink -f /sys/class/net/wlan0/phy80211)")
WIPHY=$(cat "/sys/class/ieee80211/$PHY/index" 2>/dev/null)
SUFFIX=$(basename "$STAGE" | tail -c 9)
A_IFACE="hu5$SUFFIX"
B_IFACE="hu24$SUFFIX"
SESSION=/data/vendor/wifi/hostapd/hu-dualband-$(basename "$STAGE" | cut -c1-24)
PID=''
START=''
A_ENABLED=0
B_ENABLED=0
LOG=/data/local/tmp/hu-dualband.log
mkdir -p "$STAGE" || exit 1
exec 2> "$STAGE/private.stderr"

emit() { printf '%s\n' "$1"; }
fail() { emit "{\"schema_version\":1,\"operation\":\"dual_2g4_5g\",\"status\":\"failed\",\"error\":\"$1\",\"detail\":\"$2\",\"a_enabled\":$A_ENABLED,\"b_enabled\":$B_ENABLED}"; exit 1; }
identity() { [ -n "$PID" ] && [ -n "$START" ] && [ -r "/proc/$PID/stat" ] &&
    [ "$(readlink "/proc/$PID/exe" 2>/dev/null)" = "$HOSTAPD" ] &&
    [ "$(awk '{print $22}' "/proc/$PID/stat" 2>/dev/null)" = "$START" ] &&
    [ "$(awk '/^Uid:/ {print $2}' "/proc/$PID/status" 2>/dev/null)" = 1010 ]; }
stop_ap() {
    if identity; then
        kill -TERM "$PID" 2>/dev/null || true
        for n in 1 2 3 4 5 6 7 8; do identity || break; sleep 0.25; done
    fi
    for IF in "$A_IFACE" "$B_IFACE"; do
        [ -n "$IF" ] && [ -e "/sys/class/net/$IF" ] && timeout 5 "$IW" dev "$IF" del >/dev/null 2>&1 || true
    done
    rm -rf "$SESSION" 2>/dev/null || true
}
cleanup() { R=$?; trap - EXIT HUP INT TERM; stop_ap; exit "$R"; }
trap cleanup EXIT
trap 'exit 1' HUP INT TERM

[ "$(id -u)" = 0 ] || fail root_required direct_root_required
mkdir -p "$STAGE" "$SESSION/a" "$SESSION/b" || fail prepare storage_failed
chmod 700 "$STAGE"; chmod 770 "$SESSION" "$SESSION/a" "$SESSION/b" || fail prepare storage_failed
chown wifi:wifi "$SESSION" "$SESSION/a" "$SESSION/b" || fail prepare storage_failed
[ -z "$(pidof hostapd 2>/dev/null)" ] || fail baseline active_daemon
timeout 5 "$IW" dev > "$STAGE/iw-before.txt" 2>&1 || fail baseline iw_unavailable
! grep -q 'type AP' "$STAGE/iw-before.txt" || fail baseline active_ap
[ -x "$HOSTAPD" ] || fail baseline patched_hostapd_missing

PASSWORD=$(od -An -N16 -tx1 /dev/urandom 2>/dev/null | tr -d ' \n')
[ ${#PASSWORD} -eq 32 ] || fail prepare credential_failed
SSID="hotspot-unlock-2g45-$(od -An -N3 -tx1 /dev/urandom 2>/dev/null | tr -d ' \n')"
make_conf() {
    side=$1; iface=$2
    if [ "$side" = a ]; then
        cat > "$SESSION/a.conf" <<EOF
interface=$iface
driver=nl80211
ctrl_interface=$SESSION/a
ssid=$SSID
hw_mode=a
channel=36
ieee80211n=1
ht_capab=[HT40+]
ieee80211ac=1
vht_oper_chwidth=1
vht_oper_centr_freq_seg0_idx=42
ieee80211ax=1
he_oper_chwidth=1
he_oper_centr_freq_seg0_idx=42
ieee80211be=1
eht_oper_chwidth=1
eht_oper_centr_freq_seg0_idx=42
mld_ap=1
mld_id=17
wpa=2
wpa_key_mgmt=SAE SAE-EXT-KEY
rsn_pairwise=CCMP
ieee80211w=2
sae_pwe=2
wpa_passphrase=$PASSWORD
EOF
    else
        cat > "$SESSION/b.conf" <<EOF
interface=$iface
driver=nl80211
ctrl_interface=$SESSION/b
ssid=$SSID
hw_mode=g
channel=6
ieee80211n=1
ieee80211ax=1
ieee80211be=1
mld_ap=0
wpa=2
wpa_key_mgmt=SAE SAE-EXT-KEY
rsn_pairwise=CCMP
ieee80211w=2
sae_pwe=2
wpa_passphrase=$PASSWORD
EOF
    fi
    chown wifi:wifi "$SESSION/$side.conf" || fail prepare storage_failed
    chmod 600 "$SESSION/$side.conf" || fail prepare storage_failed
}
make_conf a "$A_IFACE"
make_conf b "$B_IFACE"
printf 'ssid=%s\npassword=%s\nstage=%s\n' "$SSID" "$PASSWORD" "$STAGE" > "$LOG"
chmod 644 "$LOG"
restorecon -R "$SESSION" 2>/dev/null || true

timeout 5 "$IW" phy "$PHY" interface add "$A_IFACE" type __ap >/dev/null 2>&1 || fail create a_driver_rejected
A_INDEX=$(cat "/sys/class/net/$A_IFACE/ifindex" 2>/dev/null)
case "$A_INDEX" in ''|*[!0-9]*) fail create a_missing_ifindex ;; esac
timeout 5 "$IW" phy "$PHY" interface add "$B_IFACE" type __ap >/dev/null 2>&1 || fail create b_driver_rejected
B_INDEX=$(cat "/sys/class/net/$B_IFACE/ifindex" 2>/dev/null)
case "$B_INDEX" in ''|*[!0-9]*) fail create b_missing_ifindex ;; esac

setsid "$HOSTAPD" -dd -g "$SESSION/global" > "$STAGE/daemon.log" 2>&1 < /dev/null &
for n in 1 2 3 4 5 6 7 8 9 10; do
    PID=$(pidof hostapd 2>/dev/null)
    [ -n "$PID" ] && [ -S "$SESSION/global" ] && break
    sleep 0.3
done
case "$PID" in ''|*' '*) fail start no_unique_pid ;; esac
START=$(awk '{print $22}' "/proc/$PID/stat" 2>/dev/null)
identity || fail start identity_mismatch
start_side() {
    side=$1; iface=$2
    ADD=$(timeout 10 "$CLI" -p "$SESSION" -i global raw ADD "$iface" "config=$SESSION/$side.conf" 2>&1)
    printf '%s\n' "$ADD" > "$STAGE/add-$side.txt"
    [ "$ADD" = OK ] || return 1
    for n in 1 2 3 4 5 6 7 8 9 10; do [ -d "$SESSION/$side" ] && break; sleep 0.2; done
    timeout 20 "$CLI" -p "$SESSION/$side" -i "$iface" enable > "$STAGE/enable-$side.txt" 2>&1 || true
    return 0
}
start_side a "$A_IFACE" || fail add_a configuration_rejected
for n in 1 2 3 4 5 6 7 8 9 10; do
    STATE=$(timeout 5 "$CLI" -p "$SESSION/a" -i "$A_IFACE" status 2>/dev/null | awk -F= '$1=="state"{print $2; exit}')
    [ "$STATE" = ENABLED ] && break
    sleep 1
done
[ "$STATE" = ENABLED ] && A_ENABLED=1
start_side b "$B_IFACE" || fail add_b configuration_rejected
for n in 1 2 3 4 5 6 7 8 9 10 11 12 13 14 15; do
    STATE=$(timeout 5 "$CLI" -p "$SESSION/b" -i "$B_IFACE" status 2>/dev/null | awk -F= '$1=="state"{print $2; exit}')
    [ "$STATE" = ENABLED ] && break
    sleep 1
done
[ "$STATE" = ENABLED ] && B_ENABLED=1
A_MLD=$(timeout 5 "$CLI" -p "$SESSION/a" -i "$A_IFACE" status 2>/dev/null | awk -F= '$1 ~ /^mld_addr\[0\]$/ {print $2; exit}')
B_MAC=$(cat "/sys/class/net/$B_IFACE/address" 2>/dev/null)
ADD_LINK_OUT='skipped'
if [ "${ADD_LINK_MODE:-1}" = 1 ] && [ -n "$A_MLD" ] && [ -n "$B_MAC" ]; then
    ADD_LINK_OUT=$(timeout 10 /data/adb/hu-mlo-research/hu-mlo-nl add-link --ifindex "$B_INDEX" --link-id 1 --mld-addr "$A_MLD" --mac "$B_MAC" --freq 2437 --width 1 --center 2437 2>&1)
fi
printf '%s\n' "$ADD_LINK_OUT" > "$STAGE/addlink.txt"
printf 'a_mld=%s b_mac=%s\n' "$A_MLD" "$B_MAC" > "$STAGE/params.txt"
sleep 2
timeout 5 "$CLI" -p "$SESSION/a" -i "$A_IFACE" status 2>/dev/null |
    awk -F= '$1=="state" || $1 ~ /^(freq|channel|mld_id|mld_link_id|mld_addr)\[[0-9]+\]$/ {print}' > "$STAGE/a-status.txt"
timeout 5 "$CLI" -p "$SESSION/b" -i "$B_IFACE" status 2>/dev/null |
    awk -F= '$1=="state" || $1 ~ /^(freq|channel|mld_id|mld_link_id|mld_addr)\[[0-9]+\]$/ {print}' > "$STAGE/b-status.txt"
A_KERNEL='null'; B_KERNEL='null'
if [ -x "$KR" ]; then
    A_KERNEL=$(timeout 5 "$KR" "$A_INDEX" "$WIPHY" 2>/dev/null || echo null)
    B_KERNEL=$(timeout 5 "$KR" "$B_INDEX" "$WIPHY" 2>/dev/null || echo null)
fi
A_OK=0; B_OK=0
case "$A_KERNEL" in *'"frequency_mhz":5180'*'"channel_width_enum":3'*) A_OK=1 ;; esac
case "$B_KERNEL" in *'"frequency_mhz":2437'*) B_OK=1 ;; esac
emit "{\"schema_version\":1,\"operation\":\"dual_2g4_5g\",\"status\":\"completed\",\"a_enabled\":$A_ENABLED,\"b_enabled\":$B_ENABLED,\"a_ifindex\":$A_INDEX,\"b_ifindex\":$B_INDEX,\"wiphy\":$WIPHY,\"a_kernel\":${A_KERNEL},\"b_kernel\":${B_KERNEL}}"
# Hold for host client verification; touch $STAGE/stop to end.
n=0
while [ "$n" -lt 600 ]; do
    [ -e "$STAGE/stop" ] && break
    sleep 1
    n=$((n + 1))
done
[ "$A_ENABLED" = 1 ] && [ "$B_ENABLED" = 1 ] && [ "$A_OK" = 1 ] && [ "$B_OK" = 1 ] && exit 0
exit 1
