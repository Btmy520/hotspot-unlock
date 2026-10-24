#!/system/bin/sh
# Fixed one-key trial. The host substitutes only validated paths and hashes.
set -eu
PATH=/system/bin:/system/xbin:/vendor/bin:/odm/bin
export PATH
STAGE='@STAGE@'
TARGET=/mnt/vendor/persist/wlan/WCNSS_qcom_cfg.ini
ORIGINAL='@ORIGINAL@'
CANDIDATE='@CANDIDATE@'
GROUP='@GROUP@'
TRACE=/sys/kernel/tracing
INSTANCE="$TRACE/instances/$GROUP"
MOUNTED=0
CLEANING=0
INSTANCE_OWNED=0
EVENTS='context_create:hdd_context_create cfg_parse:cfg_parse psoc_open:ucfg_policy_mgr_psoc_open'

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
    deadline=$(( $(date +%s) + 8 ))
    while [ "$(date +%s)" -lt "$deadline" ]; do
        wifi_command 2 wifi-status.txt status || return 1
        if grep -q "^Wifi is $expected$" "$STAGE/wifi-status.txt"; then return 0; fi
        sleep 1
    done
    return 1
}
toggle_wifi() {
    wifi_command 5 disable.stdout set-wifi-enabled disabled || return 1
    wait_wifi disabled || return 1
    wifi_command 5 enable.stdout set-wifi-enabled enabled || return 1
    wait_wifi enabled || return 1
    count=0
    while [ "$count" -lt 3 ]; do
        if read_policy post-toggle; then return 0; fi
        count=$((count + 1)); sleep 1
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
    # A file rollback alone cannot undo a cfg store that was reloaded as 1.
    if [ "$ok" = 1 ]; then
        wifi_command 5 enable.stdout set-wifi-enabled enabled
        wait_wifi enabled || ok=0
        if ! read_policy restored || ! policy_is_zero "$STAGE/restored.json"; then
            toggle_wifi || ok=0
            read_policy restored || ok=0
            policy_is_zero "$STAGE/restored.json" || ok=0
        fi
        # A failed restorative cycle must still attempt the original enabled state.
        if [ "$ok" != 1 ]; then
            wifi_command 5 enable.stdout set-wifi-enabled enabled
            wait_wifi enabled
        fi
    fi
    if [ "$INSTANCE_OWNED" = 1 ] && [ -d "$INSTANCE" ]; then
        echo 0 > "$INSTANCE/tracing_on"
        if cat "$INSTANCE/trace" > "$STAGE/trace.txt" && cat "$INSTANCE"/per_cpu/cpu*/stats > "$STAGE/trace-stats.txt"; then
            echo captured > "$STAGE/trace-capture-status"
        else
            echo failed > "$STAGE/trace-capture-status"
        fi
        if [ -d "$INSTANCE/events/$GROUP" ]; then echo 0 > "$INSTANCE/events/$GROUP/enable"; fi
        rmdir "$INSTANCE" || ok=0
    fi
    # Fixed event identities cover an interrupt between registration and journaling.
    for entry in $EVENTS; do
        event=${entry%%:*}
        if [ -d "$TRACE/events/$GROUP/$event" ]; then
            echo "-:$GROUP/$event" >> "$TRACE/kprobe_events" || ok=0
        fi
    done
    hash_is "$TARGET" "$ORIGINAL" || ok=0
    if [ "$ok" = 1 ]; then
        echo restored > "$STAGE/cleanup-state"
    else
        echo incomplete > "$STAGE/cleanup-state"
        result=90
    fi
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
[ ! -e "$INSTANCE" ] && [ ! -e "$TRACE/events/$GROUP" ] || exit 1
trap cleanup EXIT
trap 'exit 91' HUP INT TERM
INSTANCE_OWNED=1
mkdir "$INSTANCE"
echo 0 > "$INSTANCE/tracing_on"
echo 64 > "$INSTANCE/buffer_size_kb"
: > "$STAGE/registered"
for entry in $EVENTS; do
    event=${entry%%:*}; symbol=${entry#*:}
    echo "p:$GROUP/$event qca_cld3_kiwi_v2:$symbol" >> "$TRACE/kprobe_events"
    echo "$event" >> "$STAGE/registered"
done
echo 1 > "$INSTANCE/events/$GROUP/enable"
echo 1 > "$INSTANCE/tracing_on"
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
toggle_wifi
cp "$STAGE/post-toggle.json" "$STAGE/candidate-runtime.json"
printf 'candidate_readback_complete\n'
# EXIT performs unmount plus cfg readback/restoration, then removes owned probes.
