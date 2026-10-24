"""Run one manually reviewed native trial and retain isolated research evidence.

Importing this module performs no I/O. It never creates a session, retries the
trial, deletes device state, or interprets stale files from another run.
"""

from dataclasses import dataclass
from pathlib import Path
import argparse
import hashlib
import json
import os
import re
import shlex
import stat
import subprocess
import sys
import uuid


BASE = Path(__file__).resolve().parent
CORE = "/data/local/tmp/wifi7core"
KERNEL_HELPER = "/data/local/tmp/hu-mlo-kernel-read-20261024"
GUARD_CLASS = "com.btmy.wifi7hotspot.validation.NativeSessionGuard"
LIMIT = 65_536
TOKEN = re.compile(r"[a-z][a-z0-9_]{0,63}\Z")
COMMON_KEYS = {"id", "interface", "stage", "session", "local", "scope", "channel", "width_mhz", "mld_id"}
DUAL_KEYS = {"second_channel", "second_width_mhz"}
EVIDENCE_FILES = (
    "owned-ifindex", "owned-process", "start.out", "create.out", "delete.out",
    "ping.out", "interfaces-before.out", "add.out", "enable.out", "status-safe.out",
    "kernel-safe.out", "iw-safe.out", "logcat-safe.out", "add-b.out", "enable-b.out",
    "poll-safe.out", "status-a-safe.out", "status-b-safe.out", "kernel-dual-safe.out",
    "kernel-dual-second-safe.out",
)


class TrialError(Exception):
    """Fixed public failure label plus optional private command diagnostics."""

    def __init__(self, label: str, result=None):
        super().__init__(label)
        self.label = label
        self.result = result


@dataclass(frozen=True)
class CommandResult:
    code: int
    stdout: str
    stderr: str
    timed_out: bool = False


@dataclass(frozen=True)
class Upload:
    local: Path
    name: str
    digest: str


def strict_json(text: str):
    def pairs(items):
        result = {}
        for key, value in items:
            if key in result:
                raise ValueError("duplicate_json_key")
            result[key] = value
        return result
    return json.loads(text, object_pairs_hook=pairs,
                      parse_constant=lambda value: (_ for _ in ()).throw(ValueError("nonfinite_json")))


def read_regular(path: Path, limit: int, private: bool = False) -> bytes:
    descriptor = os.open(path, os.O_RDONLY | os.O_NOFOLLOW | os.O_CLOEXEC)
    try:
        metadata = os.fstat(descriptor)
        if not stat.S_ISREG(metadata.st_mode) or metadata.st_nlink != 1 or metadata.st_size > limit:
            raise TrialError("invalid_local_file")
        if private and stat.S_IMODE(metadata.st_mode) != 0o600:
            raise TrialError("configuration_must_be_0600")
        with os.fdopen(descriptor, "rb", closefd=False) as stream:
            content = stream.read(limit + 1)
        if len(content) != metadata.st_size:
            raise TrialError("local_file_changed")
        return content
    finally:
        os.close(descriptor)


def validate_metadata(value: object, base: Path = BASE) -> dict:
    if not isinstance(value, dict):
        raise TrialError("invalid_metadata")
    scope = value.get("scope")
    expected_keys = COMMON_KEYS | (DUAL_KEYS if scope == "dual_5g_mld_link_attempt" else set())
    if scope not in {"single_5g_mld_link_attempt", "dual_5g_mld_link_attempt"} or set(value) != expected_keys:
        raise TrialError("invalid_metadata_scope")
    session_id = value.get("id")
    try:
        if not isinstance(session_id, str) or str(uuid.UUID(session_id)) != session_id:
            raise ValueError()
    except ValueError as failure:
        raise TrialError("invalid_session_uuid") from failure
    interface = value.get("interface")
    if not isinstance(interface, str) or re.fullmatch(r"hu_mlo[0-9]{6}", interface) is None:
        raise TrialError("invalid_experiment_interface")
    expected = {
        "stage": "/data/local/tmp/hu-mlo-" + session_id,
        "session": "/data/vendor/wifi/hostapd/hu-mlo-" + session_id,
        "local": str(base / "sessions" / session_id),
    }
    if any(value.get(key) != path for key, path in expected.items()):
        raise TrialError("metadata_path_mismatch")
    for key, expected_number in {"channel": 36, "width_mhz": 80, "mld_id": 17}.items():
        if type(value.get(key)) is not int or value[key] != expected_number:
            raise TrialError("unexpected_trial_parameters")
    if scope == "dual_5g_mld_link_attempt":
        if type(value.get("second_channel")) is not int or value["second_channel"] != 149:
            raise TrialError("unexpected_second_channel")
        if type(value.get("second_width_mhz")) is not int or value["second_width_mhz"] not in {20, 80}:
            raise TrialError("unexpected_second_width")
    return value.copy()


def prepare_uploads(metadata: dict) -> list[Upload]:
    local = Path(metadata["local"])
    info = local.lstat()
    if not stat.S_ISDIR(info.st_mode) or local.resolve() != local or stat.S_IMODE(info.st_mode) != 0o700:
        raise TrialError("session_directory_must_be_private")
    script = read_regular(local / "run.sh", LIMIT).decode("utf-8")
    for variable, key in (("STAGE", "stage"), ("SESSION", "session"), ("IFACE", "interface")):
        matches = re.findall(rf"^{variable}='([^']+)'$", script, re.MULTILINE)
        if matches != [metadata[key]]:
            raise TrialError("script_metadata_mismatch")
    files = [(local / "run.sh", "run.sh", False), (local / "link-a.conf", "link-a.conf", True),
             (BASE / "guard-build/dex/classes.dex", "guard.dex", False)]
    second = local / "link-b.conf"
    if metadata["scope"] == "dual_5g_mld_link_attempt":
        files.append((second, "link-b.conf", True))
    elif second.exists() or second.is_symlink():
        raise TrialError("unexpected_second_configuration")
    return [Upload(path, name, hashlib.sha256(read_regular(path, 1_048_576 if name == "guard.dex" else LIMIT, private)).hexdigest())
            for path, name, private in files]


def private_write(path: Path, content: str) -> None:
    descriptor = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL | os.O_NOFOLLOW | os.O_CLOEXEC, 0o600)
    try:
        os.fchmod(descriptor, 0o600)
        with os.fdopen(descriptor, "w", encoding="utf-8", closefd=False) as stream:
            stream.write(content)
            stream.flush()
            os.fsync(descriptor)
    finally:
        os.close(descriptor)


def save_json(path: Path, value: object) -> None:
    private_write(path, json.dumps(value, indent=2, ensure_ascii=True) + "\n")


def create_run_directory(metadata: dict) -> Path:
    runs = BASE / "checks/runs"
    runs.mkdir(parents=True, mode=0o700, exist_ok=True)
    if runs.resolve() != runs or not runs.is_dir():
        raise TrialError("unsafe_runs_directory")
    destination = runs / metadata["id"]
    try:
        destination.mkdir(mode=0o700)  # An existing UUID is never reused.
    except FileExistsError as failure:
        raise TrialError("run_already_recorded") from failure
    (destination / "evidence").mkdir(mode=0o700)
    return destination


def serial_token(value: str) -> str:
    if re.fullmatch(r"[A-Za-z0-9]{1,64}", value) is None:
        raise argparse.ArgumentTypeError("serial must be a short alphanumeric USB token")
    return value


def parse_arguments(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True, type=serial_token,
                        help="USB serial for this supervised trial")
    return parser.parse_args(argv)


@dataclass(frozen=True)
class Device:
    serial: str

    def adb(self, *arguments: str, timeout: int = 20) -> CommandResult:
        try:
            # Serial is always its own argv element, never part of a shell string.
            process = subprocess.run(["adb", "-s", self.serial, *arguments], capture_output=True,
                                     text=True, errors="replace", timeout=timeout, check=False)
            return CommandResult(process.returncode, process.stdout, process.stderr)
        except subprocess.TimeoutExpired as error:
            def text(value):
                return value.decode("utf-8", errors="replace") if isinstance(value, bytes) else value or ""
            return CommandResult(-1, text(error.stdout), text(error.stderr), True)

    def root(self, command: str, timeout: int = 20) -> CommandResult:
        return self.adb("shell", "su -c " + shlex.quote(command), timeout=timeout)


def require_success(result: CommandResult, label: str) -> CommandResult:
    if result.code != 0 or result.timed_out:
        raise TrialError(label, result)
    return result


def stage_uploads(device: Device, metadata: dict, uploads: list[Upload]) -> None:
    identity = require_success(device.root("id -u"), "root_unavailable")
    if identity.stdout.strip() != "0" or identity.stderr.strip():
        raise TrialError("unexpected_root_identity", identity)
    require_success(device.root(f"test -x {CORE} && test -x {KERNEL_HELPER}"), "helpers_not_deployed")
    stage = metadata["stage"]
    existing = device.root(f"test -e {shlex.quote(stage)} || test -L {shlex.quote(stage)}")
    if existing.code != 1 or existing.stdout.strip() or existing.stderr.strip():
        raise TrialError("stage_not_confirmed_absent", existing)
    require_success(device.adb("shell", f"umask 077; mkdir {shlex.quote(stage)} && chmod 700 {shlex.quote(stage)}"), "stage_creation_failed")
    for upload in uploads:
        # A changed local source cannot silently replace the reviewed input.
        if hashlib.sha256(read_regular(upload.local, 1_048_576, upload.name.endswith(".conf"))).hexdigest() != upload.digest:
            raise TrialError("upload_source_changed")
        remote = shlex.quote(stage + "/" + upload.name)
        require_success(device.adb("shell", f"set -e; umask 077; set -C; : > {remote}; chmod 600 {remote}"), "private_upload_prepare_failed")
        require_success(device.adb("push", str(upload.local), stage + "/" + upload.name), "upload_failed")
        require_success(device.adb("shell", f"chmod 600 {remote}"), "upload_permission_failed")
        mode = require_success(device.root(f"stat -c '%a' {remote}"), "upload_stat_failed")
        checksum = require_success(device.root("sha256sum " + remote), "upload_hash_failed")
        if mode.stdout.strip() != "600" or checksum.stdout.split()[:1] != [upload.digest]:
            raise TrialError("upload_verification_failed")


def guard_report(result: CommandResult) -> dict:
    invalid = {"guard": "no_valid_response", "adb_exit": result.code, "timed_out": result.timed_out}
    try:
        value = strict_json(result.stdout)
        if value == {"guard": "failed"}:
            return {"guard": "failed", "adb_exit": result.code, "timed_out": result.timed_out}
        booleans = {"script_completed", "saved_configuration_bytes_unchanged", "user_checkpoint_bytes_unchanged", "output_complete", "output_valid"}
        if not isinstance(value, dict) or set(value) != booleans | {"script_exit", "events"}:
            return invalid
        if any(type(value[key]) is not bool for key in booleans) or type(value["script_exit"]) is not int:
            return invalid
        if not isinstance(value["events"], list) or len(value["events"]) > 100:
            return invalid
        for event in value["events"]:
            if not isinstance(event, dict) or set(event) != {"stage", "ok", "code", "detail"}:
                return invalid
            if type(event["ok"]) is not bool or type(event["code"]) is not int:
                return invalid
            if any(not isinstance(event[key], str) or TOKEN.fullmatch(event[key]) is None for key in ("stage", "detail")):
                return invalid
        return {**value, "adb_exit": result.code, "timed_out": result.timed_out}
    except (ValueError, TypeError):
        return invalid


def run_guard(device: Device, metadata: dict, run: Path) -> dict:
    command = "CLASSPATH=" + shlex.quote(metadata["stage"] + "/guard.dex")
    command += " app_process /system/bin " + GUARD_CLASS + " " + shlex.quote(metadata["stage"] + "/run.sh")
    # Exceed the guard's 120s trial + 75s termination grace and capture joins.
    # Dispatch once; a host timeout is not proof of remote cancellation.
    result = device.root(command, timeout=225)
    private_write(run / "guard-stdout.private.txt", result.stdout[:LIMIT])
    private_write(run / "guard-stderr.private.txt", result.stderr[:LIMIT])
    report = guard_report(result)
    report["stdout_bytes"] = len(result.stdout.encode("utf-8"))
    report["stderr_bytes"] = len(result.stderr.encode("utf-8"))
    report["private_capture_truncated"] = len(result.stdout.encode("utf-8")) > LIMIT or len(result.stderr.encode("utf-8")) > LIMIT
    save_json(run / "guard.json", report)
    return report


def sanitized_evidence(filename: str, text: str, owned_index: int | None):
    """Return only known structural fields; never publish free-form native logs."""
    if filename == "owned-ifindex":
        if not re.fullmatch(r"[1-9][0-9]*\n?", text):
            raise ValueError("invalid_identity")
        return {"ifindex": int(text)}
    if filename == "owned-process":
        if not re.fullmatch(r"[1-9][0-9]* [1-9][0-9]*\n?", text):
            raise ValueError("invalid_process")
        pid, start = map(int, text.split())
        return {"pid": pid, "start_time_ticks": start}
    if filename.startswith("kernel"):
        value = strict_json(text)
        allowed = {"schema_version", "read_only", "operation", "executor_uid", "status", "ifindex", "wiphy", "iftype_enum", "mld_addr_present", "interface_mac_present", "mlo_links_attribute_present", "top_level_channel", "links", "attributes", "nested_index", "link_id", "link_mac_present", "frequency_mhz", "channel_width_enum", "center_frequency1_mhz", "center_frequency2_mhz", "id", "length", "errno"}
        def numeric_tree(item, key=None):
            if isinstance(item, dict):
                if not set(item) <= allowed:
                    raise ValueError("unexpected_kernel_fields")
                return {name: numeric_tree(child, name) for name, child in item.items()}
            if isinstance(item, list):
                return [numeric_tree(child) for child in item]
            if item is None or type(item) in (bool, int):
                return item
            if (key, item) in {("operation", "get_interface"), ("status", "observed")}:
                return item
            raise ValueError("unexpected_kernel_value")
        safe = numeric_tree(value)
        if not isinstance(safe, dict) or owned_index is None or safe.get("ifindex") != owned_index or safe.get("executor_uid") != 0:
            raise ValueError("kernel_identity_not_confirmed")
        return safe
    if filename == "interfaces-before.out":
        names = text.splitlines()
        if any(re.fullmatch(r"[A-Za-z0-9_.-]{1,15}", name) is None for name in names):
            raise ValueError("invalid_interface_list")
        return {"record_count": len(names), "interfaces": names}
    if filename in {"ping.out", "add.out", "enable.out", "add-b.out", "enable-b.out"}:
        return {"reply": text.strip() if text.strip() in {"PONG", "OK", "FAIL"} else "unexpected_reply"}
    if filename == "poll-safe.out":
        lines = text.splitlines()
        if not 1 <= len(lines) <= 15:
            raise ValueError("invalid_poll_sample_count")
        samples = []
        pattern = r"([1-9]|1[0-5]) (ENABLED|DISABLED|HT_SCAN|UNINITIALIZED|DFS|ACS|COUNTRY_UPDATE)"
        for expected_attempt, line in enumerate(lines, start=1):
            match = re.fullmatch(pattern, line)
            if match is None:
                raise ValueError("invalid_poll_sample")
            attempt = int(match.group(1))
            if attempt != expected_attempt:
                raise ValueError("invalid_poll_sequence")
            samples.append({"attempt": attempt, "state": match.group(2)})
        return {"samples": samples}
    if filename.startswith("status"):
        fields = []
        pattern = r"(?:state=(?:ENABLED|DISABLED|HT_SCAN|UNINITIALIZED|DFS|ACS|COUNTRY_UPDATE|INTERFACE_DISABLED)|(?:freq|channel|secondary_channel|vht_oper_chwidth|vht_oper_centr_freq_seg0_idx|he_oper_chwidth|eht_oper_chwidth|mld_id\[[0-9]+\]|mld_link_id\[[0-9]+\])=-?[0-9]+)"
        for line in text.splitlines():
            if re.fullmatch(pattern, line):
                fields.append(line)
        return {"fields": fields, "discarded_line_count": len(text.splitlines()) - len(fields)}
    if filename == "logcat-safe.out":
        allowed = {"driver_link_add_failed", "driver_initialization_failed", "driver_mode_rejected", "driver_channel_rejected", "driver_beacon_rejected", "driver_frequency_rejected", "operation_not_supported", "invalid_argument", "unknown_configuration_item", "configuration_parse_failed", "ap_enabled_event", "ap_disabled_event", "initialization_transition", "interface_disabled_event", "mld_not_supported", "aidl_initialization_failed", "permission_denied", "selinux_denial"}
        return {"classifications": sorted(set(text.splitlines()) & allowed)}
    # Raw startup/tool errors and iw output are not safe merely because they were
    # saved under an evidence filename. Keep only fixed classifications/counts.
    return {"output_nonempty": bool(text), "line_count": len(text.splitlines()),
            "operation_not_supported": "Operation not supported" in text,
            "invalid_argument": "Invalid argument" in text}


def collect_evidence(device: Device, metadata: dict, run: Path) -> list[dict]:
    manifest = []
    owned_index = None
    for filename in EVIDENCE_FILES:
        remote = shlex.quote(metadata["stage"] + "/" + filename)
        command = f"if [ ! -e {remote} ] && [ ! -L {remote} ]; then exit 44; fi; test -f {remote} && test ! -L {remote} || exit 45; head -c {LIMIT + 1} {remote}"
        result = device.root(command)
        absent = result.code == 44 and not result.stdout and not result.stderr and not result.timed_out
        entry = {"file": filename, "adb_exit": result.code, "status": "absent" if absent else "error"}
        if result.stderr:
            private_write(run / "evidence" / (filename + ".stderr.private.txt"), result.stderr[:LIMIT])
        if result.code == 0 and not result.stderr and len(result.stdout.encode("utf-8")) <= LIMIT:
            try:
                safe = sanitized_evidence(filename, result.stdout, owned_index)
                save_json(run / "evidence" / (filename + ".json"), safe)
                entry["status"] = "present"
                if filename == "owned-ifindex":
                    owned_index = safe["ifindex"]
            except (ValueError, TypeError):
                entry["status"] = "invalid"
        elif result.code == 0:
            entry["status"] = "oversized_or_diagnostic_output"
        manifest.append(entry)
    save_json(run / "evidence-manifest.json", manifest)
    return manifest


def final_state(device: Device, metadata: dict, run: Path) -> dict:
    result = {"verified": False}
    try:
        status_result = require_success(device.root(CORE + " status --json"), "final_status_failed")
        links_result = require_success(device.root(CORE + " links --json"), "final_links_failed")
        if status_result.stderr or links_result.stderr:
            raise TrialError("final_snapshot_has_diagnostics", status_result if status_result.stderr else links_result)
        status = strict_json(status_result.stdout)
        links = strict_json(links_result.stdout)
        if not isinstance(status, dict) or type(status.get("is_running")) is not bool or not isinstance(links, dict):
            raise TrialError("invalid_final_status")
        pids = device.root("pidof hostapd")
        device_path = shlex.quote("/sys/class/net/" + metadata["interface"])
        netdev = device.root(f"test -e {device_path} || test -L {device_path}")
        no_daemon = pids.code == 1 and not pids.stdout.strip() and not pids.stderr.strip()
        no_netdev = netdev.code == 1 and not netdev.stdout.strip() and not netdev.stderr.strip()
        no_ap = (
            links.get("state") == "no_ap"
            and type(links.get("ap_interface_count")) is int
            and links["ap_interface_count"] == 0
            and links.get("interfaces") == []
            and type(links.get("executor_uid")) is int
            and links["executor_uid"] == 0
            and links.get("checks") == [
                {"source": "identity", "status": "ok"},
                {"source": "iw_dev", "status": "ok"},
            ]
        )
        result = {"verified": status["is_running"] is False and no_ap and no_daemon and no_netdev,
                  "system_hotspot_running": status["is_running"], "ap_snapshot_confirmed_empty": no_ap,
                  "hostapd_confirmed_absent": no_daemon, "experiment_netdev_confirmed_absent": no_netdev,
                  "pid_query_exit": pids.code, "netdev_query_exit": netdev.code}
    except (TrialError, OSError, ValueError, TypeError) as failure:
        result["error"] = failure.label if isinstance(failure, TrialError) else "invalid_final_response"
        if isinstance(failure, TrialError) and failure.result:
            private_write(run / "final-error-stderr.private.txt", failure.result.stderr[:LIMIT])
    save_json(run / "after.json", result)
    return result


def guard_succeeded(report: dict) -> bool:
    required = ("script_completed", "saved_configuration_bytes_unchanged",
                "user_checkpoint_bytes_unchanged", "output_complete", "output_valid")
    return (
        all(report.get(key) is True for key in required)
        and report.get("script_exit") == 0
        and report.get("adb_exit") == 0
        and report.get("timed_out") is False
        and report.get("private_capture_truncated") is False
    )


def main(argv=None) -> int:
    device = Device(parse_arguments(argv).serial)
    run = None
    metadata = None
    report = {}
    failure_label = None
    manifest = []
    try:
        metadata = validate_metadata(strict_json(read_regular(BASE / "current-session.json", 8192).decode("utf-8")))
        uploads = prepare_uploads(metadata)
        run = create_run_directory(metadata)
        save_json(run / "session.json", {key: value for key, value in metadata.items() if key != "local"})
        save_json(run / "uploads.json", [{"name": item.name, "sha256": item.digest} for item in uploads])
        stage_uploads(device, metadata, uploads)
        report = run_guard(device, metadata, run)
    except (TrialError, OSError, ValueError, UnicodeError) as failure:
        failure_label = failure.label if isinstance(failure, TrialError) else "local_or_transport_failure"
        if run is not None and isinstance(failure, TrialError) and failure.result:
            private_write(run / "runner-error-stdout.private.txt", failure.result.stdout[:LIMIT])
            private_write(run / "runner-error-stderr.private.txt", failure.result.stderr[:LIMIT])
    if run is None:
        print(json.dumps({"status": "failed", "reason": failure_label or "preparation_failed"}))
        return 1
    # These are observations only. Even after timeout, never retry the guard or
    # remove/stop anything whose ownership and completion are now uncertain.
    try:
        manifest = collect_evidence(device, metadata, run)
    except (OSError, TrialError):
        failure_label = failure_label or "evidence_collection_failed"
    after = final_state(device, metadata, run)
    complete = all(entry["status"] in {"present", "absent"} for entry in manifest) and len(manifest) == len(EVIDENCE_FILES)
    success = failure_label is None and guard_succeeded(report) and after["verified"] and complete
    summary = {"session_id": metadata["id"], "status": "completed" if success else "failed",
               "reason": failure_label, "guard_success": guard_succeeded(report),
               "final_baseline_verified": after["verified"], "evidence_collection_complete": complete,
               "evidence_directory": str(run), "automatic_retry": False, "automatic_cleanup": False}
    save_json(run / "summary.json", summary)
    print(json.dumps(summary), flush=True)
    return 0 if success else 1


if __name__ == "__main__":
    raise SystemExit(main())
