"""Run one fixed PHY120 Root SCC trial, then separately verify restoration.

This research runner is deliberately tied to one observed INI and QCA module.
Importing it never contacts a device. Raw evidence stays under output/private.
"""

import argparse
from dataclasses import dataclass
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import re
import shlex
import subprocess
import sys
import uuid


DEFAULT_REPO = Path("/home/btmy520/RustroverProjects/wifi7hotspot")
BASE = Path(__file__).resolve().parent
TARGET = "/mnt/vendor/persist/wlan/WCNSS_qcom_cfg.ini"
MODULE_PATH = "/vendor_dlkm/lib/modules/qca_cld3_kiwi_v2.ko"
ORIGINAL = "015879dc234594e7c2ea2cb8ec7fa58e2f1cdd909dc8c2b651414fd10e67e4d7"
MODULE = "e600a28ee8c4f5e3dd50b33237c278f776cce3d7d2cb4a58dde0e570f8825185"
READER_DIRECTORY = Path("tools/research/phy120-mlo/policy-reader")
READER_BINARY = Path("target/aarch64-unknown-linux-musl/release/hu-root-policy-read")
TRACE_FILES = ("trace.txt", "trace-stats.txt", "trace-capture-status")
TRACE_EVENTS = ("context_create", "cfg_parse", "psoc_open")
LOSS_NAMES = ("overrun", "commit overrun", "dropped events")
JOURNAL_LABELS = ("baseline-reload", "candidate-runtime", "restored")
JOURNAL_ACTIONS = (
    "unload_intent", "unloaded", "loaded", "readback",
    "enable_command_failed", "wait_enabled_failed", "enable_retry",
)
AP_FILES = (
    "ap-result.json",
    "dual-a-status.txt", "dual-b-status.txt", "dual-iw-before.txt",
    "mld-a-status.txt", "mld-b-status.txt", "mld-iw-before.txt",
    "patch-a-status.txt", "patch-b-status.txt", "patch-iw-before.txt",
    "patch-add-a.txt", "patch-add-b.txt", "patch-enable-a.txt", "patch-enable-b.txt",
        "patch-daemon.log.stdout", "patch-dmesg.txt", "patch-logcat.txt", "patch-trace.txt", "patch-kprobe.txt", "patch-kprobe.err", "patch-hostapd-wait.txt",
    "patch-daemon.log", "patch-daemon.log.stdout", "patch-dmesg.txt", "patch-logcat.txt", "patch-trace.txt", "patch-kprobe.txt", "patch-kprobe.err", "patch-hostapd-wait.txt",
    "patch-dmesg.txt", "patch-logcat.txt", "patch-trace.txt", "patch-kprobe.txt", "patch-kprobe.err", "patch-hostapd-wait.txt", "patch-trace.txt",
)
COMMON_FILES = (
    "baseline.json", "mounted.json", "candidate-runtime.json", "restored.json",
    "baseline-wifi.txt", "wifi-status.txt", "baseline-iw.txt", "mount-id",
    "disable.stdout", "enable.stdout",
)


class TrialError(RuntimeError):
    """A fixed public reason, without raw device output or private paths."""


@dataclass(frozen=True)
class Trigger:
    template: str
    files: tuple
    remote_seconds: int
    recovery_seconds: int
    host_seconds: int


TRIGGERS = {
    "toggle": Trigger(
        "toggle.sh",
        COMMON_FILES + TRACE_FILES + ("registered", "disable.stderr", "enable.stderr"),
        90, 90, 210,
    ),
    "reload": Trigger(
        "reload.sh",
        COMMON_FILES + AP_FILES + (
            "baseline-reload.json", "before-reload-iw.txt", "after-reload-iw.txt",
            "final-iw.txt", "rmmod.txt", "insmod.txt", "reload-journal",
            "failed-enable.txt", "failed-wifi-status.txt",
        ),
        1800, 180, 2100,
    ),
}


def candidate(original):
    """Change exactly the existing pre-END gWlanMccToSccSwitchMode 3 to 0."""
    if hashlib.sha256(original).hexdigest() != ORIGINAL:
        raise ValueError("source_identity_changed")
    matches = list(re.finditer(rb"(?m)^gWlanMccToSccSwitchMode\s*=\s*3\r?$", original))
    end = list(re.finditer(rb"(?m)^END\s*$", original))
    if len(matches) != 1 or len(end) != 1 or matches[0].start() >= end[0].start():
        raise ValueError("ambiguous_ini")
    offset = matches[0].start() + matches[0].group(0).rfind(b"3")
    result = original[:offset] + b"0" + original[offset + 1:]
    difference_count = sum(left != right for left, right in zip(result, original))
    if len(result) != len(original) or difference_count != 1:
        raise ValueError("candidate_must_change_exactly_one_byte")
    return result


def trace_quality(trace_text, stats_text, capture_ok, source_status):
    """Report counts only for retrieved, complete, lossless per-CPU captures."""
    losses = [
        int(value)
        for value in re.findall(
            r"^(?:overrun|commit overrun|dropped events):\s*(\d+)\s*$",
            stats_text, re.M,
        )
    ]
    cpu_blocks = re.split(r"(?m)^entries:", stats_text)[1:]
    stats_complete = bool(cpu_blocks)
    for block in cpu_blocks:
        for name in LOSS_NAMES:
            values = re.findall(r"(?m)^" + name + r":\s*(\d+)\s*$", block)
            if len(values) != 1:
                stats_complete = False
    stats_complete = stats_complete and len(losses) == 3 * len(cpu_blocks)
    files_retrieved = all(capture_ok.get(name, False) for name in TRACE_FILES)
    quality_ok = (
        files_retrieved
        and source_status.strip() == "captured"
        and stats_complete
        and all(value == 0 for value in losses)
    )
    counts = None
    if quality_ok:
        counts = {
            name: len(re.findall(r"\b" + name + r":", trace_text))
            for name in TRACE_EVENTS
        }
    return counts, losses, quality_ok


def checked_digest(raw, expected):
    """Accept only a sha256sum record with the fixed expected digest."""
    fields = raw.split()
    if len(fields) < 2 or fields[0] != expected.encode("ascii"):
        raise TrialError("device_hash_verification_failed")


def create_output(output):
    """Require a new directory; never reuse a previous trial's evidence."""
    output = Path(output)
    if output.exists() or output.is_symlink() or not output.parent.is_dir():
        raise TrialError("output_must_be_a_new_directory_with_existing_parent")
    try:
        output.mkdir(mode=0o700)
        (output / "private").mkdir(mode=0o700)
        (output / "checks").mkdir(mode=0o700)
    except OSError:
        raise TrialError("output_directory_could_not_be_created") from None
    return output


def load_collector(repo):
    """Reuse the reviewed Root ownership, ELF and numeric JSON contracts."""
    path = repo / READER_DIRECTORY / "collect_policy_config.py"
    spec = importlib.util.spec_from_file_location("sbs_policy_collector", path)
    if spec is None or spec.loader is None:
        raise TrialError("policy_collector_unavailable")
    collector = importlib.util.module_from_spec(spec)
    try:
        spec.loader.exec_module(collector)
    except (OSError, ImportError):
        raise TrialError("policy_collector_unavailable") from None
    return collector


def write_json(path, value):
    path.write_text(json.dumps(value, indent=2) + "\n", encoding="utf-8")


class RootClient:
    """Bound ADB calls, saving all raw command responses only in private/."""

    def __init__(self, serial, private):
        self.serial = serial
        self.private = private
        self.command_number = 0

    def run(self, script, payload=None, timeout=25, check=True):
        self.command_number += 1
        stem = self.private / f"command-{self.command_number:04d}"
        command = ["adb", "-s", self.serial, "shell", "-T", "su -c " + shlex.quote(script)]
        try:
            result = subprocess.run(
                command, input=payload, capture_output=True, timeout=timeout,
                check=False,
            )
        except subprocess.TimeoutExpired as error:
            result = subprocess.CompletedProcess(
                command, None, error.stdout or b"", error.stderr or b"",
            )
        except OSError:
            raise TrialError("device_command_could_not_start") from None
        stem.with_suffix(".stdout").write_bytes(result.stdout)
        stem.with_suffix(".stderr").write_bytes(result.stderr)
        write_json(stem.with_suffix(".json"), {"returncode": result.returncode})
        if check and result.returncode != 0:
            raise TrialError("device_command_failed_or_timed_out")
        return result


def reader_observations(collector, files, capture_ok):
    """One invalid sample must not prevent collection of later recovery data."""
    observations = {}
    invalid = []
    states = {}
    for name, raw in files.items():
        if not name.endswith(".json"):
            continue
        if not capture_ok.get(name, False):
            states[name] = "missing"
            continue
        try:
            observations[name] = collector.validate_reader_json(raw)
        except collector.CollectionError:
            invalid.append(name)
            states[name] = "invalid"
        else:
            states[name] = "valid"
    return observations, invalid, states


def journal_observation(raw, retrieved):
    """Never publish arbitrary text from the device's reload journal."""
    if not retrieved:
        return [], "missing"
    try:
        lines = raw.decode("ascii").splitlines()
    except UnicodeError:
        return [], "invalid"
    allowed = {f"{label} {action}" for label in JOURNAL_LABELS for action in JOURNAL_ACTIONS}
    if any(line not in allowed for line in lines):
        return [], "invalid"
    return lines, "valid"


def cleanup_observation(raw, retrieved):
    if not retrieved:
        return "missing"
    value = raw.strip()
    if value in (b"restored", b"incomplete"):
        return value.decode("ascii")
    return "invalid"


def render_script(trigger, stage, group, changed_digest):
    script = (BASE / trigger.template).read_bytes()
    values = {
        b"@STAGE@": stage.encode("ascii"),
        b"@GROUP@": group.encode("ascii"),
        b"@ORIGINAL@": ORIGINAL.encode("ascii"),
        b"@CANDIDATE@": changed_digest.encode("ascii"),
    }
    for marker, value in values.items():
        script = script.replace(marker, value)
    result = subprocess.run(["/bin/sh", "-n"], input=script, capture_output=True, check=False)
    if result.returncode != 0:
        raise TrialError("device_script_syntax_rejected")
    return script


def collect_artifacts(client, owned, stage, names, private):
    files = {}
    capture_ok = {}
    for name in ("cleanup-state",) + names:
        try:
            result = client.run(owned + f"cat {stage}/{name}", check=False)
            raw = result.stdout
            retrieved = result.returncode == 0
        except TrialError:
            raw = b""
            retrieved = False
        files[name] = raw
        capture_ok[name] = retrieved
        (private / name).write_bytes(raw)
    return files, capture_ok


def build_observation_report(collector, files, capture_ok, trigger_name):
    observations, invalid, states = reader_observations(collector, files, capture_ok)
    report = {
        "cleanup_state": cleanup_observation(
            files["cleanup-state"], capture_ok["cleanup-state"],
        ),
        "observations": observations,
        "invalid_observations": invalid,
        "observation_states": states,
        "capture_ok": capture_ok,
    }
    if trigger_name == "toggle":
        counts, losses, quality_ok = trace_quality(
            files["trace.txt"].decode("utf-8", errors="replace"),
            files["trace-stats.txt"].decode("utf-8", errors="replace"),
            capture_ok,
            files["trace-capture-status"].decode("utf-8", errors="replace"),
        )
        report.update({
            "lifecycle_counts": counts,
            "trace_loss_counters": losses,
            "trace_quality_ok": quality_ok,
        })
    else:
        journal, state = journal_observation(
            files["reload-journal"], capture_ok["reload-journal"],
        )
        report["reload_journal"] = journal
        report["reload_journal_state"] = state
    return report


def remove_restored_stage(client, owned, stage, names, report):
    """Never remove a failed or unknown restoration; use only exact filenames."""
    if report["cleanup_state"] != "restored":
        raise TrialError("retain_stage_for_recovery")
    restored = report["observations"].get("restored.json")
    if restored is None or restored["gWlanMccToSccSwitchMode"] != {"state": "observed", "value": 3} or restored["enable_sbs"] != {"state": "observed", "value": 0}:
        raise TrialError("retain_stage_until_restored_readback_is_valid")
    original = client.run("sha256sum " + TARGET)
    checked_digest(original.stdout, ORIGINAL)
    known = names + (
        "reader", "candidate.ini", "trial.sh", "ap_5g8.sh", "dual_ap_5g.sh", "mld_dual_5g.sh",
        "cleanup-state", "post-toggle.json", "ap-private.stderr", "ap-daemon.log",
        "dual-private.stderr", "dual-daemon.log", "mld-private.stderr", "mld-daemon.log",
        "patch-private.stderr", "patch-daemon.log", "patch-add-a.txt", "patch-add-b.txt", "patch-enable-a.txt", "patch-enable-b.txt",
        "patch-daemon.log.stdout", "patch-dmesg.txt", "patch-logcat.txt", "patch-trace.txt", "patch-kprobe.txt", "patch-kprobe.err", "patch-hostapd-wait.txt",
        "restored.failed-wifi-status.txt", "baseline-reload.failed-wifi-status.txt",
        "candidate-runtime.failed-wifi-status.txt",
    )
    paths = " ".join(stage + "/" + name for name in dict.fromkeys(known))
    # Unexpected entries survive, and their directory keeps its owner marker.
    remaining_check = f'''for item in {stage}/* {stage}/.[!.]* {stage}/..?*; do
    [ -e "$item" ] || [ -L "$item" ] || continue
    case "$item" in {stage}/owner) ;; *) exit 48 ;; esac
done
'''
    client.run(
        owned + f"rm -f -- {paths}\n" + remaining_check
        + f"rm -- {stage}/owner\nrmdir -- {stage}"
    )
    client.run(f"test ! -e {stage} && test ! -L {stage}")
    report["stage_removed"] = True


def prepare_stage(client, collector, private, trigger, reader):
    preflight = collector.parent_checks() + "sha256sum " + MODULE_PATH
    checked_digest(client.run(preflight).stdout, MODULE)
    original = client.run("cat " + TARGET).stdout
    changed = candidate(original)
    changed_digest = hashlib.sha256(changed).hexdigest()
    (private / "original.ini").write_bytes(original)
    (private / "candidate.ini").write_bytes(changed)
    token = uuid.uuid4().hex
    stage = "/data/adb/hu-scc-" + token
    group = "hu_scc_" + token[:12]
    write_json(private / "session.json", {
        "stage": stage,
        "group": group,
        "original_sha256": ORIGINAL,
        "key": "gWlanMccToSccSwitchMode",
        "candidate_sha256": changed_digest,
    })
    script = render_script(trigger, stage, group, changed_digest)
    create = collector.parent_checks() + (
        f"umask 077\nmkdir -m 700 {stage}\nprintf %s {token} > {stage}/owner\n"
    )
    client.run(create)
    owned = collector.ownership_checks(stage, token)
    ap_script = (BASE / "ap_5g8.sh").read_bytes()
    dual_script = (BASE / "dual_ap_5g.sh").read_bytes()
    mld_script = (BASE / "mld_dual_5g.sh").read_bytes()
    patch_script = (BASE / "mld_patch_5g.sh").read_bytes()
    attach_script = (BASE / "mld_attach_5g.sh").read_bytes()
    for name, data in (("reader", reader), ("candidate.ini", changed), ("trial.sh", script),
                       ("ap_5g8.sh", ap_script), ("dual_ap_5g.sh", dual_script),
                       ("mld_dual_5g.sh", mld_script), ("mld_patch_5g.sh", patch_script),
                       ("mld_attach_5g.sh", attach_script)):
        deploy = owned + (
            f"test ! -e {stage}/{name} && test ! -L {stage}/{name}\n"
            f"set -C\ncat > {stage}/{name}\nchmod 500 {stage}/{name}\n"
            f"sha256sum {stage}/{name}\n"
        )
        checked_digest(client.run(deploy, payload=data).stdout, hashlib.sha256(data).hexdigest())
    return stage, owned, changed_digest


def trial_evidence_complete(report):
    required = ("baseline.json", "mounted.json", "candidate-runtime.json", "restored.json")
    if report["trigger"] == "reload":
        required += ("baseline-reload.json",)
        auxiliary_ok = report["reload_journal_state"] == "valid"
    else:
        auxiliary_ok = report["trace_quality_ok"]
    states = report["observation_states"]
    return auxiliary_ok and all(states.get(name) == "valid" for name in required)


def run_trial(serial, trigger_name, repo, output):
    if not re.fullmatch(r"[A-Za-z0-9._:-]{1,128}", serial):
        raise TrialError("invalid_serial")
    if trigger_name not in TRIGGERS:
        raise TrialError("invalid_trigger")
    collector = load_collector(Path(repo))
    try:
        reader = collector.read_reader(Path(repo) / READER_DIRECTORY / READER_BINARY)
    except collector.CollectionError:
        raise TrialError("reader_elf_validation_failed") from None
    os.umask(0o077)
    output = create_output(output)
    private = output / "private"
    report_path = output / "checks" / "trial.json"
    trigger = TRIGGERS[trigger_name]
    report = {
        "schema_version": 1,
        "trigger": trigger_name,
        "key": "gWlanMccToSccSwitchMode",
        "original_sha256": ORIGINAL,
        "module_sha256": MODULE,
        "reader_sha256": hashlib.sha256(reader).hexdigest(),
        "single_changed_byte": False,
        "trial_exit": None,
        "cleanup_state": "not_collected",
        "stage_removed": False,
        "trial_succeeded": False,
        "errors": [],
    }
    client = RootClient(serial, private)
    try:
        stage, owned, changed_digest = prepare_stage(client, collector, private, trigger, reader)
        report["single_changed_byte"] = True
        report["candidate_sha256"] = changed_digest
        execute = owned + (
            "/system/bin/toybox timeout -s TERM "
            f"-k {trigger.recovery_seconds} {trigger.remote_seconds} "
            f"/system/bin/sh {stage}/trial.sh"
        )
        try:
            result = client.run(execute, timeout=trigger.host_seconds, check=False)
            report["trial_exit"] = result.returncode
        except TrialError as error:
            report["errors"].append(str(error))
        files, capture_ok = collect_artifacts(client, owned, stage, trigger.files, private)
        report.update(build_observation_report(collector, files, capture_ok, trigger_name))
        write_json(report_path, report)
        remove_restored_stage(client, owned, stage, trigger.files, report)
        if report["trial_exit"] != 0:
            report["errors"].append("trial_failed_despite_verified_restoration")
        elif not trial_evidence_complete(report):
            report["errors"].append("trial_evidence_incomplete_or_invalid")
        else:
            report["trial_succeeded"] = True
    except (TrialError, ValueError) as error:
        report["errors"].append(str(error))
    write_json(report_path, report)
    return report


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True)
    parser.add_argument("--trigger", choices=TRIGGERS, required=True)
    parser.add_argument("--repo", type=Path, default=DEFAULT_REPO)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args(argv)
    try:
        report = run_trial(args.serial, args.trigger, args.repo, args.output)
    except TrialError as error:
        print(str(error), file=sys.stderr)
        return 1
    print(json.dumps(report, indent=2))
    return 0 if report["trial_succeeded"] else 1


if __name__ == "__main__":
    raise SystemExit(main())
