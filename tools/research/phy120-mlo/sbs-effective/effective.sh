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
GROUP='@GROUP@'
TRACE=/sys/kernel/tracing
INSTANCE="$TRACE/instances/$GROUP"
INSTANCE_OWNED=0
RADIO_TOUCHED=0
PHASE_ACTIVE=0
TRACE_PHASE=none
TRACE_SETUP_OK=1
EVENTS='init_before init_after capable_snapshot capable_ret'
PARAMS="con_mode=0 con_mode_epping=0 con_mode_ftm=0 enable_11d=-1 enable_dfs_chan_scan=-1 pcie_gen_speed=0 prealloc_disabled=1 qdf_log_dump_at_kernel_enable=1 qdf_log_flush_timer_period=0 timer_multiplier=1"

hash_is() {
    line=$(sha256sum "$1") || return 1
    [ "${line%% *}" = "$2" ]
}
policy_is_zero() {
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
    : > "$STAGE/wifi-status.txt" || return 2
    deadline=$(( $(date +%s) + 20 ))
    while [ "$(date +%s)" -lt "$deadline" ]; do
        # Distinguish an unsuccessful transaction from a completed poll timeout.
        wifi_command 2 wifi-status.txt status || return 2
        if grep -q "^Wifi is $expected$" "$STAGE/wifi-status.txt"; then return 0; fi
        sleep 1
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
remove_probes() {
    [ "$INSTANCE_OWNED" = 1 ] || return 0
    if [ -d "$INSTANCE" ]; then
        echo 0 > "$INSTANCE/tracing_on" || return 1
        if [ -d "$INSTANCE/events/$GROUP" ]; then
            echo 0 > "$INSTANCE/events/$GROUP/enable" || return 1
        fi
    fi
    for event in $EVENTS; do
        if [ -d "$TRACE/events/$GROUP/$event" ]; then
            printf '%s\n' "-:$GROUP/$event" >> "$TRACE/kprobe_events" || return 1
        fi
    done
}
arm_probes() {
    [ ! -d "$MODSYS" ] || return 1
    TRACE_PHASE="$1"
    PHASE_ACTIVE=1
    echo 0 > "$INSTANCE/tracing_on" || return 1
    : > "$INSTANCE/trace" || return 1
    printf '%s\n' 'p:@GROUP@/init_before qca_cld3_kiwi_v2:policy_mgr_init_sbs_fw_config+0x20 policy_sbs=+2288(%x0):u8 initial_fw=%x20:u32 current_fw=+1580(%x0):u32' >> "$TRACE/kprobe_events" || return 1
    printf '%s\n' 'p:@GROUP@/init_after qca_cld3_kiwi_v2:policy_mgr_init_sbs_fw_config+0x58 policy_sbs=+2288(%x19):u8 initial_fw=%x20:u32 current_fw=+1580(%x19):u32' >> "$TRACE/kprobe_events" || return 1
    printf '%s\n' 'p:@GROUP@/capable_snapshot qca_cld3_kiwi_v2:policy_mgr_is_hw_sbs_capable+0x1c policy_sbs=+2288(%x0):u8 current_fw=+1580(%x0):u32' >> "$TRACE/kprobe_events" || return 1
    printf '%s\n' 'r:@GROUP@/capable_ret qca_cld3_kiwi_v2:policy_mgr_is_hw_sbs_capable supported=$retval:u8' >> "$TRACE/kprobe_events" || return 1
    echo 1 > "$INSTANCE/events/$GROUP/enable" || return 1
    echo 1 > "$INSTANCE/tracing_on" || return 1
    echo "$TRACE_PHASE probes_armed" >> "$STAGE/reload-journal"
}
capture_trace() {
    [ "$INSTANCE_OWNED" = 1 ] || return 0
    [ "$PHASE_ACTIVE" = 1 ] || return 0
    echo 0 > "$INSTANCE/tracing_on" || return 1
    capture_ok=1
    cat "$INSTANCE/trace" > "$STAGE/$TRACE_PHASE.trace.txt" || capture_ok=0
    cat "$TRACE/kprobe_profile" > "$STAGE/$TRACE_PHASE.profile.txt" || capture_ok=0
    : > "$STAGE/$TRACE_PHASE.stats.txt" || capture_ok=0
    for stats_file in "$INSTANCE"/per_cpu/cpu*/stats; do
        cpu_dir=${stats_file%/stats}
        cpu_name=${cpu_dir##*/}
        printf '# cpu=%s\n' "$cpu_name" >> "$STAGE/$TRACE_PHASE.stats.txt" || capture_ok=0
        cat "$stats_file" >> "$STAGE/$TRACE_PHASE.stats.txt" || capture_ok=0
    done
    if [ "$capture_ok" = 1 ]; then
        echo captured > "$STAGE/$TRACE_PHASE.capture-state"
    else
        echo failed > "$STAGE/$TRACE_PHASE.capture-state"
    fi
    PHASE_ACTIVE=0
    [ "$capture_ok" = 1 ]
}
load_original_module() {
    hash_is "$MODULE" "$MODULE_HASH" || return 1
    /system/bin/toybox timeout -s KILL 15 insmod "$MODULE" > "$STAGE/insmod.txt" 2>&1 || return 1
    module_live && parameters_match
}
ensure_wifi_enabled() {
    enable_attempt=0
    while [ "$enable_attempt" -lt 2 ]; do
        wifi_command 5 enable.stdout set-wifi-enabled enabled || return 1
        if wait_wifi enabled; then
            # A second sample avoids accepting a transient framework state.
            sleep 1
            wifi_command 2 wifi-status.txt status || return 1
            if grep -q '^Wifi is enabled$' "$STAGE/wifi-status.txt"; then return 0; fi
        else
            wait_rc=$?
            [ "$wait_rc" = 1 ] || return 1
        fi
        cp "$STAGE/wifi-status.txt" "$STAGE/$reload_label.failed-wifi-status.txt"
        # Only retry a known disabled state after a verified live module load.
        grep -q '^Wifi is disabled$' "$STAGE/wifi-status.txt" || return 1
        module_live || return 1
        enable_attempt=$((enable_attempt + 1))
        if [ "$enable_attempt" -lt 2 ]; then
            echo "$reload_label enable_retry" >> "$STAGE/reload-journal"
        fi
    done
    return 1
}
reload_policy() {
    reload_label="$1"
    observe_reload=${2:-1}
    TRACE_SETUP_OK=1
    capture_trace || TRACE_SETUP_OK=0
    if ! remove_probes; then
        TRACE_SETUP_OK=0
        # Existing live module must not be unloaded with attached probes.
        [ ! -d "$MODSYS" ] || return 1
    fi
    RADIO_TOUCHED=1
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
        echo "$reload_label unload_intent" >> "$STAGE/reload-journal"
        # No force option. Failed unload stops this cycle before insmod.
        /system/bin/toybox timeout -s KILL 12 rmmod qca_cld3_kiwi_v2 > "$STAGE/rmmod.txt" 2>&1 || return 1
        [ ! -d "$MODSYS" ] || return 1
        echo "$reload_label unloaded" >> "$STAGE/reload-journal"
    fi
    if [ "$observe_reload" = 1 ] && ! arm_probes "$reload_label"; then
        TRACE_SETUP_OK=0
        echo "$reload_label probe_setup_failed" >> "$STAGE/reload-journal"
        # Observation failure must never leave the original module unloaded.
        remove_probes || TRACE_SETUP_OK=0
    fi
    load_original_module || return 1
    echo "$reload_label loaded" >> "$STAGE/reload-journal"
    if ! ensure_wifi_enabled; then
        echo "$reload_label wait_enabled_failed" >> "$STAGE/reload-journal"
        return 1
    fi
    read_attempt=0
    while [ "$read_attempt" -lt 5 ]; do
        if read_policy "$reload_label"; then
            iw dev > "$STAGE/after-reload-iw.txt" || return 1
            grep -q 'type managed' "$STAGE/after-reload-iw.txt" || return 1
            parameters_match || return 1
            echo "$reload_label readback" >> "$STAGE/reload-journal"
            sleep 1
            capture_trace || TRACE_SETUP_OK=0
            remove_probes || TRACE_SETUP_OK=0
            [ "$TRACE_SETUP_OK" = 1 ] || return 1
            return 0
        fi
        read_attempt=$((read_attempt + 1)); sleep 1
    done
    return 1
}
restore_original_view() {
    # Identify only our candidate inode and the exact mount ID before unmounting.
    if [ "$MOUNTED" = 1 ]; then
        current_mount=$(awk -v target="$TARGET" '$5==target {print $1}' /proc/self/mountinfo)
        candidate_inode=$(stat -c '%d:%i' "$STAGE/candidate.ini")
        target_inode=$(stat -c '%d:%i' "$TARGET")
        if [ -z "$current_mount" ] && hash_is "$TARGET" "$ORIGINAL"; then
            : # The bind operation never completed.
        elif [ "$target_inode" = "$candidate_inode" ] && [ "$(printf '%s\n' "$current_mount" | wc -l)" -eq 1 ]; then
            if [ ! -s "$STAGE/mount-id" ] || [ "$current_mount" = "$(cat "$STAGE/mount-id")" ]; then
                umount "$TARGET" || return 1
            else
                return 1
            fi
        else
            return 1
        fi
    fi
    hash_is "$TARGET" "$ORIGINAL" || return 1
    MOUNTED=0
}
cleanup() {
    result=$?
    [ "$CLEANING" = 0 ] || return
    CLEANING=1
    trap - EXIT HUP INT TERM
    set +e
    ok=1
    # Stop observation first; no module is unloaded with our probes attached.
    capture_trace || :
    remove_probes || :
    restore_original_view || ok=0
    # A file rollback alone cannot undo a reloaded cfg store.
    if [ "$ok" = 1 ] && [ "$RADIO_TOUCHED" = 1 ]; then
        if ! module_live || ! read_policy restored || ! policy_is_zero "$STAGE/restored.json"; then
            if ! reload_policy restored 0; then
                # A failed trace alone is not a failed radio restoration.
                module_live && read_policy restored && policy_is_zero "$STAGE/restored.json" || ok=0
            fi
        fi
        wifi_command 5 enable.stdout set-wifi-enabled enabled || ok=0
        wait_wifi enabled || ok=0
        read_policy restored || ok=0
        policy_is_zero "$STAGE/restored.json" || ok=0
        module_live && parameters_match || ok=0
        iw dev > "$STAGE/final-iw.txt" || ok=0
        grep -q 'type managed' "$STAGE/final-iw.txt" || ok=0
        ! grep -q 'type AP' "$STAGE/final-iw.txt" || ok=0
    fi
    if [ "$RADIO_TOUCHED" = 0 ]; then
        read_policy restored || ok=0
        policy_is_zero "$STAGE/restored.json" || ok=0
    fi
    capture_trace || :
    remove_probes || ok=0
    if [ "$INSTANCE_OWNED" = 1 ] && [ -d "$INSTANCE" ]; then
        rmdir "$INSTANCE" || ok=0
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
policy_is_zero "$STAGE/baseline.json"
hash_is "$MODULE" "$MODULE_HASH"
module_live && parameters_match || exit 1
init_namespace=$(readlink /proc/1/ns/mnt)
self_namespace=$(readlink /proc/self/ns/mnt)
[ -n "$init_namespace" ] && [ "$init_namespace" = "$self_namespace" ] || exit 1
initial_probes=$(cat /sys/kernel/tracing/kprobe_events)
[ -z "$initial_probes" ]
[ ! -e "$INSTANCE" ] && [ ! -e "$TRACE/events/$GROUP" ] || exit 1
trap cleanup EXIT
trap 'exit 91' HUP INT TERM
INSTANCE_OWNED=1
mkdir "$INSTANCE"
echo 0 > "$INSTANCE/tracing_on"
echo 128 > "$INSTANCE/buffer_size_kb"
# Prove observation and same-module recovery on the original configuration first.
reload_policy baseline-reload
policy_is_zero "$STAGE/baseline-reload.json"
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
printf 'candidate_readback_complete\n'
restore_original_view
reload_policy restored
policy_is_zero "$STAGE/restored.json"
# EXIT restores the original view, reloads if needed, and verifies SBS=0.
