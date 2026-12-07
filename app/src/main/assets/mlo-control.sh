#!/system/bin/sh
# Root-only single-link AP MLD control for hotspot unlock.
#
# This is a research-grade control: it starts one AP MLD link on a dedicated
# netdev with the vendor hostapd. It never edits the saved hotspot
# configuration, the vendor policy files, the country code or SELinux state.
# Two-link AP MLD activation is intentionally not attempted here; the QCA
# driver's cfg80211 add_link callback is a stub, so a second link cannot be
# attached by userspace with this build.
set -u
umask 077
BASE=/data/adb/hu-mlo
STATE=$BASE/state
LOG=$BASE/daemon-private.log
HOSTAPD=/vendor/bin/hw/hostapd
HOSTAPD_CLI=/vendor/bin/hostapd_cli
for _hc in /vendor/bin/hostapd_cli /system/bin/hostapd_cli /vendor/bin/hw/hostapd_cli; do
    if [ -x "$_hc" ]; then
        HOSTAPD_CLI="$_hc"
        break
    fi
done
IW=/system/bin/iw
WIFI7CORE=/data/local/tmp/wifi7core
KERNEL_READ=$BASE/hu-mlo-kernel-read
CHANNEL=36
WIDTH=80
CENTER=42
MLD_ID=17
INTERFACE=''
IFINDEX=''
PHYDEV=''
WIPHY_INDEX=''
PID=''
START=''
SOCKET=''
SSID=''
PASSWORD=''
UUID=''

emit() { printf '%s\n' "$1"; }
fail() {
    printf '{"schema_version":1,"operation":"%s","executor_uid":0,"status":"failed","error":"%s","detail":"%s"}\n' "$1" "$2" "$3"
    exit 1
}

no_system_ap() {
    timeout 5 "$WIFI7CORE" status --json 2>/dev/null | grep -qE '"is_running"[[:space:]]*:[[:space:]]*false[[:space:]]*[,}]'
}

no_ap_snapshot() {
    timeout 5 "$WIFI7CORE" links --json 2>/dev/null | grep -qE '"state"[[:space:]]*:[[:space:]]*"no_ap"'
}

daemon_absent() { [ -z "$(pidof hostapd 2>/dev/null)" ]; }

native_fields() {
    timeout 5 "$HOSTAPD_CLI" -p "$SESSION/link-a" -i "$INTERFACE" status 2>/dev/null
}

field() {
    # Extract one fixed key from hostapd status without exposing other lines.
    native_fields | awk -F= -v key="$1" '$1 == key {print $2; exit}'
}

kernel_json() {
    [ -n "$IFINDEX" ] && [ -n "$WIPHY_INDEX" ] || return 1
    timeout 5 "$KERNEL_READ" "$IFINDEX" "$WIPHY_INDEX" 2>/dev/null
}

kernel_link_ok() {
    kernel_json | grep -q '"status":"observed"' &&
    kernel_json | grep -q '"mlo_links_attribute_present":true' &&
    kernel_json | grep -q '"links":\[{'
}

kernel_value() {
    # Fixed numeric field from the kernel reader; empty when absent.
    kernel_json | sed -n "s/.*\"$1\":\([0-9][0-9]*\).*/\1/p" | head -n 1
}

write_state() {
    {
        printf 'UUID=%s\n' "$UUID"
        printf 'INTERFACE=%s\n' "$INTERFACE"
        printf 'IFINDEX=%s\n' "$IFINDEX"
        printf 'PHYDEV=%s\n' "$PHYDEV"
        printf 'WIPHY_INDEX=%s\n' "$WIPHY_INDEX"
        printf 'SESSION=%s\n' "$SESSION"
        printf 'PID=%s\n' "$PID"
        printf 'START=%s\n' "$START"
        printf 'SSID=%s\n' "$SSID"
        printf 'PASSWORD=%s\n' "$PASSWORD"
        printf 'CHANNEL=%s\n' "$CHANNEL"
        printf 'WIDTH=%s\n' "$WIDTH"
    } > "$STATE/state.env.tmp" || return 1
    chmod 600 "$STATE/state.env.tmp" || return 1
    mv "$STATE/state.env.tmp" "$STATE/state.env" || return 1
}

read_state() {
    [ -f "$STATE/state.env" ] || return 1
    # shellcheck disable=SC1091
    . "$STATE/state.env"
    [ -n "$INTERFACE" ] && [ -n "$IFINDEX" ] && [ -n "$PID" ] && [ -n "$START" ] || return 1
    return 0
}

identity_ok() {
    [ -n "$PID" ] && [ -n "$START" ] && [ -r "/proc/$PID/stat" ] &&
    [ "$(pidof hostapd 2>/dev/null)" = "$PID" ] &&
    [ "$(readlink "/proc/$PID/exe" 2>/dev/null)" = "$HOSTAPD" ] &&
    [ "$(awk '{print $22}' "/proc/$PID/stat" 2>/dev/null)" = "$START" ] &&
    [ "$(awk '/^Uid:/ {print $2}' "/proc/$PID/status" 2>/dev/null)" = 1010 ]
}

socket_ok() {
    [ -S "$SESSION/global" ] && [ ! -L "$SESSION/global" ] &&
    [ "$(stat -c '%u' "$SESSION/global")" = 1010 ]
}

netdev_ok() {
    [ "$(cat "/sys/class/net/$INTERFACE/ifindex" 2>/dev/null)" = "$IFINDEX" ] &&
    [ "$(readlink -f "/sys/class/net/$INTERFACE/phy80211")" = "$(readlink -f "/sys/class/ieee80211/$PHYDEV")" ]
}

stop_daemon() {
    if identity_ok; then
        kill -TERM "$PID" 2>/dev/null || return 1
        for _n in 1 2 3 4 5 6 7 8; do identity_ok || break; sleep 0.25; done
        identity_ok && return 1
        return 0
    fi
    return 1
}

remove_netdev() {
    [ -n "$INTERFACE" ] || return 0
    [ -e "/sys/class/net/$INTERFACE" ] || return 0
    daemon_absent && no_system_ap && netdev_ok || return 1
    timeout 5 "$IW" dev "$INTERFACE" del >/dev/null 2>&1 || return 1
    [ ! -e "/sys/class/net/$INTERFACE" ]
}

cleanup_session() {
    rm -f "$SESSION/global" 2>/dev/null
    rm -rf "$SESSION" 2>/dev/null
    rm -f "$STATE/state.env" "$STATE/state.env.tmp" 2>/dev/null
}

cleanup_failed_start() {
    RESULT=$?
    trap - EXIT
    stop_daemon >/dev/null 2>&1 || true
    remove_netdev >/dev/null 2>&1 || true
    cleanup_session
    exit "$RESULT"
}

do_start() {
    [ "$(id -u)" = 0 ] || fail start root_required direct_root_required
    [ -x "$KERNEL_READ" ] || fail start missing_reader reader_asset_missing
    [ -x "$WIFI7CORE" ] || fail start missing_core core_asset_missing
    [ -x "$HOSTAPD_CLI" ] || fail start missing_hostapd_cli hostapd_cli_missing
    read_state && fail start already_running existing_state
    daemon_absent || fail start hostapd_running existing_daemon
    no_system_ap || fail start system_hotspot_active disable_system_hotspot
    no_ap_snapshot || fail start ap_interface_active disable_system_hotspot

    PHYDEV=$(basename "$(readlink -f /sys/class/net/wlan0/phy80211)")
    WIPHY_INDEX=$(cat "/sys/class/ieee80211/$PHYDEV/index" 2>/dev/null)
    case "$WIPHY_INDEX" in ''|*[!0-9]*) fail start wiphy_missing wiphy_identity_missing ;; esac
    UUID=$(cat /proc/sys/kernel/random/uuid 2>/dev/null)
    case "$UUID" in
        [0-9a-f]*-[0-9a-f]*-[0-9a-f]*-[0-9a-f]*-[0-9a-f]*) ;;
        *) fail start uuid_failed random_uuid_unavailable ;;
    esac
    INTERFACE="hmlo$(printf '%s' "$UUID" | cut -c1-8)"
    case "$INTERFACE" in hmlo[0-9a-f][0-9a-f]*) ;; *) fail start name_failed random_name_unavailable ;; esac
    [ ! -e "/sys/class/net/$INTERFACE" ] || fail start name_collision interface_exists
    SESSION="/data/vendor/wifi/hostapd/hu-mlo-$UUID"

    mkdir -p "$STATE" || fail start storage_failed private_storage
    chmod 700 "$BASE" "$STATE" || fail start storage_failed private_storage
    chown root:root "$BASE" "$STATE" 2>/dev/null || true
    [ ! -e "$SESSION" ] || fail start session_collision session_exists
    mkdir "$SESSION" || fail start storage_failed private_storage
    mkdir "$SESSION/link-a" || fail start storage_failed private_storage
    chmod 770 "$SESSION" "$SESSION/link-a" || fail start storage_failed private_storage
    chown wifi:wifi "$SESSION" "$SESSION/link-a" || fail start storage_failed private_storage
    restorecon -R "$SESSION" 2>/dev/null || true
    trap cleanup_failed_start EXIT

    SSID="hotspot-unlock-mlo-$(od -An -N3 -tx1 /dev/urandom 2>/dev/null | tr -d ' \n')"
    PASSWORD=$(od -An -N16 -tx1 /dev/urandom 2>/dev/null | tr -d ' \n')
    [ ${#PASSWORD} -eq 32 ] || fail start credential_failed random_credential_unavailable
    cat > "$SESSION/link-a.conf" <<EOF
interface=$INTERFACE
driver=nl80211
ctrl_interface=$SESSION/link-a
ssid=$SSID
hw_mode=a
channel=$CHANNEL
ieee80211n=1
ht_capab=[HT40+]
ieee80211ac=1
vht_oper_chwidth=1
vht_oper_centr_freq_seg0_idx=$CENTER
ieee80211ax=1
he_oper_chwidth=1
he_oper_centr_freq_seg0_idx=$CENTER
ieee80211be=1
eht_oper_chwidth=1
eht_oper_centr_freq_seg0_idx=$CENTER
mld_ap=1
mld_id=$MLD_ID
wpa=2
wpa_key_mgmt=SAE SAE-EXT-KEY
rsn_pairwise=CCMP
ieee80211w=2
sae_pwe=2
wpa_passphrase=$PASSWORD
EOF
    chmod 600 "$SESSION/link-a.conf" || fail start storage_failed private_storage
    chown wifi:wifi "$SESSION/link-a.conf" || fail start storage_failed private_storage
    restorecon -R "$SESSION" 2>/dev/null || true

    timeout 5 "$IW" phy "$PHYDEV" interface add "$INTERFACE" type __ap >/dev/null 2>&1 ||
        fail start interface_create_failed driver_rejected
    IFINDEX=$(cat "/sys/class/net/$INTERFACE/ifindex" 2>/dev/null)
    case "$IFINDEX" in ''|*[!0-9]*) fail start interface_identity_missing missing_ifindex ;; esac
    netdev_ok || fail start interface_identity_missing wrong_phy

    setsid "$HOSTAPD" -dd -g "$SESSION/global" > "$LOG" 2>&1 < /dev/null &
    for _n in 1 2 3 4 5 6 7 8 9 10; do
        PID=$(pidof hostapd 2>/dev/null)
        [ -n "$PID" ] && break
        sleep 0.2
    done
    case "$PID" in ''|*' '*) fail start daemon_start_failed no_unique_pid ;; esac
    START=$(awk '{print $22}' "/proc/$PID/stat" 2>/dev/null)
    [ -n "$START" ] || fail start daemon_start_failed no_start_time
    for _n in 1 2 3 4 5 6 7 8 9 10; do
        identity_ok && socket_ok && break
        sleep 0.2
    done
    identity_ok && socket_ok || fail start daemon_start_failed identity_or_socket
    SOCKET=$(stat -c '%u:%d:%i' "$SESSION/global")
    case "$SOCKET" in 1010:*) ;; *) fail start daemon_start_failed socket_owner ;; esac
    [ "$(timeout 5 "$HOSTAPD_CLI" -p "$SESSION" -i global ping 2>/dev/null)" = PONG ] ||
        fail start daemon_start_failed no_pong

    ADD_OUT=$(timeout 5 "$HOSTAPD_CLI" -p "$SESSION" -i global raw ADD "$INTERFACE" "config=$SESSION/link-a.conf" 2>&1)
    [ "$ADD_OUT" = OK ] || fail start add_failed configuration_rejected

    timeout 5 "$HOSTAPD_CLI" -p "$SESSION/link-a" -i "$INTERFACE" enable >/dev/null 2>&1
    for _n in 1 2 3 4 5 6 7 8 9 10 11 12 13 14 15 16; do
        [ "$(field state)" = ENABLED ] && break
        sleep 1
    done

    if [ "$(field state)" != ENABLED ]; then
        stop_daemon >/dev/null 2>&1 || true
        remove_netdev >/dev/null 2>&1 || true
        cleanup_session
        fail start native_not_enabled link_not_enabled
    fi
    if ! kernel_link_ok; then
        stop_daemon >/dev/null 2>&1 || true
        remove_netdev >/dev/null 2>&1 || true
        cleanup_session
        fail start kernel_link_missing mlo_link_not_observed
    fi
    write_state || fail start state_write_failed private_storage
    trap - EXIT

    K_FREQ=$(kernel_value frequency_mhz)
    K_WIDTH=$(kernel_value channel_width_enum)
    K_CENTER=$(kernel_value center_frequency1_mhz)
    emit "{\"schema_version\":1,\"operation\":\"start\",\"executor_uid\":0,\"status\":\"started\",\"iface\":\"$INTERFACE\",\"ifindex\":$IFINDEX,\"wiphy\":$WIPHY_INDEX,\"ssid\":\"$SSID\",\"password\":\"$PASSWORD\",\"channel\":$CHANNEL,\"width_mhz\":$WIDTH,\"mld_id\":$MLD_ID,\"mld_link_id\":0,\"native_state\":\"enabled\",\"kernel_link_present\":true,\"kernel_frequency_mhz\":${K_FREQ:-null},\"kernel_width_enum\":${K_WIDTH:-null},\"kernel_center1_mhz\":${K_CENTER:-null}}"
}

do_status() {
    [ "$(id -u)" = 0 ] || fail status root_required direct_root_required
    if ! read_state; then
        emit '{"schema_version":1,"operation":"status","executor_uid":0,"status":"no_ap","kernel_link_present":false}'
        return 0
    fi
    if ! identity_ok || ! socket_ok || ! netdev_ok; then
        emit '{"schema_version":1,"operation":"status","executor_uid":0,"status":"ownership_unknown","error":"ownership_unknown","detail":"pid_socket_or_ifindex_changed","kernel_link_present":false}'
        return 1
    fi
    NATIVE=$(field state | tr 'A-Z' 'a-z')
    if kernel_link_ok; then K_PRESENT=true; else K_PRESENT=false; fi
    K_FREQ=$(kernel_value frequency_mhz)
    K_WIDTH=$(kernel_value channel_width_enum)
    K_CENTER=$(kernel_value center_frequency1_mhz)
    emit "{\"schema_version\":1,\"operation\":\"status\",\"executor_uid\":0,\"status\":\"running\",\"iface\":\"$INTERFACE\",\"ifindex\":$IFINDEX,\"wiphy\":$WIPHY_INDEX,\"ssid\":\"$SSID\",\"password\":\"$PASSWORD\",\"channel\":$CHANNEL,\"width_mhz\":$WIDTH,\"mld_id\":$MLD_ID,\"mld_link_id\":0,\"native_state\":\"${NATIVE:-unknown}\",\"kernel_link_present\":$K_PRESENT,\"kernel_frequency_mhz\":${K_FREQ:-null},\"kernel_width_enum\":${K_WIDTH:-null},\"kernel_center1_mhz\":${K_CENTER:-null}}"
}

do_stop() {
    [ "$(id -u)" = 0 ] || fail stop root_required direct_root_required
    if ! read_state; then
        emit '{"schema_version":1,"operation":"stop","executor_uid":0,"status":"no_ap","baseline_restored":true}'
        return 0
    fi
    if ! identity_ok; then
        if daemon_absent; then
            remove_netdev >/dev/null 2>&1 || true
            if [ ! -e "/sys/class/net/$INTERFACE" ]; then
                cleanup_session
                emit '{"schema_version":1,"operation":"stop","executor_uid":0,"status":"stopped","baseline_restored":true}'
                return 0
            fi
        fi
        emit '{"schema_version":1,"operation":"stop","executor_uid":0,"status":"failed","error":"ownership_unknown","detail":"pid_socket_or_ifindex_changed"}'
        return 1
    fi
    stop_daemon || {
        emit '{"schema_version":1,"operation":"stop","executor_uid":0,"status":"failed","error":"daemon_stop_failed","detail":"process_still_running"}'
        return 1
    }
    remove_netdev || {
        emit '{"schema_version":1,"operation":"stop","executor_uid":0,"status":"failed","error":"interface_delete_failed","detail":"ownership_changed"}'
        return 1
    }
    cleanup_session
    if daemon_absent && no_system_ap && no_ap_snapshot; then
        emit '{"schema_version":1,"operation":"stop","executor_uid":0,"status":"stopped","baseline_restored":true}'
    else
        emit '{"schema_version":1,"operation":"stop","executor_uid":0,"status":"failed","error":"baseline_not_restored","detail":"inspect_required"}'
        return 1
    fi
}

case "${1:-}" in
    start) do_start ;;
    status) do_status ;;
    stop) do_stop ;;
    *) fail unknown unsupported_operation expected_start_status_stop ;;
esac
