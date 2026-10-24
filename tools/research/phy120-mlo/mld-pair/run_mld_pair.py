"""Deploy and dispatch one prepared two-netdev common-AP-MLD trial.

This runner only uploads the already reviewed session files, starts the trial
once with a bounded host timeout, and copies back the non-sensitive evidence.
It never retries, never installs anything, and never edits saved configuration.
"""

from __future__ import annotations

import argparse
import hashlib
import json
from pathlib import Path
import shlex
import stat
import subprocess
import sys
import uuid


BASE = Path(__file__).resolve().parent
SCOPE = "two_netdev_common_ap_mld"
EXPECTED_FILES = (
    "logcat-safe.out",
    "trial-summary-safe.json",
    "owned-process",
    "owned-wiphy",
    "interfaces-current.out",
    "ap-current.out",
)


def strict_json(text: str):
    def unique(pairs):
        keys = [key for key, _ in pairs]
        if len(keys) != len(set(keys)):
            raise ValueError("duplicate key")
        return dict(pairs)

    return json.loads(text, object_pairs_hook=unique)


def validate_metadata(value, base: Path = BASE):
    keys = {"id", "scope", "stage", "session", "local", "interface_a", "interface_b",
            "channel_a", "channel_b", "width_mhz", "width_b_mhz", "mld_id", "explicit_mld_addr"}
    if not isinstance(value, dict) or set(value) != keys:
        raise ValueError("invalid_metadata_shape")
    identity = value.get("id")
    if not isinstance(identity, str) or str(uuid.UUID(identity)) != identity:
        raise ValueError("invalid_uuid")
    expected = {
        "scope": SCOPE,
        "stage": "/data/local/tmp/hu-mlo-" + identity,
        "session": "/data/vendor/wifi/hostapd/hu-mlo-" + identity,
        "local": str(base / "sessions" / identity),
    }
    if any(value.get(key) != target for key, target in expected.items()):
        raise ValueError("unexpected_paths_or_scope")
    for key in ("interface_a", "interface_b"):
        if not isinstance(value.get(key), str) or not value[key].startswith("hu_ml"):
            raise ValueError("invalid_interface")
    if value["interface_a"] == value["interface_b"]:
        raise ValueError("interfaces_not_distinct")
    for key, number in (("channel_a", 36), ("channel_b", 149), ("width_mhz", 80), ("mld_id", 17)):
        if type(value.get(key)) is not int or value[key] != number:
            raise ValueError("unexpected_parameters")
    if value.get("width_b_mhz") not in (20, 80):
        raise ValueError("unexpected_parameters")
    if type(value.get("explicit_mld_addr")) is not bool:
        raise ValueError("unexpected_parameters")
    directory = Path(value["local"])
    info = directory.lstat()
    if not stat.S_ISDIR(info.st_mode) or directory.resolve() != directory or stat.S_IMODE(info.st_mode) != 0o700:
        raise ValueError("invalid_session_directory")
    return value.copy()


def adb(serial: str, command: str, timeout: int):
    return subprocess.run(
        ["adb", "-s", serial, "shell", command],
        capture_output=True, text=True, timeout=timeout, check=False,
    )


def root(serial: str, command: str, timeout: int):
    return adb(serial, "su -c " + shlex.quote(command), timeout)


def read_regular(path: Path) -> bytes:
    info = path.lstat()
    if not stat.S_ISREG(info.st_mode) or info.st_nlink != 1:
        raise ValueError("invalid_session_file")
    data = path.read_bytes()
    if len(data) > 1_048_576:
        raise ValueError("session_file_too_large")
    return data


def deploy(serial: str, metadata) -> list[dict]:
    stage = metadata["stage"]
    result = adb(serial, f"mkdir -p {shlex.quote(stage)}", 20)
    if result.returncode != 0:
        raise RuntimeError("stage_create_failed")
    uploads = []
    for name in ("run.sh", "mld-a.conf", "mld-b.conf"):
        data = read_regular(Path(metadata["local"]) / name)
        target = stage + "/" + name
        pushed = subprocess.run(
            ["adb", "-s", serial, "push", str(Path(metadata["local"]) / name), target],
            capture_output=True, text=True, timeout=60, check=False,
        )
        if pushed.returncode != 0:
            raise RuntimeError("upload_failed")
        chmod = root(serial, f"chmod 600 {shlex.quote(target)}", 20)
        if chmod.returncode != 0:
            raise RuntimeError("upload_permission_failed")
        uploads.append({"name": name, "sha256": hashlib.sha256(data).hexdigest()})
    return uploads


def run(serial: str, metadata, timeout: int):
    script = metadata["stage"] + "/run.sh"
    return adb(serial, "su -c " + shlex.quote("sh " + shlex.quote(script)), timeout)


def collect(serial: str, metadata) -> dict:
    stage = metadata["stage"]
    result = {}
    for name in EXPECTED_FILES:
        remote = stage + "/" + name
        read = root(serial, f"if [ -f {shlex.quote(remote)} ]; then head -c 1048577 {shlex.quote(remote)}; fi", 20)
        if read.returncode == 0 and len(read.stdout) <= 1_048_576:
            result[name] = read.stdout
        else:
            result[name] = None
    for side in ("a", "b"):
        for tag in ("initial", "1", "2", "failure", "after_a"):
            for prefix in ("status", "kernel", "iw"):
                name = f"{prefix}-{side}-{tag}-safe.out"
                remote = stage + "/" + name
                read = root(serial, f"if [ -f {shlex.quote(remote)} ]; then cat {shlex.quote(remote)}; fi", 20)
                result[name] = read.stdout if read.returncode == 0 else None
    return result


def cleanup(serial: str, metadata) -> bool:
    """Remove only this session's private configuration after evidence capture."""
    stage = metadata["stage"]
    session = metadata["session"]
    root(serial, f"rm -f {shlex.quote(stage)}/mld-a.conf {shlex.quote(stage)}/mld-b.conf {shlex.quote(stage)}/run.sh; "
                 f"rm -rf {shlex.quote(session)}", 30)
    remaining = root(serial, f"if [ -e {shlex.quote(stage)}/mld-a.conf ] || [ -e {shlex.quote(stage)}/mld-b.conf ] "
                             f"|| [ -e {shlex.quote(session)} ]; then echo present; fi", 20)
    return "present" not in remaining.stdout


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True)
    parser.add_argument("--timeout", type=int, default=180)
    arguments = parser.parse_args(argv)
    try:
        metadata = validate_metadata(strict_json((BASE / "current-session.json").read_text(encoding="utf-8")))
    except (OSError, ValueError) as failure:
        print(json.dumps({"status": "failed", "failure": "preparation_failed"}))
        return 1

    runs = BASE / "checks" / "runs"
    runs.mkdir(parents=True, exist_ok=True, mode=0o700)
    output = runs / metadata["id"]
    output.mkdir(mode=0o700)
    (output / "evidence").mkdir(mode=0o700)

    summary = {"status": "failed", "failure": None, "session_id": metadata["id"]}
    try:
        uploads = deploy(arguments.serial, metadata)
        (output / "uploads.json").write_text(json.dumps(uploads, indent=2) + "\n", encoding="utf-8")
        completed = run(arguments.serial, metadata, arguments.timeout)
        summary["remote_exit"] = completed.returncode
        summary["remote_stdout"] = completed.stdout[-8000:]
        summary["remote_stderr"] = completed.stderr[-4000:]
    except subprocess.TimeoutExpired:
        summary["failure"] = "host_timeout"
    except (OSError, RuntimeError, ValueError):
        summary["failure"] = "deploy_or_dispatch_failed"
    finally:
        try:
            evidence = collect(arguments.serial, metadata)
            for name, value in evidence.items():
                if value is not None:
                    (output / "evidence" / (name + ".txt")).write_text(value, encoding="utf-8")
            summary["evidence_present"] = sorted(name for name, value in evidence.items() if value is not None)
            summary["evidence_absent"] = sorted(name for name, value in evidence.items() if value is None)
        except Exception:
            summary["failure"] = summary["failure"] or "evidence_collection_failed"
        try:
            summary["private_configs_removed"] = cleanup(arguments.serial, metadata)
        except Exception:
            summary["private_configs_removed"] = False
    (output / "summary.json").write_text(json.dumps(summary, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(summary, indent=2))
    return 0 if summary.get("remote_exit") == 0 and summary.get("failure") is None else 1


if __name__ == "__main__":
    raise SystemExit(main())
