"""Bounded, removable probes for the SHA-matched PHY120 MLO startup path.

Uses a private trace instance. No global tracing toggle, pointer export, memory
write or driver patch is performed. Radio lifecycle remains owned by the trial.
"""
import argparse
import json
import math
import os
import re
import shlex
import tempfile
import uuid
from pathlib import Path

from device_io import checked

TRACE = "/sys/kernel/tracing"
MODULE = "qca_cld3_kiwi_v2"
MODULE_HASH = "e600a28ee8c4f5e3dd50b33237c278f776cce3d7d2cb4a58dde0e570f8825185"
CFG_HASH = "40a72e7f607b0394d6a74011a1ff40cb594a7f75dc3d8ebf00be7e3ee9650578"
PROBES = {
    "add_link": "p:{group}/add_link " + MODULE + ":wlan_hdd_cfg80211_add_intf_link requested_link=%x2:u32",
    "start_entry": "p:{group}/start_entry " + MODULE + ":wlan_hdd_cfg80211_start_ap requested_link=+32(%x2):u32",
    "start_ctx": "p:{group}/start_ctx " + MODULE + ":wlan_hdd_cfg80211_start_ap+0xe0 vdev=+8(%x20):u8 sap_link=+2143(%x20):u8 requested_link=+32(%x19):u32",
    "beacon_exists": "p:{group}/beacon_exists " + MODULE + ":wlan_hdd_cfg80211_start_ap+0x8cc vdev=+8(%x20):u8 sap_link=+2143(%x20):u8 requested_link=+32(%x19):u32",
    "start_ret": "r:{group}/start_ret " + MODULE + ":wlan_hdd_cfg80211_start_ap result=$retval:s32",
}
# All sites are SHA/Build-ID bound and independently instruction-audited.
# See SCC-PROBE-PLAN.md. No generic address or expression input is accepted.
SCC_PROBES = {
    "scc_decision": "p:{group}/scc_decision " + MODULE + ":wlan_hdd_cfg80211_start_ap+0x2f8 vdev=+8(%x20):u8 requested_freq=%x24:u32 mcc_allowed=%x0:u8 peer_vdev=-92(%x29):u8 peer_freq=-96(%x29):u32",
    "scc_override": "p:{group}/scc_override " + MODULE + ":wlan_hdd_cfg80211_start_ap+0xfbc vdev=+8(%x20):u8 override_freq=%x24:u32 peer_vdev=-92(%x29):u8",
    "sap_mcc_service": "p:{group}/sap_mcc_service " + MODULE + ":policy_mgr_allow_sap_go_concurrency+0xc8 requested_freq=%x19:u32 peer_freq=%x27:u32 supported=%x0:u8",
    "sap_scc_service": "p:{group}/sap_scc_service " + MODULE + ":policy_mgr_allow_sap_go_concurrency+0x154 requested_freq=%x19:u32 peer_freq=%x27:u32 supported=%x0:u8",
    "sap_same_mac": "p:{group}/sap_same_mac " + MODULE + ":policy_mgr_allow_sap_go_concurrency+0x1e0 requested_freq=%x19:u32 peer_freq=%x27:u32 same_mac=%x0:u8 dbs_capable=%x23:u8",
    "sbs_config": "p:{group}/sbs_config " + MODULE + ":policy_mgr_is_hw_sbs_capable+0x20 config_byte=%x8:u8",
    "sbs_fw_service": "p:{group}/sbs_fw_service " + MODULE + ":policy_mgr_is_hw_sbs_capable+0x4c supported=%x0:u8",
    "sbs_ret": "r:{group}/sbs_ret " + MODULE + ":policy_mgr_is_hw_sbs_capable supported=$retval:u8",
    "start_ret": PROBES["start_ret"],
}
# Trace frequency handoff and later SAP validation without changing driver policy.
# All fields and instruction sites are documented in SAP-FREQ-PROBE-PLAN.md.
SAP_FREQ_PROBES = {
    "hdd_channel_set": "p:{group}/hdd_channel_set " + MODULE + ":wlan_hdd_cfg80211_start_ap+0xadc vdev=+8(%x20):u8 config_freq=+720(%x20):u32 result=%x0:s32",
    "hdd_dfs_done": "p:{group}/hdd_dfs_done " + MODULE + ":wlan_hdd_cfg80211_start_bss+0x328 vdev=+8(%x22):u8 config_freq=+720(%x22):u32 result=%x0:s32",
    "hdd_ll_override": "p:{group}/hdd_ll_override " + MODULE + ":wlan_hdd_cfg80211_start_bss+0x340 vdev=+8(%x22):u8 old_freq=+720(%x22):u32 new_freq=%x0:u32",
    "hdd_sap_handoff": "p:{group}/hdd_sap_handoff " + MODULE + ":wlan_hdd_cfg80211_start_bss+0xf5c vdev=+8(%x22):u8 config_freq=+720(%x22):u32 sap_config_freq=+440(%x2):u32",
    "sap_fsm_start": "p:{group}/sap_fsm_start " + MODULE + ":wlansap_start_bss+0x310 vdev=+12(%x19):u8 current_freq=+0(%x19):u32",
    "sap_validate_entry": "p:{group}/sap_validate_entry " + MODULE + ":sap_validate_chan vdev=+12(%x0):u8 current_freq=+0(%x0):u32 cc_switch_mode=+1296(%x0):u8",
    "sap_overlap_done": "p:{group}/sap_overlap_done " + MODULE + ":sap_validate_chan+0x1a8 vdev=+12(%x19):u8 current_freq=+0(%x19):u32 candidate_freq=%x5:u32",
    "policy_scc_mode": "p:{group}/policy_scc_mode " + MODULE + ":policy_mgr_is_force_scc+0x18 switch_mode=%x8:u8",
    "sap_cc_override": "p:{group}/sap_cc_override " + MODULE + ":sap_validate_chan+0x358 vdev=+12(%x19):u8 old_freq=+0(%x19):u32 new_freq=%x8:u32",
    "sap_validate_done": "p:{group}/sap_validate_done " + MODULE + ":sap_fsm+0x840 vdev=+12(%x19):u8 current_freq=+0(%x19):u32 status=%x0:u32",
    "start_ret": PROBES["start_ret"],
}
PROBE_SETS = {"mlo": PROBES, "scc": SCC_PROBES, "sap_freq": SAP_FREQ_PROBES}
ALL_PROBES = PROBES | SCC_PROBES | SAP_FREQ_PROBES
STRICT_EVENTS = (SCC_PROBES.keys() | SAP_FREQ_PROBES.keys()) - {"start_ret"}
EVENT_FIELDS = {
    "add_link": {"requested_link"},
    "start_entry": {"requested_link"},
    "start_ctx": {"requested_link", "vdev", "sap_link"},
    "beacon_exists": {"requested_link", "vdev", "sap_link"},
    "start_ret": {"result"},
    "scc_decision": {"vdev", "requested_freq", "mcc_allowed", "peer_vdev", "peer_freq"},
    "scc_override": {"vdev", "override_freq", "peer_vdev"},
    "sap_mcc_service": {"requested_freq", "peer_freq", "supported"},
    "sap_scc_service": {"requested_freq", "peer_freq", "supported"},
    "sap_same_mac": {"requested_freq", "peer_freq", "same_mac", "dbs_capable"},
    "sbs_config": {"config_byte"},
    "sbs_fw_service": {"supported"},
    "sbs_ret": {"supported"},
    "hdd_channel_set": {"vdev", "config_freq", "result"},
    "hdd_dfs_done": {"vdev", "config_freq", "result"},
    "hdd_ll_override": {"vdev", "old_freq", "new_freq"},
    "hdd_sap_handoff": {"vdev", "config_freq", "sap_config_freq"},
    "sap_fsm_start": {"vdev", "current_freq"},
    "sap_validate_entry": {"vdev", "current_freq", "cc_switch_mode"},
    "sap_overlap_done": {"vdev", "current_freq", "candidate_freq"},
    "policy_scc_mode": {"switch_mode"},
    "sap_cc_override": {"vdev", "old_freq", "new_freq"},
    "sap_validate_done": {"vdev", "current_freq", "status"},
}
FIELDS = set().union(*EVENT_FIELDS.values())
BOOLEAN_FIELDS = {"mcc_allowed", "supported", "same_mac", "dbs_capable"}
BYTE_FIELDS = {"vdev", "sap_link", "peer_vdev", "config_byte", "cc_switch_mode", "switch_mode"}

MODULE_IDENTITIES = {MODULE: MODULE_HASH, "cfg80211": CFG_HASH}
MODULE_BUILD_IDS = {
    MODULE: "1baf6ae581cd9c2716cc2b424818b3fa4ed11dbe",
    "cfg80211": "fb4de78ddde53a16537112990a943ad8add0ea9b",
}
STATE_VERSION = 1


def save(path, value):
    """Publish complete owner state atomically, with private permissions from creation."""
    temporary = None
    try:
        with tempfile.NamedTemporaryFile(mode="w", dir=path.parent,
                                         prefix=path.name + ".", delete=False) as stream:
            temporary = Path(stream.name)
            json.dump(value, stream, indent=2)
            stream.write("\n")
            stream.flush()
            os.fsync(stream.fileno())
        os.replace(temporary, path)
    finally:
        if temporary is not None:
            temporary.unlink(missing_ok=True)


def validate_state(state, serial):
    """Reject unbound or malformed identities before issuing any device command."""
    if not isinstance(state, dict) or type(state.get("version")) is not int or state["version"] != STATE_VERSION:
        raise ValueError("unsupported trace state")
    if not isinstance(serial, str) or not serial or any(char.isspace() for char in serial):
        raise ValueError("invalid device identity")
    if state.get("device_serial") != serial:
        raise ValueError("trace session belongs to another device")
    if not isinstance(state.get("group"), str) or not re.fullmatch(r"hu_mlo_[0-9a-f]{12}", state["group"]):
        raise ValueError("invalid trace identity")
    profile = state.get("profile", "mlo")
    if not isinstance(profile, str) or profile not in PROBE_SETS:
        raise ValueError("invalid trace profile")
    names = state.get("registered")
    if (not isinstance(names, list) or any(not isinstance(name, str) or name not in PROBE_SETS[profile] for name in names)
            or len(set(names)) != len(names)):
        raise ValueError("invalid event identity")
    if type(state.get("instance_created")) is not bool:
        raise ValueError("invalid instance ownership")
    if state.get("module_sha256") != MODULE_IDENTITIES:
        raise ValueError("invalid module identity binding")
    if state.get("module_build_ids") != MODULE_BUILD_IDS:
        raise ValueError("invalid loaded module identity binding")
    if state.get("global_tracing_before") not in ("0", "1"):
        raise ValueError("invalid original trace state")
    return state


def load(path, serial):
    return validate_state(json.loads(path.read_text()), serial)


def write(serial, path, content):
    checked(serial, "printf '%s\\n' " + shlex.quote(content) + " > " + shlex.quote(path))


def prepare(serial, path, profile="mlo"):
    if not isinstance(profile, str) or profile not in PROBE_SETS:
        raise ValueError("invalid trace profile")
    if path.exists():
        raise ValueError("trace session already exists")
    for module, digest in ((MODULE, MODULE_HASH), ("cfg80211", CFG_HASH)):
        observed = checked(serial, f"sha256sum /vendor_dlkm/lib/modules/{module}.ko").split()[0]
        if observed != digest:
            raise ValueError("module identity changed")
    for module, build_id in MODULE_BUILD_IDS.items():
        # The ELF note is namesz=4, descsz=20, type=GNU_BUILD_ID, then GNU\0.
        note = checked(serial, f"od -An -tx1 -v /sys/module/{module}/notes/.note.gnu.build-id")
        if "".join(note.split()) != "040000001400000003000000474e5500" + build_id:
            raise ValueError("loaded module identity changed")
    group = "hu_mlo_" + uuid.uuid4().hex[:12]
    state = {"version": STATE_VERSION, "device_serial": serial, "profile": profile,
             "module_sha256": dict(MODULE_IDENTITIES),
             "module_build_ids": dict(MODULE_BUILD_IDS), "group": group,
             "registered": [], "instance_created": False,
             "global_tracing_before": checked(serial, f"cat {TRACE}/tracing_on").strip()}
    validate_state(state, serial)
    path.parent.mkdir(parents=True, exist_ok=True)
    save(path, state)
    instance = f"{TRACE}/instances/{group}"
    try:
        checked(serial, f"mkdir {instance}")
        state["instance_created"] = True
        save(path, state)
        write(serial, instance + "/tracing_on", "0")
        write(serial, instance + "/buffer_size_kb", "64")
        for name, definition in PROBE_SETS[profile].items():
            # Persist the precise cleanup identity before registration.
            state["registered"].append(name)
            save(path, state)
            checked(serial, "printf '%s\\n' " + shlex.quote(definition.format(group=group))
                    + f" >> {TRACE}/kprobe_events")
        write(serial, instance + f"/events/{group}/enable", "1")
        write(serial, instance + "/tracing_on", "1")
        state["ready"] = True
        save(path, state)
        return state
    except BaseException:
        # Use the in-memory owner state if persisting a successful mkdir failed.
        _cleanup_state(serial, path, state)
        raise


def parse_trace(text, allowed_events=None):
    """Export numeric event-specific fields only; never retain trace prefixes."""
    allowed = set(ALL_PROBES) if allowed_events is None else set(allowed_events)
    if not allowed <= ALL_PROBES.keys():
        raise ValueError("invalid event identity")
    events = []
    rejected = 0
    for line in text.splitlines():
        if not line.strip() or line.startswith("#"):
            continue
        match = re.search(r"-(\d+)\s+\[\d+\].*?\s(\d+\.\d+):\s+(\w+):", line)
        if not match or match[3] not in allowed:
            rejected += 1
            continue
        event = match[3]
        expected = EVENT_FIELDS[event]
        values = {}
        invalid_field = False
        for key, value in re.findall(r"(?<!\S)([A-Za-z_][A-Za-z_0-9]*)=([^\s]+)", line[match.end():]):
            if key not in expected:
                # Preserve the existing MLO parser's discard-only treatment of
                # extra private fields; the SCC/SAP schemas fail closed.
                if key in FIELDS or event in STRICT_EVENTS:
                    invalid_field = True
                continue
            if key in values:
                raise ValueError("duplicate trace field")
            if not re.fullmatch(r"-?(?:0x[0-9a-fA-F]+|\d+)", value):
                invalid_field = True
                continue
            number = int(value, 16 if "0x" in value else 10)
            minimum, maximum = ((-2**31, 2**31 - 1) if key == "result"
                                else (0, 1) if key in BOOLEAN_FIELDS
                                else (0, 255) if key in BYTE_FIELDS
                                else (0, 2**32 - 1))
            if not minimum <= number <= maximum:
                invalid_field = True
            values[key] = number
        if invalid_field or set(values) != expected:
            rejected += 1
            continue
        pid, timestamp = int(match[1]), float(match[2])
        if not 0 < pid < 2**31 or not math.isfinite(timestamp):
            rejected += 1
            continue
        events.append({"pid": pid, "boot_seconds": timestamp, "event": event, **values})
    return {"events": events, "unparsed_line_count": rejected}


def capture(serial, path):
    state = load(path, serial)
    if not state.get("ready") or state.get("cleaned") or not state["instance_created"]:
        raise ValueError("trace session is not active")
    instance = f"{TRACE}/instances/{state['group']}"
    try:
        write(serial, instance + "/tracing_on", "0")
        text = checked(serial, f"head -c 1048576 {instance}/trace")
        if len(text.encode()) >= 1048576:
            raise ValueError("trace capture truncated")
        result = parse_trace(text, state["registered"])
        result["group"] = state["group"]
        after = checked(serial, f"cat {TRACE}/tracing_on").strip()
        if after not in ("0", "1"):
            raise ValueError("invalid global trace state")
        result["global_tracing_after_capture"] = after
        save(path.with_name(path.stem + "-events.json"), result)
        return result
    except BaseException:
        _cleanup_state(serial, path, state)
        raise


def cleanup(serial, path):
    return _cleanup_state(serial, path, load(path, serial))


def _cleanup_state(serial, path, state):
    validate_state(state, serial)
    instance = f"{TRACE}/instances/{state['group']}"
    failures = []

    def attempt(label, command):
        try:
            return checked(serial, command)
        except Exception:
            # Keep cleanup moving; neither raw command output nor addresses are exported.
            failures.append(label)
            return None

    if state["instance_created"]:
        attempt("stop-instance", f"test ! -d {instance} || printf '0\\n' > {instance}/tracing_on")
        attempt("disable-events", f"test ! -d {instance}/events/{state['group']} || printf '0\\n' > {instance}/events/{state['group']}/enable")
        attempt("remove-instance", f"test ! -d {instance} || rmdir {instance}")
    for name in reversed(state["registered"]):
        event = state["group"] + "/" + name
        # Kernels canonicalize a return probe as r16: (or another maxactive count).
        # A registration that failed may be absent; remove only this exact identity.
        attempt("remove-" + name,
                f"if grep -qE '^[pr][0-9]*:{event} ' {TRACE}/kprobe_events; then "
                + "printf '%s\\n' " + shlex.quote("-:" + event) + f" >> {TRACE}/kprobe_events; fi")
    if state["instance_created"]:
        # Retry after removing event references if the first rmdir failed.
        attempt("remove-instance-final", f"test ! -d {instance} || rmdir {instance}")
    remaining = attempt("read-probes", f"cat {TRACE}/kprobe_events")
    instance_exists = attempt("read-instance", f"if test -d {instance}; then printf 1; else printf 0; fi")
    state["cleaned"] = (remaining is not None and state["group"] + "/" not in remaining
                        and instance_exists == "0")
    if state["cleaned"]:
        state["ready"] = False
    after = attempt("read-global-tracing", f"cat {TRACE}/tracing_on")
    after = after.strip() if after is not None else None
    if after not in ("0", "1"):
        failures.append("invalid-global-tracing")
        after = None
    state["global_tracing_after"] = after
    state["global_tracing_unchanged"] = state["global_tracing_after"] == state["global_tracing_before"]
    state["cleanup_failed_steps"] = failures
    save(path, state)
    if not state["cleaned"]:
        raise RuntimeError("trace cleanup incomplete; owner state retained for retry")
    return state


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("operation", choices=("prepare", "capture", "cleanup"))
    parser.add_argument("--serial", required=True)
    parser.add_argument("--state", type=Path, required=True)
    parser.add_argument("--profile", choices=tuple(PROBE_SETS), default=None,
                        help="Prepare only: choose a fixed probe set (default: mlo)")
    args = parser.parse_args()
    if args.operation != "prepare" and args.profile is not None:
        parser.error("--profile is only accepted for prepare")
    result = (prepare(args.serial, args.state, args.profile or "mlo")
              if args.operation == "prepare" else globals()[args.operation](args.serial, args.state))
    print(json.dumps(result, indent=2))
