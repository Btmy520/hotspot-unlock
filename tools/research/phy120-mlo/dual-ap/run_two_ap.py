"""Dispatch one supervised independent-AP control; never label it MLO or HBS."""

import argparse
import hashlib
import json
from pathlib import Path
import re
import shlex
import stat
import sys
import uuid

BASE = Path(__file__).resolve().parent
sys.path.insert(0, str(BASE.parent))
import run_first_link as shared

METADATA_KEYS = {
    "id", "scope", "stage", "session", "local", "interface_a", "interface_b",
    "channel_a", "channel_b", "width",
}
EXPECTED_FAILURES = (ValueError, TypeError, shared.TrialError, OSError, UnicodeError)


def validate_metadata(value, base=BASE):
    if not isinstance(value, dict) or set(value) != METADATA_KEYS:
        raise ValueError("invalid_metadata_shape")
    identity = value.get("id")
    if not isinstance(identity, str) or str(uuid.UUID(identity)) != identity:
        raise ValueError("invalid_uuid")
    expected = {
        "scope": "independent_dual_5g_ap_control",
        "stage": "/data/local/tmp/hu-mlo-" + identity,
        "session": "/data/vendor/wifi/hostapd/hu-mlo-" + identity,
        "local": str(base / "sessions" / identity),
    }
    if any(value.get(key) != target for key, target in expected.items()):
        raise ValueError("unexpected_paths_or_scope")
    for key in ("interface_a", "interface_b"):
        if not isinstance(value.get(key), str) or not re.fullmatch(r"hu_[a-z0-9]{3,11}", value[key]):
            raise ValueError("invalid_interface")
    if value["interface_a"] == value["interface_b"]:
        raise ValueError("interfaces_not_distinct")
    for key, number in (("channel_a", 36), ("channel_b", 149), ("width", 20)):
        if type(value.get(key)) is not int or value[key] != number:
            raise ValueError("unexpected_parameters")
    return value.copy()


def uploads_for(metadata, guard_dex):
    directory = Path(metadata["local"])
    info = directory.lstat()
    if not stat.S_ISDIR(info.st_mode) or directory.resolve() != directory or stat.S_IMODE(info.st_mode) != 0o700:
        raise ValueError("invalid_session_directory")
    script = shared.read_regular(directory / "run.sh", shared.LIMIT).decode("utf-8")
    for name, key in (("STAGE", "stage"), ("SESSION", "session"),
                      ("IFACE_A", "interface_a"), ("IFACE_B", "interface_b")):
        assignments = re.findall(rf"^[ \t]*(?:(?:export|readonly)[ \t]+)?{name}=.*$", script, re.MULTILINE)
        if assignments != [f"{name}='{metadata[key]}'"]:
            raise ValueError("script_identity_mismatch")
    sources = [(directory / name, name) for name in ("run.sh", "ap-a.conf", "ap-b.conf")]
    sources.append((guard_dex, "guard.dex"))
    return [shared.Upload(path, name, hashlib.sha256(shared.read_regular(
        path, 1048576, name.endswith(".conf"))).hexdigest()) for path, name in sources]


def evidence_names():
    names = ["owned-ifindex-a", "owned-ifindex-b", "owned-process", "logcat-safe.out"]
    for side in ("a", "b"):
        for sample in ("initial", 1, 2, "failure"):
            names.extend((f"status-{side}-{sample}-safe.out", f"kernel-{side}-{sample}-safe.out"))
    return names


def collect(device, metadata, run):
    """Keep each missing/invalid file explicit; never consult another session."""
    manifest, values, indices = [], {}, {}
    for name in evidence_names():
        entry = {"file": name, "status": "invalid"}
        try:
            remote = shlex.quote(metadata["stage"] + "/" + name)
            command = (f"if [ ! -e {remote} ] && [ ! -L {remote} ]; then exit 44; fi; "
                       f"test -f {remote} && test ! -L {remote} || exit 45; "
                       f"head -c {shared.LIMIT + 1} {remote}")
            response = device.root(command)
            entry["adb_exit"] = response.code
            absent = response.code == 44 and not response.stdout and not response.stderr and not response.timed_out
            if absent:
                entry["status"] = "absent"
            else:
                shared.require_success(response, "evidence_read_failed")
                if response.stderr or len(response.stdout.encode("utf-8")) > shared.LIMIT:
                    raise ValueError("invalid_capture")
                if name.startswith("owned-ifindex-"):
                    value = shared.sanitized_evidence("owned-ifindex", response.stdout, None)
                    indices[name[-1]] = value["ifindex"]
                else:
                    side = name.split("-")[1] if name.startswith("kernel-") else None
                    value = shared.sanitized_evidence(name, response.stdout, indices.get(side))
                shared.save_json(run / "evidence" / (name + ".json"), value)
                values[name] = value
                entry["status"] = "present"
        except EXPECTED_FAILURES:
            # A failed read, timeout, or persistence error must not skip remaining
            # collectors or the independent final baseline in main().
            entry["status"] = "invalid"
        manifest.append(entry)
    shared.save_json(run / "evidence-manifest.json", manifest)
    return manifest, values


def mapping(value):
    return value if isinstance(value, dict) else {}


def integer_equals(value, expected):
    return type(value) is int and value == expected


def assess(values):
    """Require four complete observations bound to their own interface IDs."""
    values = mapping(values)
    native_ok, kernel_ok = True, True
    indices = {side: mapping(values.get("owned-ifindex-" + side)).get("ifindex") for side in ("a", "b")}
    distinct = all(type(index) is int and index > 0 for index in indices.values()) and indices["a"] != indices["b"]
    for side, frequency in (("a", 5180), ("b", 5745)):
        for sample in (1, 2):
            fields = mapping(values.get(f"status-{side}-{sample}-safe.out")).get("fields")
            if not isinstance(fields, list) or any(not isinstance(field, str) for field in fields):
                native_ok = False
            else:
                native_ok &= ([field for field in fields if field.startswith("state=")] == ["state=ENABLED"]
                              and [field for field in fields if field.startswith("freq=")] == [f"freq={frequency}"])
            kernel = mapping(values.get(f"kernel-{side}-{sample}-safe.out"))
            channel = mapping(kernel.get("top_level_channel"))
            kernel_ok &= (
                kernel.get("status") == "observed"
                and kernel.get("operation") == "get_interface"
                and integer_equals(kernel.get("executor_uid"), 0)
                and integer_equals(kernel.get("ifindex"), indices[side])
                and integer_equals(kernel.get("iftype_enum"), 3)
                and integer_equals(channel.get("frequency_mhz"), frequency)
                and integer_equals(channel.get("channel_width_enum"), 1)
                and integer_equals(channel.get("center_frequency1_mhz"), frequency)
                and (channel.get("center_frequency2_mhz") is None or integer_equals(channel.get("center_frequency2_mhz"), 0))
            )
    return {"distinct_interfaces": bool(distinct), "both_native_enabled_on_requested_frequencies": bool(native_ok),
            "both_kernel_channels_match_in_two_samples": bool(kernel_ok),
            "independent_dual_ap_observed": bool(distinct and native_ok and kernel_ok),
            "client_mlo": "not_verified", "hbs": "not_verified"}


def create_run(metadata):
    runs = BASE / "checks/runs"
    runs.mkdir(parents=True, exist_ok=True, mode=0o700)
    if runs.resolve() != runs:
        raise ValueError("unsafe_runs_directory")
    run = runs / metadata["id"]
    run.mkdir(mode=0o700)
    for name in ("evidence", "after-a", "after-b"):
        (run / name).mkdir(mode=0o700)
    shared.save_json(run / "session.json", {k: v for k, v in metadata.items() if k != "local"})
    return run


def verify_final_baselines(device, metadata, run):
    states = []
    for side in ("a", "b"):
        try:
            state = shared.final_state(device, {"interface": metadata["interface_" + side]}, run / ("after-" + side))
        except Exception:
            state = {"verified": False, "error": "final_baseline_read_or_write_failed"}
        states.append(state)
    return states


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True, type=shared.serial_token)
    parser.add_argument("--guard-dex", required=True, type=Path)
    args = parser.parse_args(argv)
    try:
        metadata = validate_metadata(shared.strict_json(shared.read_regular(BASE / "current-session.json", 8192).decode("utf-8")), BASE)
        uploads = uploads_for(metadata, args.guard_dex)
        run = create_run(metadata)
        shared.save_json(run / "uploads.json", [{"name": item.name, "sha256": item.digest} for item in uploads])
    except EXPECTED_FAILURES:
        print(json.dumps({"status": "failed", "failure": "preparation_failed"}))
        return 1

    device = shared.Device(args.serial)
    report, failure, manifest, values = {}, None, [], {}
    try:
        shared.stage_uploads(device, metadata, uploads)
        report = shared.run_guard(device, metadata, run)
    except Exception:
        failure = "upload_or_dispatch_failed"
    try:
        manifest, values = collect(device, metadata, run)
    except Exception:
        failure = failure or "evidence_collection_failed"
    finally:
        # Also run these reads for an unexpected collector exception or an
        # interrupt; never re-dispatch the guard to recover missing evidence.
        final_states = verify_final_baselines(device, metadata, run)
    complete = (len(manifest) == len(evidence_names())
                and all(isinstance(item, dict) and item.get("file") == name
                        and item.get("status") in {"present", "absent"}
                        for item, name in zip(manifest, evidence_names())))
    result = {"session_id": metadata["id"], "guard_success": shared.guard_succeeded(report),
              "failure": failure, "final_baseline_verified": all(mapping(state).get("verified") is True for state in final_states),
              "evidence_collection_complete": complete, "automatic_retry": False, "automatic_cleanup": False,
              **assess(values)}
    success = (failure is None and result["guard_success"] and result["final_baseline_verified"]
               and complete and result["independent_dual_ap_observed"])
    result["status"] = "completed" if success else "failed"
    try:
        shared.save_json(run / "assessment.json", result)
    except EXPECTED_FAILURES:
        result["status"] = "failed"
        result["failure"] = "assessment_persistence_failed"
        success = False
    print(json.dumps(result))
    return 0 if success else 1


if __name__ == "__main__":
    raise SystemExit(main())
