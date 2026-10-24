#!/system/bin/sh
# Research-only: start a second vendor hostapd for one netdev (B), while the
# first hostapd keeps link0 (A). Tests whether B can become the common MLD's
# link1 without changing the saved hotspot configuration.
#
# Usage: second_hostapd.sh <pre_add_link:0|1>
#   0: start B hostapd directly (B is the first/only interface in its process)
#   1: first call hu-mlo-nl add-link on B, then start B hostapd
set -u
umask 077
BASE=/data/adb/hu-mlo
RESEARCH=/data/adb/hu-mlo-research
CONTROL=$BASE/mlo-control.sh
NL=$RESEARCH/hu-mlo-nl
PRE_ADD=${1:-0}
OMIT_MLD=${2:-0}
A_PID=''
A_IFACE=''
A_INDEX=''
A_PHY=''
A_WIPHY=''
A_SESSION=''
A_SSID=''
A_PASSWORD=''
MLD=''
B_IFACE=''
B_INDEX=''
B_MAC=''
B_SESSION=''
B_PID=''
B_START=''
B_SOCKET=''
B_STARTED=0
FINISHED=0
RESULT=1
exec 2> /dev/null

emit() { printf '%s\n' "$1"; }
fail() {
    emit "{\"schema_version\":1,\"operation\":\"second_hostapd\",\"status\":\"failed\",\"error\":\"$1\",\"detail\":\"$2\",\"pre_add_link\":$PRE_ADD,\"omit_mld_addr\":$OMIT_MLD}"
    exit 1
}

# --- ownership helpers ------------------------------------------------------

identity() {
    _pid=$1
    _start=$2
    [ -n "$_pid" ] && [ -n "$_start" ] && [ -r "/proc/$_pid/stat" ] &&
    [ "$(readlink "/proc/$_pid/exe" 2>/dev/null)" = /vendor/bin/hw/hostapd ] &&
    [ "$(awk '{print $22}' "/proc/$_pid/stat" 2>/dev/null)" = "$_start" ] &&
    [ "$(awk '/^Uid:/ {print $2}' "/proc/$_pid/status" 2>/dev/null)" = 1010 ]
}

socket_ok() {
    [ -n "$1" ] && [ -S "$1" ] && [ ! -L "$1" ] &&
    [ "$(stat -c '%u' "$1")" = 1010 ]
}

# --- cleanup ---------------------------------------------------------------

stop_b() {
    [ "$B_STARTED" -eq 1 ] || return 0
    if identity "$B_PID" "$B_START"; then
        kill -TERM "$B_PID" 2>/dev/null || true
        for _n in 1 2 3 4 5 6 7 8; do identity "$B_PID" "$B_START" || break; sleep 0.25; done
        identity "$B_PID" "$B_START" && return 1
        return 0
    fi
    return 1
}

delete_b() {
    [ -n "$B_IFACE" ] || return 0
    [ -e "/sys/class/net/$B_IFACE" ] || return 0
    B_STARTED=0
    timeout 5 /system/bin/iw dev "$B_IFACE" del >/dev/null 2>&1 || true
    [ ! -e "/sys/class/net/$B_IFACE" ]
}

cleanup_now() {
    # Never delete B while its hostapd identity is unresolved.
    stop_b >/dev/null 2>&1 || return 1
    delete_b >/dev/null 2>&1 || return 1
    rm -rf "$B_SESSION" 2>/dev/null
    # Only after B is gone can pidof hostapd be unique again for the A control.
    if [ -n "$A_IFACE" ]; then
        timeout 60 "$CONTROL" stop >/dev/null 2>&1 || true
    fi
}

cleanup() {
    RESULT=$?
    trap - EXIT TERM INT
    cleanup_now
    # A failure already printed its own JSON; do not append a second line.
    [ "$FINISHED" -eq 0 ] && exit "$RESULT"
}

# --- main ------------------------------------------------------------------

[ "$(id -u)" = 0 ] || fail root_required direct_root_required
[ -x "$CONTROL" ] || fail control_missing private_asset_missing
[ -x "$NL" ] || fail nl_missing research_asset_missing
[ -z "$(pidof hostapd 2>/dev/null)" ] || fail baseline active_daemon
timeout 5 /data/local/tmp/wifi7core links --json 2>/dev/null | grep -qE '"state"[[:space:]]*:[[:space:]]*"no_ap"' ||
    fail baseline active_ap

START=$(timeout 120 "$CONTROL" start 2>/dev/null)
case "$START" in
    *'"status":"started"'*) ;;
    *) fail a_start a_hostapd_not_started ;;
esac
[ -f "$BASE/state/state.env" ] || fail a_state state_missing
. "$BASE/state/state.env"
A_PID=$PID
A_IFACE=$INTERFACE
A_INDEX=$IFINDEX
A_PHY=$PHYDEV
A_WIPHY=$WIPHY_INDEX
A_SESSION=$SESSION
A_SSID=$SSID
A_PASSWORD=$PASSWORD

MLD=$(timeout 5 /vendor/bin/hostapd_cli -p "$A_SESSION/link-a" -i "$A_IFACE" status 2>/dev/null |
    awk -F= '$1 == "mld_addr[0]" {print $2; exit}')
[ -n "$MLD" ] || fail mld_address read_failed

UUID=$(cat /proc/sys/kernel/random/uuid 2>/dev/null)
case "$UUID" in
    [0-9a-f]*-[0-9a-f]*-[0-9a-f]*-[0-9a-f]*-[0-9a-f]*) ;;
    *) fail uuid random_uuid_unavailable ;;
esac
B_IFACE="hmlos$(printf '%s' "$UUID" | cut -c1-8)"
B_SESSION="/data/vendor/wifi/hostapd/hu-mlo-second-$UUID"
B_CONFIG="$B_SESSION/link-b.conf"
trap cleanup EXIT
trap 'exit 1' TERM INT

mkdir -p "$B_SESSION" || fail storage private_storage
chmod 770 "$B_SESSION" || fail storage private_storage
chown wifi:wifi "$B_SESSION" || fail storage private_storage
timeout 5 /system/bin/iw phy "$A_PHY" interface add "$B_IFACE" type __ap >/dev/null 2>&1 ||
    fail b_create driver_rejected
B_INDEX=$(cat "/sys/class/net/$B_IFACE/ifindex" 2>/dev/null)
case "$B_INDEX" in ''|*[!0-9]*) fail b_identity missing_ifindex ;; esac
B_MAC=$(cat "/sys/class/net/$B_IFACE/address" 2>/dev/null)
[ -n "$B_MAC" ] || fail b_mac mac_missing

if [ "$PRE_ADD" = 1 ]; then
    # ADD_LINK needs B up, but hostapd must start while B is down so it can
    # install the per-link address. Bring it back down before hostapd starts.
    timeout 5 /system/bin/ip link set dev "$B_IFACE" up >/dev/null 2>&1 ||
        fail b_up interface_up_failed
    timeout 10 "$NL" add-link --ifindex "$B_INDEX" --link-id 1 --mld-addr "$MLD" \
        --mac "$B_MAC" --freq 5745 --width 3 --center 5775 > "$B_SESSION/pre-add-link.json" 2>&1
    timeout 5 /system/bin/ip link set dev "$B_IFACE" down >/dev/null 2>&1 || true
fi

cat > "$B_CONFIG" <<EOF
interface=$B_IFACE
driver=nl80211
ctrl_interface=$B_SESSION/ctrl
ssid=$A_SSID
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
mld_addr=$MLD
wpa=2
wpa_key_mgmt=SAE SAE-EXT-KEY
rsn_pairwise=CCMP
ieee80211w=2
sae_pwe=2
wpa_passphrase=$A_PASSWORD
EOF
mkdir "$B_SESSION/ctrl" || fail storage private_storage
chmod 770 "$B_SESSION/ctrl" || fail storage private_storage
chown wifi:wifi "$B_SESSION/ctrl" "$B_CONFIG" || fail storage private_storage
chmod 600 "$B_CONFIG" || fail storage private_storage
if [ "$OMIT_MLD" = 1 ]; then
    sed -i '/^mld_addr=/d' "$B_CONFIG" 2>/dev/null || true
fi
restorecon -R "$B_SESSION" 2>/dev/null || true

# Start an empty daemon, then ADD the B configuration. Starting hostapd with a
# config file makes it set the interface MAC during init, which QCA rejects.
setsid /vendor/bin/hw/hostapd -dd -g "$B_SESSION/global" \
    > "$B_SESSION/daemon.log" 2>&1 < /dev/null &
for _n in 1 2 3 4 5 6 7 8 9 10 11 12 13 14 15; do
    [ -S "$B_SESSION/global" ] && break
    sleep 0.5
done
# Two hostapd processes now exist; A is known, so the other PID is B.
B_PID=''
B_COUNT=0
for _p in $(pidof hostapd 2>/dev/null); do
    [ "$_p" = "$A_PID" ] && continue
    B_PID=$_p
    B_COUNT=$((B_COUNT + 1))
done
[ "$B_COUNT" -eq 1 ] || fail b_hostapd ambiguous_pid
B_START=$(awk '{print $22}' "/proc/$B_PID/stat" 2>/dev/null)
if ! identity "$B_PID" "$B_START"; then
    cp "$B_SESSION/daemon.log" /data/local/tmp/hu-b-debug.log 2>/dev/null || true
    printf '%s\n' "$B_PID" > /data/local/tmp/hu-b-debug.pid 2>/dev/null || true
    printf '%s\n' "$(pidof hostapd 2>/dev/null)" > /data/local/tmp/hu-b-debug.pidof 2>/dev/null || true
    fail b_hostapd identity_mismatch
fi
B_STARTED=1
for _n in 1 2 3 4 5 6 7 8 9 10 11 12 13 14 15; do
    socket_ok "$B_SESSION/global" && break
    sleep 0.5
done
socket_ok "$B_SESSION/global" || fail b_socket socket_unavailable
[ "$(timeout 5 /vendor/bin/hostapd_cli -p "$B_SESSION" -i global ping 2>/dev/null)" = PONG ] ||
    fail b_ping no_pong
ADD_OUT=$(timeout 10 /vendor/bin/hostapd_cli -p "$B_SESSION" -i global raw ADD "$B_IFACE" "config=$B_CONFIG" 2>&1)
if [ "$ADD_OUT" != OK ]; then
    timeout 5 logcat -d --pid="$B_PID" -v brief -t 400 > /data/local/tmp/hu-b-debug.logcat 2>/dev/null || true
    fail b_add configuration_rejected
fi
ENABLE_OUT=$(timeout 5 /vendor/bin/hostapd_cli -p "$B_SESSION/ctrl" -i "$B_IFACE" enable 2>&1)
if [ "$ENABLE_OUT" != OK ]; then
    timeout 5 logcat -d --pid="$B_PID" -v brief -t 400 > /data/local/tmp/hu-b-debug.logcat 2>/dev/null || true
    fail b_enable command_rejected
fi

B_NATIVE=''
for _n in 1 2 3 4 5 6 7 8 9 10 11 12 13 14 15; do
    B_NATIVE=$(timeout 5 /vendor/bin/hostapd_cli -p "$B_SESSION/ctrl" -i "$B_IFACE" status 2>/dev/null |
        awk -F= '$1 == "state" {print $2; exit}')
    [ "$B_NATIVE" = ENABLED ] && break
    sleep 1
done
B_KERNEL=$(timeout 5 "$NL" get "$B_INDEX" "$A_WIPHY" 2>/dev/null)
A_KERNEL=$(timeout 5 "$NL" get "$A_INDEX" "$A_WIPHY" 2>/dev/null)
B_SAFE=$(timeout 5 /vendor/bin/hostapd_cli -p "$B_SESSION/ctrl" -i "$B_IFACE" status 2>/dev/null |
    awk -F= '$1 == "state" || $1 ~ /^(freq|channel|mld_id|mld_link_id|mld_addr)\[[0-9]+\]$/ {print}' |
    tr '\n' ';')
DLOG=$(timeout 5 logcat -d --pid="$B_PID" -v brief -t 300 2>/dev/null |
    awk '/AP-ENABLED|AP-DISABLED|Failed to set beacon|Failed to add link|MLD not supported|invalid argument|Operation not supported|Could not set interface/ {print}' |
    sort -u | tr '\n' ';')

FINISHED=1
trap - EXIT
cleanup_now
BASELINE=false
if [ -z "$(pidof hostapd 2>/dev/null)" ] && [ ! -e "/sys/class/net/$B_IFACE" ] &&
   [ ! -e "/sys/class/net/$A_IFACE" ] &&
   timeout 5 /data/local/tmp/wifi7core links --json 2>/dev/null | grep -qE '"state"[[:space:]]*:[[:space:]]*"no_ap"'; then
    BASELINE=true
fi
emit "{\"schema_version\":1,\"operation\":\"second_hostapd\",\"status\":\"observed\",\"pre_add_link\":$PRE_ADD,\"omit_mld_addr\":$OMIT_MLD,\"b_native\":\"${B_NATIVE:-unknown}\",\"b_kernel\":${B_KERNEL:-null},\"a_kernel\":${A_KERNEL:-null},\"b_log\":\"$DLOG\",\"b_status\":\"$B_SAFE\",\"add_out\":\"$ADD_OUT\",\"enable_out\":\"$ENABLE_OUT\",\"b_pid\":$B_PID,\"baseline_restored\":$BASELINE}"
if [ "$B_NATIVE" = ENABLED ] && [ "$BASELINE" = true ]; then exit 0; fi
exit 1
