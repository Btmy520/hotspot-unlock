#!/system/bin/sh
# Fixed one-key trial. The host substitutes only validated paths and hashes.
set -eu
PATH=/system/bin:/system/xbin:/vendor/bin:/odm/bin
export PATH
STAGE='@STAGE@'
TARGET=/mnt/vendor/persist/wlan/WCNSS_qcom_cfg.ini
ORIGINAL='@ORIGINAL@'
CANDIDATE='@CANDIDATE@'
MODULE=/vendor/lib/modules/qca_cld3_kiwi_v2.ko
MODULE_HASH=e600a28ee8c4f5e3dd50b33237c278f776cce3d7d2cb4a58dde0e570f8825185
MODSYS=/sys/module/qca_cld3_kiwi_v2
MOUNTED=0
CLEANING=0
RELOAD_TOUCHED=0
PARAMS="con_mode=0 con_mode_epping=0 con_mode_ftm=0 enable_11d=-1 enable_dfs_chan_scan=-1 pcie_gen_speed=0 prealloc_disabled=1 qdf_log_dump_at_kernel_enable=1 qdf_log_flush_timer_period=0 timer_multiplier=1"

hash_is() {
    line=$(sha256sum "$1") || return 1
    [ "${line%% *}" = "$2" ]
}
policy_is_baseline() {
    grep -q '"gWlanMccToSccSwitchMode":{"state":"observed","value":3}' "$1" &&
    grep -q '"enable_sbs":{"state":"observed","value":0}' "$1"
}
policy_is_candidate() {
    grep -q '"gWlanMccToSccSwitchMode":{"state":"observed","value":0}' "$1" &&
    grep -q '"enable_sbs":{"state":"observed","value":0}' "$1"
}
read_policy() {
    /system/bin/toybox timeout -s KILL 3 "$STAGE/reader" > "$STAGE/$1.json"
}
# Binder receives pipe descriptors, not files inside the Root-only stage.
# Preserve the exact command exit status; a failed transaction is never a state.
wifi_command() {
    wifi_timeout="$1"
    wifi_output="$2"
    shift 2
    if wifi_text=$(/system/bin/toybox timeout -s KILL "$wifi_timeout" cmd wifi "$@" 2>&1); then
        wifi_rc=0
    else
        wifi_rc=$?
    fi
    printf '%s\n' "$wifi_text" > "$STAGE/$wifi_output"
    return "$wifi_rc"
}
wait_wifi() {
    expected="$1"
    deadline=$(( $(date +%s) + 20 ))
    while [ "$(date +%s)" -lt "$deadline" ]; do
        wifi_command 2 wifi-status.txt status || return 1
        if grep -q "^Wifi is $expected$" "$STAGE/wifi-status.txt"; then return 0; fi
        sleep 1
    done
    return 1
}
ensure_wifi_enabled() {
    _label=${reload_label:-recovery}
    enable_attempt=0
    while [ "$enable_attempt" -lt 2 ]; do
        wifi_command 5 enable.stdout set-wifi-enabled enabled || return 1
        if wait_wifi enabled; then
            sleep 1
            wifi_command 2 wifi-status.txt status || return 1
            if grep -q '^Wifi is enabled$' "$STAGE/wifi-status.txt"; then return 0; fi
        else
            wait_rc=$?
            [ "$wait_rc" = 1 ] || return 1
        fi
        cp "$STAGE/wifi-status.txt" "$STAGE/$_label.failed-wifi-status.txt"
        grep -q '^Wifi is disabled$' "$STAGE/wifi-status.txt" || return 1
        module_live || return 1
        enable_attempt=$((enable_attempt + 1))
        if [ "$enable_attempt" -lt 2 ]; then
            echo "$_label enable_retry" >> "$STAGE/reload-journal"
        fi
    done
    return 1
}
parameters_match() {
    for pair in $PARAMS; do
        key=${pair%%=*}; expected_value=${pair#*=}
        actual_value=$(cat "$MODSYS/parameters/$key") || return 1
        case "$actual_value" in Y) actual_value=1 ;; N) actual_value=0 ;; esac
        [ "$actual_value" = "$expected_value" ] || return 1
    done
    [ "$(cat "$MODSYS/parameters/country_code")" = '(null)' ] || return 1
    current_fwpath=$(cat "$MODSYS/parameters/fwpath") || return 1
    [ -z "$current_fwpath" ]
}
module_live() {
    [ -d "$MODSYS" ] && [ "$(cat "$MODSYS/initstate")" = live ]
}
load_original_module() {
    hash_is "$MODULE" "$MODULE_HASH" || return 1
    /system/bin/toybox timeout -s KILL 15 insmod "$MODULE" > "$STAGE/insmod.txt" 2>&1 || return 1
    module_live && parameters_match
}
reload_policy() {
    reload_label="$1"
    wifi_command 5 disable.stdout set-wifi-enabled disabled || return 1
    wait_wifi disabled || return 1
    iw dev > "$STAGE/before-reload-iw.txt" || return 1
    ! grep -q 'type AP' "$STAGE/before-reload-iw.txt" || return 1
    ! pidof hostapd >/dev/null || return 1
    if [ -d "$MODSYS" ]; then
        [ "$(cat "$MODSYS/refcnt")" = 0 ] || return 1
        module_holders=$(ls -A "$MODSYS/holders") || return 1
        [ -z "$module_holders" ] || return 1
        probe_events=$(cat /sys/kernel/tracing/kprobe_events) || return 1
        case "$probe_events" in *qca_cld3_kiwi_v2*) return 1 ;; esac
        RELOAD_TOUCHED=1
        echo "$reload_label unload_intent" >> "$STAGE/reload-journal"
        # No force option. Failed unload stops this cycle before insmod.
        /system/bin/toybox timeout -s KILL 12 rmmod qca_cld3_kiwi_v2 > "$STAGE/rmmod.txt" 2>&1 || return 1
        [ ! -d "$MODSYS" ] || return 1
        echo "$reload_label unloaded" >> "$STAGE/reload-journal"
    fi
    RELOAD_TOUCHED=1
    load_original_module || return 1
    echo "$reload_label loaded" >> "$STAGE/reload-journal"
    if ! ensure_wifi_enabled; then
        echo "$reload_label wait_enabled_failed" >> "$STAGE/reload-journal"
        cp "$STAGE/wifi-status.txt" "$STAGE/failed-wifi-status.txt"
        return 1
    fi
    read_attempt=0
    while [ "$read_attempt" -lt 5 ]; do
        if read_policy "$reload_label"; then
            iw dev > "$STAGE/after-reload-iw.txt" || return 1
            grep -q 'type managed' "$STAGE/after-reload-iw.txt" || return 1
            parameters_match || return 1
            echo "$reload_label readback" >> "$STAGE/reload-journal"
            return 0
        fi
        read_attempt=$((read_attempt + 1)); sleep 1
    done
    return 1
}
cleanup() {
    result=$?
    [ "$CLEANING" = 0 ] || return
    CLEANING=1
    trap - EXIT HUP INT TERM
    set +e
    ok=1
    # Identify only our candidate inode and the exact mount ID before unmounting.
    if [ "$MOUNTED" = 1 ]; then
        current_mount=$(awk -v target="$TARGET" '$5==target {print $1}' /proc/self/mountinfo)
        candidate_inode=$(stat -c '%d:%i' "$STAGE/candidate.ini")
        target_inode=$(stat -c '%d:%i' "$TARGET")
        if [ -z "$current_mount" ] && hash_is "$TARGET" "$ORIGINAL"; then
            : # The bind operation never completed.
        elif [ "$target_inode" = "$candidate_inode" ] && [ "$(printf '%s\n' "$current_mount" | wc -l)" -eq 1 ]; then
            if [ ! -s "$STAGE/mount-id" ] || [ "$current_mount" = "$(cat "$STAGE/mount-id")" ]; then
                umount "$TARGET" || ok=0
            else
                ok=0
            fi
        else
            ok=0
        fi
    fi
    hash_is "$TARGET" "$ORIGINAL" || ok=0
    # A file rollback alone cannot undo a reloaded cfg store.
    if [ "$ok" = 1 ]; then
        if ! module_live || ! read_policy restored || ! policy_is_baseline "$STAGE/restored.json"; then
            reload_policy restored || ok=0
        fi
        ensure_wifi_enabled || ok=0
        read_policy restored || ok=0
        policy_is_baseline "$STAGE/restored.json" || ok=0
        module_live && parameters_match || ok=0
        iw dev > "$STAGE/final-iw.txt" || ok=0
        grep -q 'type managed' "$STAGE/final-iw.txt" || ok=0
        ! grep -q 'type AP' "$STAGE/final-iw.txt" || ok=0
    fi
    if [ "$ok" = 1 ]; then echo restored > "$STAGE/cleanup-state";
    else echo incomplete > "$STAGE/cleanup-state"; result=90; fi
    echo "trial_exit=$result cleanup_ok=$ok"
    exit "$result"
}
[ "$(id -u)" = 0 ]
[ "$(stat -c '%u:%g:%a' "$STAGE")" = '0:0:700' ]
[ ! -L "$TARGET" ] && [ -f "$TARGET" ] || exit 1
hash_is "$TARGET" "$ORIGINAL"
hash_is "$STAGE/candidate.ini" "$CANDIDATE"
[ -z "$(awk -v target="$TARGET" '$5==target {print $1}' /proc/self/mountinfo)" ]
wifi_command 5 baseline-wifi.txt status
grep -q '^Wifi is enabled$' "$STAGE/baseline-wifi.txt"
grep -q '^Wifi is not connected$' "$STAGE/baseline-wifi.txt"
iw dev > "$STAGE/baseline-iw.txt"
! grep -q 'type AP' "$STAGE/baseline-iw.txt" || exit 1
! pidof hostapd >/dev/null || exit 1
read_policy baseline
policy_is_baseline "$STAGE/baseline.json"
hash_is "$MODULE" "$MODULE_HASH"
module_live && parameters_match || exit 1
init_namespace=$(readlink /proc/1/ns/mnt)
self_namespace=$(readlink /proc/self/ns/mnt)
[ -n "$init_namespace" ] && [ "$init_namespace" = "$self_namespace" ] || exit 1
initial_probes=$(cat /sys/kernel/tracing/kprobe_events)
[ -z "$initial_probes" ]
trap cleanup EXIT
trap 'exit 91' HUP INT TERM
# Prove a same-module reload and readback on the original configuration first.
reload_policy baseline-reload
policy_is_baseline "$STAGE/baseline-reload.json"
printf 'original_reload_verified\n'
# Preserve the expected SELinux label on the replacement inode, not the original.
chcon u:object_r:mnt_vendor_file:s0 "$STAGE/candidate.ini"
chmod 444 "$STAGE/candidate.ini"
MOUNTED=1
mount -o bind "$STAGE/candidate.ini" "$TARGET"
awk -v target="$TARGET" '$5==target {print $1}' /proc/self/mountinfo > "$STAGE/mount-id"
[ "$(wc -l < "$STAGE/mount-id")" -eq 1 ]
[ "$(stat -c '%d:%i' "$TARGET")" = "$(stat -c '%d:%i' "$STAGE/candidate.ini")" ]
hash_is "$TARGET" "$CANDIDATE"
read_policy mounted
printf 'candidate_bound\n'
reload_policy candidate-runtime
policy_is_candidate "$STAGE/candidate-runtime.json" || exit 1
printf 'candidate_readback_complete\n'
# Hold SCC=0 and try dual 36/80 + 149/80 independent APs before restore.
/system/bin/sh "$STAGE/dual_ap_5g.sh" "$STAGE" > "$STAGE/ap-result.json" 2>&1 || exit 1
printf 'scc0_dual_80_ap_enabled\n'
# EXIT restores the original view, reloads if needed, and verifies SCC=3/SBS=0.
