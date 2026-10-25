#!/system/bin/sh
# Root-only common-MLD attempt inside an SCC=0 held session.
# A = 36/80 (link0), B = 149/80 (link1); same hostapd, mld_ap=1, mld_id=17.
set -u
umask 077
STAGE=${1:-}
[ -n "$STAGE" ] || exit 1
HOSTAPD=/data/local/tmp/hostapd
CLI=/vendor/bin/hostapd_cli
IW=/system/bin/iw
IP=/system/bin/ip
KR=/data/adb/hu-mlo/hu-mlo-kernel-read
NL=/data/adb/hu-mlo-research/hu-mlo-nl
PHY=$(basename "$(readlink -f /sys/class/net/wlan0/phy80211)")
WIPHY=$(cat "/sys/class/ieee80211/$PHY/index" 2>/dev/null)
TOKEN=$(basename "$STAGE" | sed 's/^hu-scc-//' | cut -c1-8)
A_IFACE="hmloa$TOKEN"
B_IFACE="hmlob$TOKEN"
SESSION=/data/vendor/wifi/hostapd/hu-scc-dual-$(basename "$STAGE" | cut -c1-24)
LOG=$SESSION/patch-daemon.log
TRACE=/sys/kernel/tracing
GROUP="hu_patch_$TOKEN"
INSTANCE="$TRACE/instances/$GROUP"
A_INDEX=''
B_INDEX=''
PID=''
START=''
A_ENABLED=0
B_ENABLED=0
exec 2> "$STAGE/patch-private.stderr"

emit() { printf '%s\n' "$1"; }
fail() { emit "{\"schema_version\":1,\"operation\":\"mld_attach_5g\",\"status\":\"failed\",\"error\":\"$1\",\"detail\":\"$2\",\"a_enabled\":$A_ENABLED,\"b_enabled\":$B_ENABLED}"; exit 1; }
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
    [ -f "$LOG" ] && cp "$LOG" "$STAGE/patch-daemon.log" 2>/dev/null || true
    rm -rf "$SESSION" 2>/dev/null || true
}
trace_setup() {
    [ -d "$TRACE" ] || return 0
    mkdir -p "$INSTANCE" 2>/dev/null || return 0
    echo 0 > "$INSTANCE/tracing_on" 2>/dev/null || true
    printf '%s\n' "p:$GROUP/start qca_cld3_kiwi_v2:wlan_hdd_cfg80211_start_ap requested_link=+32(%x2):u32" >> "$TRACE/kprobe_events" 2>>"$STAGE/patch-kprobe.err" || true
    printf '%s\n' "p:$GROUP/update qca_cld3_kiwi_v2:wlan_hdd_mlo_update" >> "$TRACE/kprobe_events" 2>>"$STAGE/patch-kprobe.err" || true
    printf '%s\n' "p:$GROUP/getlink qca_cld3_kiwi_v2:wlan_hdd_get_mlo_link_id" >> "$TRACE/kprobe_events" 2>>"$STAGE/patch-kprobe.err" || true
    printf '%s\n' "p:$GROUP/attach qca_cld3_kiwi_v2:mlo_ap_vdev_attach" >> "$TRACE/kprobe_events" 2>>"$STAGE/patch-kprobe.err" || true
    printf '%s\n' "p:$GROUP/scan qca_cld3_kiwi_v2:wlan_hdd_cfg80211_scan" >> "$TRACE/kprobe_events" 2>>"$STAGE/patch-kprobe.err" || true
    printf '%s\n' "r:$GROUP/start_ret qca_cld3_kiwi_v2:wlan_hdd_cfg80211_start_ap result=\$retval:s32" >> "$TRACE/kprobe_events" 2>>"$STAGE/patch-kprobe.err" || true
    printf '%s\n' "r:$GROUP/attach_ret qca_cld3_kiwi_v2:mlo_ap_vdev_attach result=\$retval:u32" >> "$TRACE/kprobe_events" 2>>"$STAGE/patch-kprobe.err" || true
    : > "$INSTANCE/trace" 2>/dev/null || true
    [ -d "$INSTANCE/events/$GROUP" ] && echo 1 > "$INSTANCE/events/$GROUP/enable" 2>/dev/null || true
    echo 1 > "$INSTANCE/tracing_on" 2>/dev/null || true
    grep "$GROUP" "$TRACE/kprobe_events" > "$STAGE/patch-kprobe.txt" 2>/dev/null || true
}
trace_stop() {
    [ -d "$INSTANCE" ] || return 0
    echo 0 > "$INSTANCE/tracing_on" 2>/dev/null || true
    [ -d "$INSTANCE/events/$GROUP" ] && echo 0 > "$INSTANCE/events/$GROUP/enable" 2>/dev/null || true
    for e in start update getlink attach scan start_ret attach_ret; do
        printf '%s\n' "-:$GROUP/$e" >> "$TRACE/kprobe_events" 2>/dev/null || true
    done
    rmdir "$INSTANCE" 2>/dev/null || true
}
cleanup() { R=$?; trap - EXIT HUP INT TERM; trace_stop; stop_ap; exit "$R"; }
trap cleanup EXIT
trap 'exit 1' HUP INT TERM

[ "$(id -u)" = 0 ] || fail root_required direct_root_required
[ -d "$STAGE" ] && [ "$(stat -c '%u:%g:%a' "$STAGE")" = '0:0:700' ] || fail stage invalid_stage
[ -x "$HOSTAPD" ] || fail baseline patched_hostapd_missing
[ -z "$(pidof hostapd 2>/dev/null)" ] || fail baseline active_daemon
timeout 5 "$IW" dev > "$STAGE/patch-iw-before.txt" 2>&1 || fail baseline iw_unavailable
! grep -q 'type AP' "$STAGE/patch-iw-before.txt" || fail baseline active_ap

mkdir -p "$SESSION/a" "$SESSION/b" || fail prepare storage_failed
chmod 770 "$SESSION" "$SESSION/a" "$SESSION/b" || fail prepare storage_failed
chown wifi:wifi "$SESSION" "$SESSION/a" "$SESSION/b" || fail prepare storage_failed
PASSWORD=$(od -An -N16 -tx1 /dev/urandom 2>/dev/null | tr -d ' \n')
[ ${#PASSWORD} -eq 32 ] || fail prepare credential_failed
SSID="hotspot-unlock-mld-$(od -An -N3 -tx1 /dev/urandom 2>/dev/null | tr -d ' \n')"
make_conf() {
    side=$1; iface=$2; channel=$3; center=$4
    cat > "$SESSION/$side.conf" <<EOF
interface=$iface
driver=nl80211
ctrl_interface=$SESSION/$side
ssid=$SSID
hw_mode=a
channel=$channel
ieee80211n=1
ht_capab=[HT40+]
ieee80211ac=1
vht_oper_chwidth=1
vht_oper_centr_freq_seg0_idx=$center
ieee80211ax=1
he_oper_chwidth=1
he_oper_centr_freq_seg0_idx=$center
ieee80211be=1
eht_oper_chwidth=1
eht_oper_centr_freq_seg0_idx=$center
mld_ap=1
mld_id=17
wpa=2
wpa_key_mgmt=SAE SAE-EXT-KEY
rsn_pairwise=CCMP
ieee80211w=2
sae_pwe=2
wpa_passphrase=$PASSWORD
EOF
    chown wifi:wifi "$SESSION/$side.conf" || fail prepare storage_failed
    chmod 600 "$SESSION/$side.conf" || fail prepare storage_failed
}
printf 'ssid=%s\npassword=%s\n' "$SSID" "$PASSWORD" > "$STAGE/attach-credentials.txt"
chmod 600 "$STAGE/attach-credentials.txt"
make_conf a "$A_IFACE" 36 42
make_conf b "$B_IFACE" 149 155
sed -i 's/^mld_ap=1/mld_ap=0/; /^mld_id=17/d' "$SESSION/b.conf"
restorecon -R "$SESSION" 2>/dev/null || true

timeout 5 "$IW" phy "$PHY" interface add "$A_IFACE" type __ap >/dev/null 2>&1 ||
    fail create a_driver_rejected
A_INDEX=$(cat "/sys/class/net/$A_IFACE/ifindex" 2>/dev/null)
case "$A_INDEX" in ''|*[!0-9]*) fail create a_missing_ifindex ;; esac
timeout 5 "$IW" phy "$PHY" interface add "$B_IFACE" type __ap >/dev/null 2>&1 ||
    fail create b_driver_rejected
B_INDEX=$(cat "/sys/class/net/$B_IFACE/ifindex" 2>/dev/null)
case "$B_INDEX" in ''|*[!0-9]*) fail create b_missing_ifindex ;; esac

touch "$LOG"; chown wifi:wifi "$LOG" 2>/dev/null || true
trace_setup
setsid "$HOSTAPD" -dd -f "$LOG" -g "$SESSION/global" > "$LOG.stdout" 2>&1 < /dev/null &
for n in 1 2 3 4 5 6 7 8 9 10; do
    PID=$(pidof hostapd 2>/dev/null)
    [ -n "$PID" ] && [ -S "$SESSION/global" ] && break
    sleep 0.3
done
case "$PID" in ''|*' '*) fail start no_unique_pid ;; esac
START=$(awk '{print $22}' "/proc/$PID/stat" 2>/dev/null)
identity || fail start identity_mismatch
[ "$(timeout 5 "$CLI" -p "$SESSION" -i global ping 2>/dev/null)" = PONG ] || fail start no_pong

start_side() {
    side=$1; iface=$2
    ADD=$(timeout 10 "$CLI" -p "$SESSION" -i global raw ADD "$iface" "config=$SESSION/$side.conf" 2>&1)
    printf '%s\n' "$ADD" > "$STAGE/patch-add-$side.txt"
    [ "$ADD" = OK ] || return 1
    for n in 1 2 3 4 5 6 7 8 9 10; do
        [ -d "$SESSION/$side" ] && break
        sleep 0.2
    done
    ENABLE=$(timeout 30 "$CLI" -p "$SESSION/$side" -i "$iface" enable 2>&1)
    printf '%s\n' "$ENABLE" > "$STAGE/patch-enable-$side.txt"
    return 0
}
# ADD B first? No: A must claim 36/80, B tries 149/80 while A is running.
start_side a "$A_IFACE" || fail add_a configuration_rejected
for n in 1 2 3 4 5 6 7 8 9 10; do
    STATE=$(timeout 5 "$CLI" -p "$SESSION/a" -i "$A_IFACE" status 2>/dev/null | awk -F= '$1=="state"{print $2; exit}')
    [ "$STATE" = ENABLED ] && break
    sleep 1
done
[ "$STATE" = ENABLED ] && A_ENABLED=1
(
    sleep 8
    P=$(pidof hostapd 2>/dev/null)
    if [ -n "$P" ]; then
        {
            echo "pid=$P"
            echo "syscall:"; cat "/proc/$P/syscall" 2>/dev/null
            echo "wchan:"; cat "/proc/$P/wchan" 2>/dev/null
            echo "stack:"; cat "/proc/$P/stack" 2>/dev/null
            echo "threads:"; ls "/proc/$P/task" 2>/dev/null
            echo "fd:"; ls -l "/proc/$P/fd" 2>/dev/null | head -20
        } > "$STAGE/patch-hostapd-wait.txt" 2>&1
    fi
) &
start_side b "$B_IFACE" || fail add_b configuration_rejected
for n in 1 2 3 4 5 6 7 8 9 10 11 12 13 14 15 16 17 18 19 20 21 22 23 24 25 26 27 28 29 30; do
    STATE=$(timeout 5 "$CLI" -p "$SESSION/b" -i "$B_IFACE" status 2>/dev/null | awk -F= '$1=="state"{print $2; exit}')
    [ "$STATE" = ENABLED ] && break
    sleep 1
done
[ "$STATE" = ENABLED ] && B_ENABLED=1

A_MLD=$(timeout 5 "$CLI" -p "$SESSION/a" -i "$A_IFACE" status 2>/dev/null | awk -F= '$1 ~ /^mld_addr\[0\]$/ {print $2; exit}')
B_MAC=$(cat "/sys/class/net/$B_IFACE/address" 2>/dev/null)
ADD_LINK_OUT='not_run'
if [ -n "$A_MLD" ] && [ -n "$B_MAC" ]; then
    ADD_LINK_OUT=$(timeout 10 /data/adb/hu-mlo-research/hu-mlo-nl add-link --ifindex "$A_INDEX" --link-id 1 --mld-addr "$A_MLD" --mac "$B_MAC" --freq 5745 --width 3 --center 5775 2>&1)
fi
printf '%s\n' "$ADD_LINK_OUT" > "$STAGE/attach-addlink.txt"
ADD_LINK_B='not_run'
if [ -n "$A_MLD" ] && [ -n "$B_MAC" ]; then
    ADD_LINK_B=$(timeout 10 /data/adb/hu-mlo-research/hu-mlo-nl add-link --ifindex "$B_INDEX" --link-id 1 --mld-addr "$A_MLD" --mac "$B_MAC" --freq 5745 --width 3 --center 5775 2>&1)
fi
printf '%s\n' "$ADD_LINK_B" > "$STAGE/attach-addlink-b.txt"
printf 'a_mld=%s b_mac=%s\n' "$A_MLD" "$B_MAC" > "$STAGE/attach-params.txt"
sleep 2
A_KERNEL=$(timeout 5 "$KR" "$A_INDEX" "$WIPHY" 2>/dev/null || echo null)
B_KERNEL=$(timeout 5 "$KR" "$B_INDEX" "$WIPHY" 2>/dev/null || echo null)

touch "$STAGE/attach-hold-ready"
sleep 1800
cat "$INSTANCE/trace" 2>/dev/null > "$STAGE/attach-trace.txt" || true
trace_stop
dmesg 2>/dev/null | tail -300 > "$STAGE/attach-dmesg.txt" || true
logcat -d -v brief -t 300 2>/dev/null > "$STAGE/attach-logcat.txt" || true
timeout 5 "$CLI" -p "$SESSION/a" -i "$A_IFACE" status 2>/dev/null |
    awk -F= '$1=="state" || $1 ~ /^(freq|channel|mld_id|mld_link_id|mld_addr)\[[0-9]+\]$/ {print}' > "$STAGE/attach-a-status.txt"
timeout 5 "$CLI" -p "$SESSION/b" -i "$B_IFACE" status 2>/dev/null |
    awk -F= '$1=="state" || $1 ~ /^(freq|channel|mld_id|mld_link_id|mld_addr)\[[0-9]+\]$/ {print}' > "$STAGE/attach-b-status.txt"
A_KERNEL='null'; B_KERNEL='null'
if [ -x "$KR" ]; then
    # Includes the top-level channel for non-MLO independent APs.
    A_KERNEL=$(timeout 5 "$KR" "$A_INDEX" "$WIPHY" 2>/dev/null || echo null)
    B_KERNEL=$(timeout 5 "$KR" "$B_INDEX" "$WIPHY" 2>/dev/null || echo null)
elif [ -x "$NL" ]; then
    A_KERNEL=$(timeout 5 "$NL" get "$A_INDEX" "$WIPHY" 2>/dev/null || echo null)
    B_KERNEL=$(timeout 5 "$NL" get "$B_INDEX" "$WIPHY" 2>/dev/null || echo null)
fi
A_OK=0; B_OK=0
case "$A_KERNEL" in *'"link_id":0'*'"frequency_mhz":5180'*'"channel_width_enum":3'*) A_OK=1 ;; esac
case "$B_KERNEL" in *'"link_id":1'*'"frequency_mhz":5745'*'"channel_width_enum":3'*) B_OK=1 ;; esac
emit "{\"schema_version\":1,\"operation\":\"mld_attach_5g\",\"status\":\"completed\",\"a_enabled\":$A_ENABLED,\"b_enabled\":$B_ENABLED,\"a_ifindex\":$A_INDEX,\"b_ifindex\":$B_INDEX,\"wiphy\":$WIPHY,\"a_kernel\":${A_KERNEL},\"b_kernel\":${B_KERNEL}}"
[ "$A_ENABLED" = 1 ] && [ "$B_ENABLED" = 1 ] && [ "$A_OK" = 1 ] && [ "$B_OK" = 1 ] && exit 0
exit 1
