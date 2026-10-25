#!/usr/bin/env python3
"""Reviewable, bounded PHY120 upstream-hostapd probe; --plan is the default.

No device command is issued until --execute and the explicit approval flag are
both present. The flag records approval; it cannot obtain or replace approval.
Raw device output is never printed or written to the evidence directory.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import secrets
import shlex
import subprocess
import sys
import threading
import time

EXPECTED_MODULE = "e600a28ee8c4f5e3dd50b33237c278f776cce3d7d2cb4a58dde0e570f8825185"
EXPECTED_KERNEL = "6.1.141-android14-11-o-gb6893081c037"
KERNEL_READER = "/data/adb/hu-mlo/hu-mlo-kernel-read"
POLICY_READER = "/data/local/tmp/hu-policy-reader"
APPROVAL = "temporary-fixed-channel-beacon-probe-approved"
DEVICE_LABEL = "u:object_r:hal_wifi_hostapd_default_exec:s0"
QCA_ERRORS = (
    "mlo_mgr_ml_peer_exist_on_diff_ml_ctx",
    "MLO SAP concurrency check fails",
    "WLAN_CLIENT_CONNECT_EX event failed",
    "Peer object not found",
)
LOG_ERRORS = (
    "Failed to add BSS", "Failed to add link", "add link failed",
    "Failed to set interface", "Could not set interface",
    "Failed to set beacon parameters", "Failed to set channel",
    "Could not select hw_mode and channel", "Unable to setup interface",
    "Failed to initialize interface", "MLD: Not supported by the driver",
    "Failed to initialize context", "ACS: Automatic channel selection started",
    "BSS already beaconing", "Failed to remove link BSS interface",
    "unknown configuration item", "Invalid argument", "Operation not supported",
    "Device or resource busy", "Permission denied", "No such device",
    "Beacon set failed", "Operation already in progress",
    "fixed_channel requires an explicit channel without ACS",
    "Fixed channel: refusing primary/secondary channel switch",
    "Fixed channel: refusing HT20 fallback after coexistence scan",
    "Fixed channel: HE capability requires HT20 fallback",
    "Fixed channel: configured HT40 channel pair is not allowed",
    "Fixed channel: HT40 scan failed",
    "Fixed channel: refusing alternate HT40 secondary channel",
)
CHANNEL_KEYS = ("frequency_mhz", "channel_width_enum", "center_frequency1_mhz",
                "center_frequency2_mhz")
STATUS_NUMBERS = ("freq", "channel", "secondary_channel", "vht_oper_chwidth",
                  "vht_oper_centr_freq_seg0_idx", "he_oper_chwidth",
                  "he_oper_centr_freq_seg0_idx", "eht_oper_chwidth",
                  "eht_oper_centr_freq_seg0_idx", "link_id", "mld_link_id[0]",
                  "num_links", "num_sta[0]")


class ProbeError(Exception):
    """Fixed diagnostic codes only; never includes raw subprocess output."""


def integer(value, low=0, high=2**31 - 1):
    if isinstance(value, bool):
        raise ProbeError("invalid_numeric_field")
    if isinstance(value, str) and not re.fullmatch(r"[0-9]+", value):
        raise ProbeError("invalid_numeric_field")
    if not isinstance(value, (int, str)) or not low <= int(value) <= high:
        raise ProbeError("invalid_numeric_field")
    return int(value)


def channel_projection(obj):
    if not isinstance(obj, dict):
        raise ProbeError("kernel_channel_schema")
    return {k: None if obj.get(k) is None else integer(obj[k]) for k in CHANNEL_KEYS}


def project_kernel(raw, ifindex, wiphy):
    try:
        obj = json.loads(raw)
    except (ValueError, TypeError):
        raise ProbeError("kernel_reader_invalid_json") from None
    if not isinstance(obj, dict):
        raise ProbeError("kernel_reader_json_object_required")
    if (obj.get("schema_version") != 1 or obj.get("read_only") is not True
            or obj.get("operation") != "get_interface"
            or obj.get("executor_uid") != 0 or obj.get("status") != "observed"
            or obj.get("ifindex") != ifindex or obj.get("wiphy") != wiphy
            or obj.get("iftype_enum") != 3):
        raise ProbeError("kernel_reader_identity_or_status")
    links = obj.get("links")
    if not isinstance(links, list) or len(links) > 16:
        raise ProbeError("kernel_links_schema")
    result = {"ifindex": ifindex, "wiphy": wiphy, "iftype_enum": 3,
              "mlo_links_attribute_present": obj.get("mlo_links_attribute_present") is True,
              "mld_addr_present": obj.get("mld_addr_present") is True,
              "top_level_channel": channel_projection(obj.get("top_level_channel")),
              "links": []}
    ids = set()
    for entry in links:
        if not isinstance(entry, dict):
            raise ProbeError("kernel_link_object_required")
        link_id = integer(entry.get("link_id"), high=15)
        if link_id in ids:
            raise ProbeError("kernel_duplicate_link_id")
        ids.add(link_id)
        result["links"].append({"link_id": link_id, **channel_projection(entry)})
    return result


def project_status(raw):
    fields = {}
    for line in raw.splitlines():
        if "=" in line:
            key, value = line.split("=", 1)
            fields[key] = value
    result = {}
    if fields.get("state") in {"UNINITIALIZED", "DISABLED", "COUNTRY_UPDATE",
                               "ACS", "HT_SCAN", "DFS", "ENABLED"}:
        result["state"] = fields["state"]
    for key in STATUS_NUMBERS:
        value = fields.get(key)
        if value is not None and re.fullmatch(r"-?[0-9]{1,8}", value):
            result[key] = int(value)
    # Address values are compared only in memory and never returned.
    addr_pattern = r"(?:[0-9a-fA-F]{2}:){5}[0-9a-fA-F]{2}"
    addresses = {key: value.lower() for key, value in fields.items()
                 if key in {"bssid[0]", "mld_addr[0]", "link_addr"}
                 and re.fullmatch(addr_pattern, value)}
    result["bssid_present"] = "bssid[0]" in addresses
    result["mld_addr_present"] = "mld_addr[0]" in addresses
    result["link_addr_present"] = "link_addr" in addresses
    result["all_addresses_nonzero_unicast"] = (len(addresses) == 3 and all(
        int(value.replace(":", ""), 16) != 0 and not int(value.split(":")[0], 16) & 1
        for value in addresses.values()))
    if len(addresses) == 3:
        result["bssid_equals_mld_addr"] = addresses["bssid[0]"] == addresses["mld_addr[0]"]
        result["bssid_equals_link_addr"] = addresses["bssid[0]"] == addresses["link_addr"]
    return result, addresses


def structure_verified(observation, snapshots, both, relation_ok):
    expected = {0: (5180, 3, 5210)}
    if both:
        expected[1] = (2437, 1, 2437)
    seen = {x["link_id"]: (x["frequency_mhz"], x["channel_width_enum"],
                           x["center_frequency1_mhz"]) for x in observation["links"]}
    return (observation["mlo_links_attribute_present"] and seen == expected
            and len(snapshots) == len(expected) and relation_ok
            and all(x.get("state") == "ENABLED" for x in snapshots)
            and all(x.get("freq") == expected[i][0] for i, x in enumerate(snapshots))
            and all(x.get("link_id") == i and x.get("mld_link_id[0]") == i
                    and x.get("num_links") == len(expected) for i, x in enumerate(snapshots))
            and all(x.get("all_addresses_nonzero_unicast")
                    and x.get("bssid_equals_link_addr") is True
                    and x.get("bssid_equals_mld_addr") is False for x in snapshots)
            and all(x.get("num_sta[0]") == 0 for x in snapshots))


def project_log(line):
    """Return fixed literals/numbers only, never sanitized free-form text."""
    if re.search(r"(?i)hex(?:dump)?|(?:\b[0-9a-f]{2} ){5}[0-9a-f]{2}\b", line):
        return None
    # Known error literals are reconstructed even when the original mentions BSSID.
    for error in LOG_ERRORS + QCA_ERRORS:
        if error in line:
            out = {"event": "hostapd_error", "error": error}
            match = re.search(r"(?:ret|errno|result)=(-?[0-9]{1,5})(?:\D|$)", line)
            if error == "Beacon set failed":
                match = re.search(r"Beacon set failed:\s*(-?[0-9]{1,5})(?:\s|$)", line)
            if match is None:
                match = re.search(re.escape(error) + r"[^()\n]{0,100}:\s*(-?[0-9]{1,5})\s*\(", line)
            if match:
                out["return_code"] = int(match[1])
            for reason in ("Operation already in progress", "Invalid argument",
                           "Operation not supported", "Device or resource busy",
                           "Permission denied", "No such device"):
                if "(" + reason + ")" in line:
                    out["errno_reason"] = reason
            return out
    if "SSID" in line or "ssid=" in line:
        return None
    if "AP-ENABLED" in line:
        return {"event": "AP-ENABLED"}
    if "AP-DISABLED" in line:
        return {"event": "AP-DISABLED"}
    match = re.search(r"Setup of (first|non first) link \(([0-9]+)\)", line)
    if match:
        return {"event": "hostapd_link_setup", "first": match[1] == "first",
                "link_id": int(match[2])}
    match = re.search(r"valid_links=0x([0-9a-fA-F]{1,4}) active_links=0x([0-9a-fA-F]{1,4})", line)
    if match:
        return {"event": "userspace_link_masks", "valid_links": int(match[1], 16),
                "active_links": int(match[2], 16), "kernel_context_proven": False}
    match = re.search(r"(?:fixed.channel|fixed_channel).*", line, re.I)
    if match:
        # Patched log wording is intentionally not copied before source review.
        return {"event": "fixed_channel_diagnostic",
                "failure_word_present": bool(re.search(r"fail|reject|refus|abort", line, re.I))}
    if re.search(r"\berror\b|\bfailed\b|\bfailure\b|\brejected\b", line, re.I):
        return {"event": "unclassified_error_line_dropped"}
    return None


class Runner:
    def __init__(self, args):
        self.args = args
        self.events = []
        self.failures = []
        self.lock = threading.Lock()
        self.evidence = Path(args.evidence_dir).resolve()
        self.evidence.mkdir(parents=True, exist_ok=False, mode=0o700)
        self.log = (self.evidence / "events.jsonl").open("x", encoding="utf-8")
        os.chmod(self.evidence / "events.jsonl", 0o600)

    def emit(self, kind, **fields):
        event = {"elapsed_seconds": round(time.monotonic() - self.started, 3),
                 "kind": kind, **fields}
        encoded = json.dumps(event, sort_keys=True)
        with self.lock:
            if self.log.closed:
                return
            self.events.append(event)
            self.log.write(encoded + "\n")
            self.log.flush()
            print(encoded, flush=True)

    def root(self, script, timeout=5, data=None, check=True):
        command = [self.args.adb, "-d", "shell", "-T", "su", "-c", shlex.quote(script)]
        try:
            proc = subprocess.run(command, input=data, stdout=subprocess.PIPE,
                                  stderr=subprocess.PIPE, timeout=timeout)
        except subprocess.TimeoutExpired:
            raise ProbeError("adb_command_timeout") from None
        except OSError:
            raise ProbeError("adb_launch_failed") from None
        if check and proc.returncode:
            self.emit("command_failed", exit_code=proc.returncode)
            for line in (proc.stdout + proc.stderr).decode("utf-8", "replace").splitlines():
                projected = project_log(line)
                if projected is not None:
                    self.emit("command_diagnostic", **projected)
            raise ProbeError("device_command_failed")
        return proc.stdout.decode("utf-8", "replace"), proc.returncode

    def baseline(self, stage_expected_absent=True):
        # iw link/dev, process command lines and device identifiers stay on device.
        script = r'''
set -eu
set -o pipefail
printf 'uid=%s\n' "$(id -u)"
[ "$(getprop ro.product.model)" = PHY120 ] && echo model_ok=1 || echo model_ok=0
[ "$(getprop ro.build.version.release)" = 16 ] && echo android_ok=1 || echo android_ok=0
printf 'kernel=%s\n' "$(uname -r)"
toybox sha256sum /vendor/lib/modules/qca_cld3_kiwi_v2.ko | awk '{print "module_sha=" $1}'
ps -A -o NAME | awk 'index($0, "hostapd") {n++} END {print "hostapd_count=" n+0}'
iw dev | awk '/^[[:space:]]*type AP[[:space:]]*$/ {n++} END {print "ap_count=" n+0}'
[ "$(cmd wifi status | head -n 1)" = 'Wifi is enabled' ] && echo wifi_enabled=1 || echo wifi_enabled=0
[ "$(iw dev wlan0 link)" = 'Not connected.' ] && echo wlan0_disconnected=1 || echo wlan0_disconnected=0
iw dev wlan0 info | awk '/^[[:space:]]*wiphy [0-9]+$/ {print "wiphy=" $2}'
count=0
for p in /data/local/tmp/hu-upstream-* /data/vendor/wifi/hostapd/hu-upstream-* /data/adb/hu-dualband-* /data/adb/hu-scc-*; do
  [ ! -e "$p" ] || count=$((count+1))
done
printf 'probe_stage_count=%s\n' "$count"
'''
        out, _ = self.root(script)
        fields = dict(line.split("=", 1) for line in out.splitlines() if "=" in line)
        required = {"uid": "0", "model_ok": "1", "android_ok": "1",
                    "kernel": EXPECTED_KERNEL, "module_sha": EXPECTED_MODULE,
                    "hostapd_count": "0", "ap_count": "0", "wifi_enabled": "1",
                    "wlan0_disconnected": "1"}
        if stage_expected_absent:
            required["probe_stage_count"] = "0"
        checks = {key + "_matches": fields.get(key) == value for key, value in required.items()}
        out, _ = self.root(POLICY_READER)
        # This helper reports loaded configuration, not effective firmware policy.
        try:
            obj = json.loads(out)
        except ValueError:
            raise ProbeError("policy_reader_invalid_json") from None
        if not isinstance(obj, dict):
            raise ProbeError("policy_reader_json_object_required")
        if (obj.get("schema_version") != 1 or obj.get("executor_uid") != 0
                or obj.get("source") != "loaded_cfg_store"):
            raise ProbeError("policy_reader_identity")
        policy = {}
        for name, key in (("scc", "gWlanMccToSccSwitchMode"), ("sbs", "enable_sbs")):
            entry = obj.get(key, {})
            if not isinstance(entry, dict):
                raise ProbeError("policy_reader_field_schema")
            policy[name] = integer(entry.get("value")) if entry.get("state") == "observed" else None
        checks["policy_matches"] = policy == {"scc": 3, "sbs": 0}
        self.emit("baseline", checks=checks, **policy, effective_firmware_policy_proven=False,
                  stage_scan_scope=["/data/local/tmp/hu-upstream-*",
                                    "/data/vendor/wifi/hostapd/hu-upstream-*",
                                    "/data/adb/hu-dualband-*", "/data/adb/hu-scc-*"],
                  existing_assets_excluded=["/data/adb/hu-mlo", "/data/adb/hu-mlo-research"])
        if not all(checks.values()):
            raise ProbeError("baseline_gate_failed")
        return integer(fields.get("wiphy"), high=255)

    def kernel(self, ifindex, wiphy):
        raw, _ = self.root(f"{KERNEL_READER} {ifindex} {wiphy}")
        return project_kernel(raw, ifindex, wiphy)

    def qca_snapshot(self):
        # Only counts of known literals cross ADB; do not clear the kernel log.
        script = "set -o pipefail; dmesg | awk '" + " ".join(
            f'index($0, "{value}") {{ c{i}++ }}' for i, value in enumerate(QCA_ERRORS))
        script += " END { " + "; ".join(f'print c{i}+0' for i in range(len(QCA_ERRORS))) + " }'"
        raw, _ = self.root(script)
        values = raw.splitlines()
        if len(values) != len(QCA_ERRORS):
            raise ProbeError("dmesg_counter_schema")
        return [integer(value) for value in values]

    def config(self, interface, ctrl, band):
        common = (f"interface={interface}\ndriver=nl80211\nctrl_interface={ctrl}\n"
                  "ssid=hu-upstream-beacon-probe\nlogger_syslog=0\nlogger_stdout=-1\nwpa=0\nauth_algs=1\n"
                  "macaddr_acl=1\nmax_num_sta=0\nmld_ap=1\n"
                  "wmm_enabled=1\nieee80211n=1\nieee80211ax=1\nieee80211be=1\nfixed_channel=1\n")
        if band == "A":
            return common + ("hw_mode=a\nchannel=36\nht_capab=[HT40+]\n"
                             "ieee80211ac=1\nvht_oper_chwidth=1\n"
                             "vht_oper_centr_freq_seg0_idx=42\nhe_oper_chwidth=1\n"
                             "he_oper_centr_freq_seg0_idx=42\neht_oper_chwidth=1\n"
                             "eht_oper_centr_freq_seg0_idx=42\n")
        return common + ("hw_mode=g\nchannel=6\nhe_oper_chwidth=0\n"
                         "he_oper_centr_freq_seg0_idx=6\neht_oper_chwidth=0\n"
                         "eht_oper_centr_freq_seg0_idx=6\n")

    def identity(self, stage, require_watchdog=True):
        gate = f"[ -f {stage}/watchdog.verified ] && " if require_watchdog else ""
        raw, _ = self.root(f"if {gate}[ -f {stage}/identity ]; then cat {stage}/identity; fi")
        fields = raw.split()
        if len(fields) != 2:
            raise ProbeError("process_identity_schema")
        return integer(fields[0], low=1), integer(fields[1], low=1)

    @staticmethod
    def owned_test(pid, start, executable):
        return (f'[ -r /proc/{pid}/stat ] && '
                f'[ "$(awk \'{{print $22}}\' /proc/{pid}/stat)" = {start} ] && '
                f'[ "$(readlink /proc/{pid}/exe)" = {shlex.quote(executable)} ] && '
                f'[ "$(awk \'/^Uid:/ {{print $2,$3,$4,$5}}\' /proc/{pid}/status)" = "0 0 0 0" ]')

    def stop_owned(self, stage, interface, ifindex, pid_info, executable=None):
        if pid_info is None:
            # If launch occurred but identity was unreadable, never guess a PID.
            raise ProbeError("cleanup_missing_process_identity")
        pid, start = pid_info
        test = self.owned_test(pid, start, executable or stage + "/hostapd")
        script = (f'if [ -e /proc/{pid} ]; then {test} || exit 81; '
                  f'kill -TERM {pid}; echo TERM; else echo EXITED; fi')
        raw, _ = self.root(script)
        if raw.strip() == "TERM":
            self.emit("cleanup_signal", pid=pid, signal="SIGTERM", escalated=False,
                      ownership_revalidated=True)
        for _ in range(20):
            raw, _ = self.root(f'[ -e /proc/{pid} ] && echo present || echo absent')
            if raw.strip() == "absent":
                break
            time.sleep(0.1)
        else:
            self.root(f"{test} || exit 81; kill -KILL {pid}")
            self.emit("cleanup_signal", pid=pid, signal="SIGKILL", escalated=True,
                      ownership_revalidated=True)
            for _ in range(20):
                raw, _ = self.root(f'[ -e /proc/{pid} ] && echo present || echo absent')
                if raw.strip() == "absent":
                    break
                time.sleep(0.1)
            else:
                raise ProbeError("cleanup_daemon_still_present_after_owned_kill")
        if interface is None and ifindex is None:
            self.emit("owned_process_removed", pid=pid, radio_interface_created=False)
            return
        if interface is None or ifindex is None:
            raise ProbeError("cleanup_incomplete_interface_identity")
        # The unique interface name AND its recorded ifindex must still match.
        script = (f'if [ -e /sys/class/net/{interface}/ifindex ]; then '
                  f'[ "$(cat /sys/class/net/{interface}/ifindex)" = {ifindex} ] || exit 82; '
                  f'iw dev {interface} del; fi')
        self.root(script)
        self.emit("owned_process_and_interface_removed", pid=pid, ifindex=ifindex)

    def watchdog(self, stage, interface, ifindex, executable=None, deadline=20):
        # Root-owned private script. Its stdin/stdout/stderr are detached from ADB.
        # It never kills a process unless all four original identity checks match.
        executable = executable or stage + "/hostapd"
        if (interface is None) != (ifindex is None):
            raise ProbeError("watchdog_incomplete_interface_identity")
        remove_interface = "echo owned_process_stopped >> " + stage + "/watchdog_result\n"
        if interface is not None:
            remove_interface = f'''if [ -e /sys/class/net/{interface}/ifindex ]; then
  [ "$(cat /sys/class/net/{interface}/ifindex)" = {ifindex} ] || exit 1
  iw dev {interface} del || exit 1
fi
echo owned_netdev_removed >> {stage}/watchdog_result
'''
        return f'''#!/system/bin/sh
pid=$1
start=$2
wpid=$$
wstart=$(awk '{{print $22}}' /proc/$$/stat) || exit 1
wsid=$(awk '{{print $6}}' /proc/$$/stat) || exit 1
[ "$wpid" = "$wsid" ] || exit 1
[ "$(id -u)" = 0 ] || exit 1
printf '%s %s %s\\n' "$wpid" "$wstart" "$wsid" > {stage}/watchdog.ready.tmp || exit 1
mv {stage}/watchdog.ready.tmp {stage}/watchdog.ready || exit 1
owned() {{
  [ -r /proc/$pid/stat ] &&
  [ "$(awk '{{print $22}}' /proc/$pid/stat)" = "$start" ] &&
  [ "$(readlink /proc/$pid/exe)" = {executable} ] &&
  [ "$(awk '/^Uid:/ {{print $2,$3,$4,$5}}' /proc/$pid/status)" = '0 0 0 0' ]
}}
sleep {deadline}
[ -d {stage} ] || exit 0
if [ -e /proc/$pid ]; then
  owned || {{ echo identity_mismatch > {stage}/watchdog_result; exit 1; }}
  echo SIGTERM > {stage}/watchdog_result
  kill -TERM "$pid" || exit 1
  sleep 2
  if [ -e /proc/$pid ]; then
    owned || {{ echo identity_mismatch >> {stage}/watchdog_result; exit 1; }}
    echo SIGKILL >> {stage}/watchdog_result
    kill -KILL "$pid" || exit 1
    sleep 1
  fi
fi
[ ! -e /proc/$pid ] || {{ echo process_remains >> {stage}/watchdog_result; exit 1; }}
[ -d {stage} ] || exit 0
{remove_interface}
# Stage is intentionally retained for the local runner's independent verification.
'''

    def upload_binary(self, stage, name, content, phase, label=False):
        target = f"{stage}/{name}"
        self.root(f"umask 077; cat > {target}", timeout=15, data=content)
        raw, _ = self.root(f"set -o pipefail; toybox sha256sum {target} | awk '{{print $1}}'")
        verified = raw.strip() == hashlib.sha256(content).hexdigest()
        self.emit("temporary_binary_hash", phase=phase, binary_role=name,
                  matches_local_binary=verified)
        if not verified:
            raise ProbeError("temporary_binary_hash_mismatch")
        self.root(f"chmod 700 {target}" + (f"; chcon {DEVICE_LABEL} {target}" if label else ""))

    def control(self, stage, ctrl, socket, command, client_dir):
        # Every control client gets an explicit root-private local socket directory.
        argv = [stage + "/hostapd_cli", "-s", client_dir,
                "-p", ctrl, "-i", socket, *command]
        raw, _ = self.root(shlex.join(argv), timeout=2)
        return raw

    def assert_cli_stopped(self, stage):
        # An ADB timeout is not proof that its remote CLI child has exited.
        script = f'''count=0
candidates=$(pidof hostapd_cli 2>/dev/null) || candidates=
set -- $candidates
[ "$#" -le 16 ] || exit 88
for pid in "$@"; do
  case "$pid" in ''|*[!0-9]*) exit 88;; esac
  target=$(readlink /proc/$pid/exe 2>/dev/null) || {{
    [ ! -d /proc/$pid ] || exit 88
    continue
  }}
  [ "$target" != {stage}/hostapd_cli ] || count=$((count+1))
done
printf '%s\\n' "$count"
'''
        raw, _ = self.root(script)
        count = integer(raw.strip())
        self.emit("owned_cli_process_check", remaining=count)
        if count:
            raise ProbeError("owned_cli_still_running_stage_retained")

    @staticmethod
    def daemon_state():
        return {"proc": None, "thread": None, "pid_info": None, "started": None}

    def start_daemon(self, state, records, executable, command, phase,
                     interface=None, ifindex=None, deadline=20):
        self.root(f"umask 077; cat > {records}/watchdog.sh",
                  data=self.watchdog(records, interface, ifindex, executable, deadline).encode())
        script = f'''set -eu
pid=$$
start=$(awk '{{print $22}}' /proc/$$/stat)
printf '%s %s\\n' "$pid" "$start" > {records}/identity
nohup setsid /system/bin/sh {records}/watchdog.sh "$pid" "$start" </dev/null >/dev/null 2>&1 &
i=0
while [ ! -f {records}/watchdog.ready ] && [ "$i" -lt 20 ]; do
  sleep 0.1
  i=$((i+1))
done
[ -f {records}/watchdog.ready ] || exit 86
read wpid wstart wsid < {records}/watchdog.ready
case "$wpid:$wstart:$wsid" in *[!0-9:]*|::*|:*|*:) exit 87;; esac
[ "$wpid" = "$wsid" ] || exit 87
[ "$wsid" != "$(awk '{{print $6}}' /proc/$$/stat)" ] || exit 87
[ "$(awk '{{print $22}}' /proc/$wpid/stat)" = "$wstart" ] || exit 87
[ "$(awk '{{print $6}}' /proc/$wpid/stat)" = "$wsid" ] || exit 87
[ "$(readlink /proc/$wpid/exe)" = "$(readlink /proc/$$/exe)" ] || exit 87
[ "$(awk '/^Uid:/ {{print $2,$3,$4,$5}}' /proc/$wpid/status)" = '0 0 0 0' ] || exit 87
kill -0 "$wpid" || exit 87
printf '%s %s %s\\n' "$wpid" "$wstart" "$wsid" > {records}/watchdog.verified
exec {shlex.join(command)}
'''
        proc = subprocess.Popen([self.args.adb, "-d", "shell", "-T", "su", "-c", shlex.quote(script)],
                                stdin=subprocess.DEVNULL, stdout=subprocess.PIPE,
                                stderr=subprocess.STDOUT)
        state["proc"] = proc
        state["started"] = time.monotonic()
        state["thread"] = threading.Thread(target=self.consume, args=(proc, phase), daemon=True)
        state["thread"].start()
        identity_deadline = time.monotonic() + 3
        owned_ready = False
        while time.monotonic() < identity_deadline:
            try:
                state["pid_info"] = self.identity(records, require_watchdog=False)
                pid, start = state["pid_info"]
                _, code = self.root(f"[ -f {records}/watchdog.verified ] && "
                                    + self.owned_test(pid, start, executable), check=False)
                if code == 0:
                    owned_ready = True
                    break
            except ProbeError:
                pass
            if proc.poll() is not None:
                raise ProbeError("hostapd_exited_before_identity")
            time.sleep(0.1)
        if not owned_ready:
            raise ProbeError("hostapd_identity_timeout")
        raw, _ = self.root(f"cat {records}/watchdog.verified")
        ready = raw.split()
        if len(ready) != 3:
            raise ProbeError("watchdog_verified_record_invalid")
        self.emit("watchdog_verified", phase=phase, pid=integer(ready[0], low=1),
                  starttime=integer(ready[1], low=1), session=integer(ready[2], low=1),
                  independent_session=True, root_uids=True, executable_matches_shell=True,
                  term_deadline_seconds=deadline)
        pid, start = state["pid_info"]
        self.emit("owned_daemon_verified", phase=phase, pid=pid, starttime=start, uid=0,
                  executable_matches=True)

    def finish_daemon(self, state, records, executable, interface=None, ifindex=None):
        if state["proc"] is None:
            return
        self.stop_owned(records, interface, ifindex, state["pid_info"], executable)
        try:
            state["proc"].wait(timeout=2)
        except subprocess.TimeoutExpired:
            raise ProbeError("adb_stream_not_closed") from None
        if state["thread"] is not None:
            state["thread"].join(timeout=2)
            if state["thread"].is_alive():
                raise ProbeError("log_filter_stream_not_closed")

    def watchdog_actions(self, records, phase):
        raw, _ = self.root(f"if [ -f {records}/watchdog_result ]; then "
                           f"cat {records}/watchdog_result; fi")
        allowed = {"SIGTERM", "SIGKILL", "identity_mismatch", "process_remains",
                   "owned_netdev_removed", "owned_process_stopped"}
        actions = [line for line in raw.splitlines() if line in allowed]
        self.emit("watchdog_actions", phase=phase, actions=actions,
                  signal_escalated="SIGKILL" in actions)

    def preflight(self, stage, ctrl, phase):
        # Independent lifecycle records prevent an old watchdog touching RF records.
        records = stage + "/preflight"
        sockets = ctrl + "/preflight"
        executable = stage + "/hostapd"
        state = self.daemon_state()
        ping_ok = False
        cleaned = False
        self.root(f"set -eu; umask 077; mkdir {records} {sockets}; chmod 700 {records} {sockets}")
        try:
            self.start_daemon(state, records, executable,
                              [executable, "-d", "-g", sockets + "/global"],
                              phase + "_control_preflight", deadline=10)
            self.root(f"i=0; while [ ! -S {sockets}/global ] && [ \"$i\" -lt 10 ]; do "
                      f"sleep 0.1; i=$((i+1)); done; [ -S {sockets}/global ]", timeout=2)
            reply = self.control(stage, sockets, "global", ["ping"], ctrl + "/clients")
            ping_ok = reply.strip() == "PONG"
            self.emit("control_ping", phase=phase, pong=ping_ok, radio_interface_created=False)
            if not ping_ok:
                raise ProbeError("control_preflight_ping_failed")
        except (ProbeError, OSError, KeyboardInterrupt) as error:
            code = str(error) if isinstance(error, ProbeError) else type(error).__name__
            self.failures.append({"phase": phase, "stage": "control_preflight", "error": code})
            self.emit("control_preflight_failure", phase=phase, error=code)
            raise
        finally:
            try:
                self.finish_daemon(state, records, executable)
                self.watchdog_actions(records, phase + "_control_preflight")
                # A still-running CLI after an ADB timeout also blocks the baseline.
                self.assert_cli_stopped(stage)
                self.baseline(stage_expected_absent=False)
                self.root(f"rm -rf {records} {sockets}")
                cleaned = True
            except (ProbeError, OSError, KeyboardInterrupt) as error:
                code = str(error) if isinstance(error, ProbeError) else type(error).__name__
                self.failures.append({"phase": phase, "stage": "control_preflight_cleanup", "error": code})
                self.emit("control_preflight_cleanup_failure", phase=phase, error=code)
                raise
            finally:
                self.emit("control_preflight_result", phase=phase, pong=ping_ok,
                          cleanup_verified=cleaned, radio_interface_created=False)

    def run_phase(self, name, both, wiphy, binary, cli_binary):
        token = secrets.token_hex(5)
        stage = f"/data/local/tmp/hu-upstream-{token}"
        ctrl = f"/data/vendor/wifi/hostapd/hu-upstream-{token}"
        interface = "hu" + token  # within IFNAMSIZ
        daemon = self.daemon_state()
        ifindex = None
        created = False
        success = False
        stage_removed = False
        self.emit("phase_begin", phase=name, stage=stage, ctrl=ctrl, interface=interface)
        before = self.qca_snapshot()
        try:
            self.root(f"set -eu; umask 077; [ ! -e {stage} ]; [ ! -e {ctrl} ]; "
                      f"[ ! -e /sys/class/net/{interface} ]; mkdir {stage}; "
                      f"echo {token} > {stage}/owner; chmod 700 {stage}")
            created = True
            self.root(f"set -eu; umask 077; mkdir {ctrl}; "
                      f"echo {token} > {ctrl}/owner; chmod 700 {ctrl}")
            self.root(f"set -eu; umask 077; mkdir {ctrl}/clients; chmod 700 {ctrl}/clients")
            # Both files are transferred inside the root-only stage, never to vendor.
            self.upload_binary(stage, "hostapd", binary, name, label=True)
            self.upload_binary(stage, "hostapd_cli", cli_binary, name)
            self.preflight(stage, ctrl, name)
            # Exact PONG and full preflight process cleanup precede any radio change.
            wiphy = self.baseline(stage_expected_absent=False)
            for band in (["A", "B"] if both else ["A"]):
                data = self.config(interface, ctrl, band).encode()
                self.root(f"umask 077; cat > {stage}/{band}.conf", data=data)
            self.root(f"iw phy phy{wiphy} interface add {interface} type __ap")
            raw, _ = self.root(f"cat /sys/class/net/{interface}/ifindex")
            ifindex = integer(raw.strip(), low=1)
            self.emit("owned_interface_created", phase=name, ifindex=ifindex, wiphy=wiphy)
            command = [stage + "/hostapd", "-d", "-S", stage + "/A.conf"]
            if both:
                command.append(stage + "/B.conf")
            self.start_daemon(daemon, stage, stage + "/hostapd", command, name,
                              interface, ifindex)
            proc = daemon["proc"]
            started = daemon["started"]
            # Leave time for an HT coexistence scan; never disable the scan.
            while time.monotonic() - started < 10:
                if proc.poll() is not None:
                    raise ProbeError("hostapd_exited_during_observation")
                time.sleep(0.2)
            snapshots = []
            private_addresses = []
            for link_id in range(2 if both else 1):
                raw = self.control(stage, ctrl, interface,
                                   ["raw", "LINKID", str(link_id), "STATUS"], ctrl + "/clients")
                status, addresses = project_status(raw)
                snapshots.append(status)
                private_addresses.append(addresses)
                self.emit("link_status", phase=name, expected_link_id=link_id, status=status)
            if both:
                a, b = private_addresses
                relation_ok = (all("mld_addr[0]" in x and "bssid[0]" in x for x in (a, b))
                               and a["mld_addr[0]"] == b["mld_addr[0]"]
                               and a["bssid[0]"] != b["bssid[0]"])
                self.emit("address_relationships", phase=name,
                          both_mld_addresses_present=all("mld_addr[0]" in x for x in (a, b)),
                          mld_addresses_equal=(a.get("mld_addr[0]") == b.get("mld_addr[0]")
                                               if all("mld_addr[0]" in x for x in (a, b)) else None),
                          bssids_distinct=(a.get("bssid[0]") != b.get("bssid[0]")
                                          if all("bssid[0]" in x for x in (a, b)) else None))
            else:
                relation_ok = True
            observation = self.kernel(ifindex, wiphy)
            self.emit("kernel_links", phase=name, observation=observation,
                      qca_internal_shared_mld_proven=False)
            success = structure_verified(observation, snapshots, both, relation_ok)
            if not success:
                raise ProbeError("ap_structure_or_fixed_channel_not_verified")
            if time.monotonic() - started >= 19:
                raise ProbeError("observation_deadline_reached")
        except (ProbeError, OSError, KeyboardInterrupt) as error:
            failure = str(error) if isinstance(error, ProbeError) else type(error).__name__
            self.failures.append({"phase": name, "stage": "observation", "error": failure})
            self.emit("phase_failure", phase=name, failure=failure)
            raise
        finally:
            clean = False
            try:
                if daemon["proc"] is not None:
                    self.finish_daemon(daemon, stage, stage + "/hostapd", interface, ifindex)
                elif ifindex is not None:
                    self.root(f'[ "$(cat /sys/class/net/{interface}/ifindex)" = {ifindex} ] '
                              f'&& iw dev {interface} del')
                if created:
                    self.watchdog_actions(stage, name)
                    # Verify radio/process baseline before deleting forensic stage.
                    self.assert_cli_stopped(stage)
                    self.baseline(stage_expected_absent=False)
                    self.root(f"set -eu; [ \"$(cat {stage}/owner)\" = {token} ]; "
                              f"if [ -e {ctrl} ]; then [ \"$(cat {ctrl}/owner)\" = {token} ]; "
                              f"rm -rf {ctrl}; fi; rm -rf {stage}")
                    stage_removed = True
                self.baseline()
                clean = True
            except (ProbeError, OSError, KeyboardInterrupt) as error:
                failure = str(error) if isinstance(error, ProbeError) else type(error).__name__
                self.failures.append({"phase": name, "stage": "cleanup", "error": failure})
                self.emit("cleanup_failure", phase=name, error=failure)
                raise
            finally:
                self.emit("phase_cleanup", phase=name, verified=clean,
                          stage_removal_verified=stage_removed,
                          stage_may_remain=created and not stage_removed, stage=stage)
            after = self.qca_snapshot()
            deltas = {message: after[i] - before[i] for i, message in enumerate(QCA_ERRORS)}
            self.emit("known_qca_error_count_changes", phase=name, changes=deltas,
                      ring_buffer_wrap_possible=any(n < 0 for n in deltas.values()))
            if any(n != 0 for n in deltas.values()):
                raise ProbeError("kernel_error_count_changed_or_log_wrapped")
        self.emit("phase_result", phase=name, ap_structure_verified=success,
                  client_mlo_verified=False, qca_internal_shared_mld_proven=False)

    def consume(self, proc, phase):
        # Iteration can receive raw MACs/IEs; they remain transient in memory.
        # A bounded readline prevents malicious/unexpected unbounded lines.
        while True:
            raw = proc.stdout.readline(65537)
            if not raw:
                break
            if len(raw) > 65536 or not raw.endswith(b"\n"):
                while raw and not raw.endswith(b"\n"):
                    raw = proc.stdout.readline(65537)
                continue
            event = project_log(raw.decode("utf-8", "replace"))
            if event is not None:
                self.emit("hostapd", phase=phase, **event)

    def run(self):
        self.started = time.monotonic()
        try:
            binary = Path(self.args.binary).read_bytes()
            cli_binary = Path(self.args.cli_binary).read_bytes()
            self.emit("execution_approval_recorded", scope=APPROVAL,
                      sequence=self.args.sequence,
                      binary_sha256=hashlib.sha256(binary).hexdigest(),
                      cli_binary_sha256=hashlib.sha256(cli_binary).hexdigest(),
                      approval_is_external_human_decision=True)
            self.baseline()
            self.root(f"set -e; test -x {KERNEL_READER}; "
                      "command -v nohup >/dev/null; command -v setsid >/dev/null")
            # ab-only is an explicit experiment-order choice, not a relaxed gate.
            if self.args.sequence == "a-then-ab":
                self.run_phase("single_A", False, self.baseline(), binary, cli_binary)
            self.run_phase("shared_interface_A_B", True, self.baseline(), binary, cli_binary)
            self.emit("result", ap_structure_verified=True, client_mlo_verified=False,
                      qca_internal_shared_mld_proven=False)
            return 0
        except (ProbeError, OSError, KeyboardInterrupt) as error:
            code = str(error) if isinstance(error, ProbeError) else type(error).__name__
            self.emit("result", ap_structure_verified=False, client_mlo_verified=False,
                      failure=code, phase_failures=self.failures,
                      no_driver_or_policy_forced_recovery=True)
            return 1
        finally:
            self.log.close()


def plan(sequence="a-then-ab"):
    return {"mode": "plan", "adb_called": False, "device_writes": False,
            "requires_explicit_user_confirmation": True,
            "sequence": sequence,
            "phases": (["single_A_36_80_center42"] if sequence == "a-then-ab" else [])
                      + ["same_interface_A_link0_B_6_20_link1"],
            "control_preflight": "zero-config global socket PONG and verified cleanup before each radio phase",
            "cli_timeout_policy": "local ADB deadline only; live owned CLI or failed baseline retains stage and blocks radio",
            "preflight_watchdog_term_seconds": 10,
            "watchdog_term_seconds": 20, "watchdog_kill_grace_seconds": 2,
            "deadline_kind": "bounded best effort; uninterruptible driver state is not recoverable by this runner",
            "configuration": {"fixed_channel": 1, "mld_ap": 1, "wpa": 0,
                              "macaddr_acl": 1, "max_num_sta": 0, "logger_syslog": 0,
                              "mld_addr_written": False, "bssid_written": False},
            "temporary_changes": ["one root-only stage per phase", "one new AP netdev per phase",
                                  "root-only control and CLI-client directories per phase",
                                  "temporary hostapd and local CLI upload/hash/chmod; hostapd-only chcon"],
            "excluded": ["kernel modules", "QCA policy patches", "direct MLD context writes",
                         "vendor replacement", "persistent settings", "DHCP/bridge/IP", "client association"],
            "evidence": "strict projections only; no raw hostapd/iw/status/dmesg files",
            "recovery": "TERM verified owned PID; after 2s revalidate before owned SIGKILL; delete owned netdev; verify baseline; remove own stage",
            "signal_escalation_recorded": True,
            "failure": "stop after failed phase; retain unresolved state; no module reload or policy recovery"}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--plan", action="store_true")
    mode.add_argument("--execute", action="store_true")
    parser.add_argument("--approval", choices=[APPROVAL])
    parser.add_argument("--sequence", choices=["a-then-ab", "ab-only"], default="a-then-ab",
                        help="ab-only requires authorization for a combined-link trial before single-A validation")
    parser.add_argument("--binary")
    parser.add_argument("--cli-binary", help="local upstream static hostapd_cli binary; required for --execute")
    parser.add_argument("--evidence-dir")
    parser.add_argument("--adb", default="adb")
    args = parser.parse_args()
    if not args.execute:
        print(json.dumps(plan(args.sequence), ensure_ascii=False, indent=2))
        return 0
    if args.approval != APPROVAL or not all((args.binary, args.cli_binary, args.evidence_dir)):
        parser.error("--execute requires explicit approval, --binary, --cli-binary and --evidence-dir")
    return Runner(args).run()


if __name__ == "__main__":
    sys.exit(main())
