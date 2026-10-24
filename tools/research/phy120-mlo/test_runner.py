"""Host-only regression checks for the supervised research runner.

Run with ``python3 test_runner.py`` from any directory. No test invokes the
runner's main function, generates a device session, or launches a subprocess.
All filesystem changes are confined to temporary directories.
"""

from contextlib import redirect_stderr
from copy import deepcopy
from io import StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
from types import SimpleNamespace
from unittest import TestCase, main
from unittest.mock import patch
import json
import stat

import run_first_link as runner


SESSION_ID = "00000000-0000-4000-8000-000000000001"


class FakeDevice:
    """Return predetermined results without constructing or invoking ADB."""

    def __init__(self, responses):
        self.responses = iter(responses)
        self.commands = []

    def root(self, command, timeout=20):
        self.commands.append(command)
        return next(self.responses)


def result(code=0, stdout="", stderr="", timed_out=False):
    return runner.CommandResult(code, stdout, stderr, timed_out)


class RunnerTests(TestCase):
    def setUp(self):
        temporary = TemporaryDirectory(prefix="hu-runner-test-")
        self.addCleanup(temporary.cleanup)
        self.base = Path(temporary.name)
        blocker = patch.object(
            runner.subprocess, "run",
            side_effect=AssertionError("Host-only tests must never launch a subprocess"),
        )
        blocker.start()
        self.addCleanup(blocker.stop)

    def metadata(self):
        return {
            "id": SESSION_ID,
            "interface": "hu_mlo123456",
            "stage": "/data/local/tmp/hu-mlo-" + SESSION_ID,
            "session": "/data/vendor/wifi/hostapd/hu-mlo-" + SESSION_ID,
            "local": str(self.base / "sessions" / SESSION_ID),
            "scope": "dual_5g_mld_link_attempt",
            "channel": 36,
            "width_mhz": 80,
            "mld_id": 17,
            "second_channel": 149,
            "second_width_mhz": 20,
        }

    def run_directory(self, name="run"):
        path = self.base / name
        path.mkdir(mode=0o700)
        (path / "evidence").mkdir(mode=0o700)
        return path

    @staticmethod
    def valid_guard():
        return {
            "script_completed": True,
            "saved_configuration_bytes_unchanged": True,
            "user_checkpoint_bytes_unchanged": True,
            "output_complete": True,
            "output_valid": True,
            "script_exit": 0,
            "events": [{"stage": "baseline", "ok": True, "code": 0, "detail": "verified"}],
        }

    @staticmethod
    def kernel(ifindex=41):
        return {
            "schema_version": 1,
            "read_only": True,
            "operation": "get_interface",
            "executor_uid": 0,
            "status": "observed",
            "ifindex": ifindex,
            "links": [{"link_id": 0, "frequency_mhz": 5180}],
        }

    def test_metadata_rejects_path_escape_shape_and_parameter_changes(self):
        valid = self.metadata()
        self.assertEqual(runner.validate_metadata(valid, self.base), valid)
        changes = (
            ("id", "../escape"),
            ("stage", "/data/local/tmp/../escape"),
            ("session", "/data/vendor/wifi/hostapd/elsewhere"),
            ("local", str(self.base / "sessions" / ".." / SESSION_ID)),
            ("interface", "hu_mlo123456;id"),
            ("scope", "unreviewed_scope"),
            ("channel", True),
            ("width_mhz", "80"),
            ("second_channel", 36),
            ("second_width_mhz", 160),
            ("unexpected", "extra"),
        )
        for key, value in changes:
            with self.subTest(field=key, value=value):
                malformed = dict(valid, **{key: value})
                with self.assertRaises(runner.TrialError):
                    runner.validate_metadata(malformed, self.base)
        single = {key: value for key, value in valid.items() if key not in runner.DUAL_KEYS}
        single["scope"] = "single_5g_mld_link_attempt"
        self.assertEqual(runner.validate_metadata(single, self.base), single)
        with self.assertRaises(runner.TrialError):
            runner.validate_metadata([], self.base)

    def test_serial_is_required_and_accepts_only_a_usb_token(self):
        self.assertEqual(runner.parse_arguments(["--serial", "TESTUSB123"]).serial, "TESTUSB123")
        for arguments in ([], ["--serial", "host:5555"], ["--serial", "x;id"],
                          ["--serial", "x y"], ["--serial", "a" * 65]):
            with self.subTest(arguments=arguments), redirect_stderr(StringIO()):
                with self.assertRaises(SystemExit) as failure:
                    runner.parse_arguments(arguments)
                self.assertEqual(failure.exception.code, 2)

    def test_serial_stays_in_its_own_adb_argument(self):
        fake = SimpleNamespace(returncode=0, stdout="observed", stderr="")
        with patch.object(runner.subprocess, "run", return_value=fake) as process:
            observed = runner.Device("TESTUSB123").adb("shell", "id -u")
        self.assertEqual(observed.stdout, "observed")
        self.assertEqual(process.call_args.args[0], ["adb", "-s", "TESTUSB123", "shell", "id -u"])
        self.assertNotIn("shell", process.call_args.kwargs)
        self.assertFalse(process.call_args.kwargs["check"])

    def test_private_writes_are_0600_and_do_not_overwrite_or_follow_symlinks(self):
        destination = self.base / "evidence.json"
        runner.private_write(destination, "original")
        self.assertEqual(stat.S_IMODE(destination.stat().st_mode), 0o600)
        with self.assertRaises(FileExistsError):
            runner.private_write(destination, "replacement")
        alias = self.base / "alias.json"
        alias.symlink_to(destination)
        with self.assertRaises(FileExistsError):
            runner.private_write(alias, "replacement")
        self.assertEqual(destination.read_text(), "original")

    def test_run_directory_is_bound_to_uuid_and_cannot_be_reused(self):
        with patch.object(runner, "BASE", self.base):
            destination = runner.create_run_directory(self.metadata())
            self.assertEqual(destination, self.base / "checks" / "runs" / SESSION_ID)
            self.assertEqual(stat.S_IMODE(destination.stat().st_mode), 0o700)
            with self.assertRaisesRegex(runner.TrialError, "run_already_recorded"):
                runner.create_run_directory(self.metadata())

    def test_guard_failure_and_invalid_response_remain_distinct(self):
        failed = runner.guard_report(result(1, '{"guard":"failed"}'))
        invalid = runner.guard_report(result(1, "unstructured diagnostic"))
        self.assertEqual(failed["guard"], "failed")
        self.assertEqual(invalid["guard"], "no_valid_response")
        valid = runner.guard_report(result(stdout=json.dumps(self.valid_guard())))
        valid["private_capture_truncated"] = False
        self.assertTrue(runner.guard_succeeded(valid))
        for field, value in (("output_valid", False), ("script_exit", 1),
                             ("saved_configuration_bytes_unchanged", False),
                             ("user_checkpoint_bytes_unchanged", False),
                             ("timed_out", True), ("private_capture_truncated", True)):
            with self.subTest(field=field):
                self.assertFalse(runner.guard_succeeded(dict(valid, **{field: value})))
        malformed = self.valid_guard()
        malformed["events"][0]["detail"] = "SSID=private-example"
        self.assertEqual(runner.guard_report(result(stdout=json.dumps(malformed)))["guard"], "no_valid_response")

    def test_kernel_evidence_rejects_an_old_or_unknown_interface_index(self):
        filename = "kernel-dual-safe.out"
        self.assertEqual(runner.sanitized_evidence(filename, json.dumps(self.kernel()), 41)["ifindex"], 41)
        for index in (None, 40):
            with self.subTest(owned_index=index), self.assertRaises(ValueError):
                runner.sanitized_evidence(filename, json.dumps(self.kernel()), index)
        responses = []
        for name in runner.EVIDENCE_FILES:
            if name == "owned-ifindex":
                responses.append(result(stdout="41\n"))
            elif name == filename:
                responses.append(result(stdout=json.dumps(self.kernel(40))))
            else:
                responses.append(result(44))
        directory = self.run_directory()
        manifest = runner.collect_evidence(FakeDevice(responses), self.metadata(), directory)
        entry = next(item for item in manifest if item["file"] == filename)
        self.assertEqual(entry["status"], "invalid")
        self.assertFalse((directory / "evidence" / (filename + ".json")).exists())

    def test_absent_collectors_never_fall_back_to_legacy_files(self):
        legacy = self.base / "checks" / "first-link-kernel-dual-safe.out"
        legacy.parent.mkdir()
        legacy.write_text(json.dumps(self.kernel(40)))
        before = legacy.read_bytes()
        directory = self.run_directory()
        device = FakeDevice([result(44) for _ in runner.EVIDENCE_FILES])
        with patch.object(runner, "BASE", self.base):
            manifest = runner.collect_evidence(device, self.metadata(), directory)
        self.assertEqual(len(manifest), len(runner.EVIDENCE_FILES))
        self.assertTrue(all(item["status"] == "absent" for item in manifest))
        self.assertEqual(list((directory / "evidence").iterdir()), [])
        self.assertEqual(legacy.read_bytes(), before)
        self.assertTrue(all(self.metadata()["stage"] in command for command in device.commands))
        self.assertEqual(json.loads((directory / "evidence-manifest.json").read_text()), manifest)

    def test_final_gate_requires_every_baseline_observation(self):
        status = {"is_running": False, "ssid": "private-example"}
        links = {
            "state": "no_ap", "ap_interface_count": 0, "interfaces": [], "executor_uid": 0,
            "checks": [{"source": "identity", "status": "ok"}, {"source": "iw_dev", "status": "ok"}],
        }
        baseline = [result(stdout=json.dumps(status)), result(stdout=json.dumps(links)), result(1), result(1)]
        variants = [baseline]
        mutations = (
            (0, result(stdout=json.dumps(dict(status, is_running=True)))),
            (0, result(stdout=json.dumps(status), stderr="diagnostic")),
            (1, result(stdout=json.dumps(dict(links, ap_interface_count=False)))),
            (1, result(stdout=json.dumps(dict(links, checks=[])))),
            (1, result(stdout=json.dumps(dict(links, executor_uid=False)))),
            (2, result(0, "123\n")),
            (2, result(1, stderr="permission denied")),
            (3, result(0)),
        )
        for index, replacement in mutations:
            changed = deepcopy(baseline)
            changed[index] = replacement
            variants.append(changed)
        for number, responses in enumerate(variants):
            with self.subTest(variant=number):
                directory = self.run_directory("final-" + str(number))
                after = runner.final_state(FakeDevice(responses), self.metadata(), directory)
                self.assertEqual(after["verified"], number == 0)
                self.assertNotIn("private-example", (directory / "after.json").read_text())

    def test_strict_json_and_sanitization_do_not_export_free_form_secrets(self):
        for text in ('{"key":1,"key":2}', '{"key":NaN}', '{"key":Infinity}'):
            with self.subTest(text=text), self.assertRaises(ValueError):
                runner.strict_json(text)
        secret = "private-example-password"
        startup = runner.sanitized_evidence("start.out", "passphrase=" + secret, None)
        status = runner.sanitized_evidence("status-safe.out", "state=ENABLED\nssid=" + secret, None)
        logs = runner.sanitized_evidence("logcat-safe.out", "ap_enabled_event\n" + secret, None)
        self.assertNotIn(secret, json.dumps([startup, status, logs]))
        self.assertEqual(status["fields"], ["state=ENABLED"])
        self.assertEqual(status["discarded_line_count"], 1)
        self.assertEqual(logs["classifications"], ["ap_enabled_event"])
        with self.assertRaises(ValueError):
            runner.sanitized_evidence("kernel-safe.out", json.dumps(dict(self.kernel(), ssid=secret)), 41)
        polling = "".join(f"{attempt} HT_SCAN\n" for attempt in range(1, 16))
        self.assertEqual(
            runner.sanitized_evidence("poll-safe.out", polling, None),
            {"samples": [{"attempt": attempt, "state": "HT_SCAN"} for attempt in range(1, 16)]},
        )
        self.assertEqual(
            runner.sanitized_evidence("poll-safe.out", "1 HT_SCAN\n2 ENABLED\n", None),
            {"samples": [{"attempt": 1, "state": "HT_SCAN"}, {"attempt": 2, "state": "ENABLED"}]},
        )
        malformed_polls = (
            "", "0 HT_SCAN\n", "16 HT_SCAN\n", "01 HT_SCAN\n", "2 HT_SCAN\n",
            "1 HT_SCAN\n1 HT_SCAN\n", "1 HT_SCAN\n3 HT_SCAN\n", "1 UNKNOWN\n",
            "1 HT_SCAN " + secret, "1 " + secret, "state=HT_SCAN\n", polling + "16 HT_SCAN\n",
        )
        for polling in malformed_polls:
            with self.subTest(polling=polling), self.assertRaises(ValueError):
                runner.sanitized_evidence("poll-safe.out", polling, None)
        directory = self.run_directory("invalid-poll")
        responses = [result(stdout="1 UNKNOWN\n") if name == "poll-safe.out" else result(44)
                     for name in runner.EVIDENCE_FILES]
        manifest = runner.collect_evidence(FakeDevice(responses), self.metadata(), directory)
        entry = next(item for item in manifest if item["file"] == "poll-safe.out")
        self.assertEqual(entry["status"], "invalid")
        self.assertFalse((directory / "evidence" / "poll-safe.out.json").exists())


if __name__ == "__main__":
    main(verbosity=2)
