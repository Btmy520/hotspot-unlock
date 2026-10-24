"""Host-only tests: every subprocess is blocked; no ADB or experiment runs."""

from contextlib import redirect_stdout
from copy import deepcopy
from io import StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
from unittest import TestCase, main
from unittest.mock import Mock, patch
import json

import run_two_ap as runner


class FakeDevice:
    def __init__(self, responses):
        self.responses = iter(responses)
        self.commands = []

    def root(self, command):
        self.commands.append(command)
        response = next(self.responses)
        if isinstance(response, Exception):
            raise response
        return response


def response(code=0, stdout="", stderr="", timed_out=False):
    return runner.shared.CommandResult(code, stdout, stderr, timed_out)


class TwoApTests(TestCase):
    def setUp(self):
        temporary = TemporaryDirectory(prefix="hu-two-ap-test-")
        self.addCleanup(temporary.cleanup)
        self.base = Path(temporary.name)
        blocker = patch.object(runner.shared.subprocess, "run", side_effect=AssertionError("No subprocess permitted"))
        blocker.start()
        self.addCleanup(blocker.stop)
        base_patch = patch.object(runner, "BASE", self.base)
        base_patch.start()
        self.addCleanup(base_patch.stop)

    def metadata(self):
        identity = "00000000-0000-4000-8000-000000000001"
        return {
            "id": identity, "scope": "independent_dual_5g_ap_control",
            "stage": "/data/local/tmp/hu-mlo-" + identity,
            "session": "/data/vendor/wifi/hostapd/hu-mlo-" + identity,
            "local": str(self.base / "sessions" / identity),
            "interface_a": "hu_a12345678", "interface_b": "hu_b12345678",
            "channel_a": 36, "channel_b": 149, "width": 20,
        }

    @staticmethod
    def guard_success():
        return {"script_completed": True, "saved_configuration_bytes_unchanged": True,
                "user_checkpoint_bytes_unchanged": True, "output_complete": True,
                "output_valid": True, "script_exit": 0, "adb_exit": 0,
                "timed_out": False, "private_capture_truncated": False}

    @staticmethod
    def good_values():
        values = {"owned-ifindex-a": {"ifindex": 41}, "owned-ifindex-b": {"ifindex": 42}}
        for side, index, frequency in (("a", 41, 5180), ("b", 42, 5745)):
            for sample in (1, 2):
                values[f"status-{side}-{sample}-safe.out"] = {"fields": ["state=ENABLED", f"freq={frequency}"]}
                values[f"kernel-{side}-{sample}-safe.out"] = {
                    "status": "observed", "operation": "get_interface", "executor_uid": 0,
                    "ifindex": index, "iftype_enum": 3,
                    "top_level_channel": {"frequency_mhz": frequency, "channel_width_enum": 1,
                                          "center_frequency1_mhz": frequency, "center_frequency2_mhz": 0},
                }
        return values

    @staticmethod
    def manifest():
        return [{"file": name, "status": "present"} for name in runner.evidence_names()]

    def prepare_local(self):
        metadata = self.metadata()
        directory = Path(metadata["local"])
        directory.mkdir(parents=True, mode=0o700)
        script = "#!/system/bin/sh\n" + "\n".join(
            f"{variable}='{metadata[key]}'" for variable, key in
            (("STAGE", "stage"), ("SESSION", "session"), ("IFACE_A", "interface_a"), ("IFACE_B", "interface_b"))) + "\n"
        for name, content in (("run.sh", script), ("ap-a.conf", "private-test-a"), ("ap-b.conf", "private-test-b")):
            path = directory / name
            path.write_text(content)
            path.chmod(0o600)
        guard = self.base / "guard.dex"
        guard.write_bytes(b"mock guard input")
        guard.chmod(0o600)
        (self.base / "current-session.json").write_text(json.dumps(metadata))
        return metadata, guard

    def dispatch(self, *, report=None, collection=None, collection_error=None,
                 final=None, dispatch_error=None):
        _, guard = self.prepare_local()
        capture = StringIO()
        collect_mock = Mock(return_value=collection or (self.manifest(), self.good_values()), side_effect=collection_error)
        guard_mock = Mock(return_value=report if report is not None else self.guard_success(), side_effect=dispatch_error)
        final_mock = Mock(return_value={"verified": True}, side_effect=final)
        with patch.object(runner.shared, "stage_uploads") as uploads, \
             patch.object(runner.shared, "run_guard", guard_mock), \
             patch.object(runner, "collect", collect_mock), \
             patch.object(runner.shared, "final_state", final_mock), redirect_stdout(capture):
            code = runner.main(["--serial", "TESTUSB123", "--guard-dex", str(guard)])
        return code, json.loads(capture.getvalue()), uploads, guard_mock, final_mock

    def test_metadata_rejects_extra_private_fields_and_path_escape(self):
        valid = self.metadata()
        self.assertEqual(runner.validate_metadata(valid, self.base), valid)
        for key, value in (("password", "must-not-escape"), ("width_mhz", 20),
                           ("stage", "/data/local/tmp/hu-two-ap-" + valid["id"]),
                           ("local", str(self.base / "sessions" / ".." / valid["id"])),
                           ("interface_b", valid["interface_a"]), ("width", True)):
            with self.subTest(field=key), self.assertRaises(ValueError):
                runner.validate_metadata(dict(valid, **{key: value}), self.base)
        (self.base / "current-session.json").write_text(json.dumps(dict(valid, password="must-not-escape")))
        capture = StringIO()
        with patch.object(runner.shared, "stage_uploads") as upload, redirect_stdout(capture):
            code = runner.main(["--serial", "TESTUSB123", "--guard-dex", str(self.base / "unused.dex")])
        self.assertEqual(code, 1)
        upload.assert_not_called()
        self.assertNotIn("must-not-escape", capture.getvalue())

    def test_uploads_require_private_configs_and_one_script_identity(self):
        metadata, guard = self.prepare_local()
        uploads = runner.uploads_for(metadata, guard)
        self.assertEqual([item.name for item in uploads], ["run.sh", "ap-a.conf", "ap-b.conf", "guard.dex"])
        directory = Path(metadata["local"])
        configuration = directory / "ap-b.conf"
        configuration.chmod(0o644)
        with self.assertRaises(runner.shared.TrialError):
            runner.uploads_for(metadata, guard)
        configuration.chmod(0o600)
        with (directory / "run.sh").open("a") as stream:
            stream.write("IFACE_B=unreviewed\n")
        with self.assertRaisesRegex(ValueError, "script_identity_mismatch"):
            runner.uploads_for(metadata, guard)

    def test_run_directory_reuse_refuses_overwrite(self):
        metadata = self.metadata()
        run = runner.create_run(metadata)
        saved = (run / "session.json").read_bytes()
        with self.assertRaises(FileExistsError):
            runner.create_run(metadata)
        self.assertEqual((run / "session.json").read_bytes(), saved)

    def test_absent_evidence_never_uses_legacy_values(self):
        metadata = self.metadata()
        run = runner.create_run(metadata)
        legacy = self.base / "checks" / "kernel-b-2-safe.out"
        legacy.write_text(json.dumps(self.good_values()))
        device = FakeDevice([response(44) for _ in runner.evidence_names()])
        manifest, values = runner.collect(device, metadata, run)
        self.assertTrue(all(item["status"] == "absent" for item in manifest))
        self.assertEqual(values, {})
        self.assertFalse(runner.assess(values)["independent_dual_ap_observed"])
        self.assertTrue(all(metadata["stage"] in command for command in device.commands))

    def test_collection_keeps_errors_symlinks_and_timeouts_invalid(self):
        metadata = self.metadata()
        run = runner.create_run(metadata)
        responses = [OSError("mock transport"), response(45), response(44, timed_out=True)]
        responses.extend(response(44) for _ in runner.evidence_names()[3:])
        device = FakeDevice(responses)
        manifest, _ = runner.collect(device, metadata, run)
        self.assertEqual([item["status"] for item in manifest[:3]], ["invalid"] * 3)
        self.assertEqual(len(device.commands), len(runner.evidence_names()))

    def test_collection_rejects_kernel_evidence_for_other_interface(self):
        metadata = self.metadata()
        run = runner.create_run(metadata)
        wrong = self.good_values()["kernel-b-1-safe.out"]
        replies = []
        for name in runner.evidence_names():
            if name == "owned-ifindex-a":
                replies.append(response(stdout="41\n"))
            elif name == "owned-ifindex-b":
                replies.append(response(stdout="42\n"))
            elif name == "kernel-a-1-safe.out":
                replies.append(response(stdout=json.dumps(wrong)))
            else:
                replies.append(response(44))
        manifest, values = runner.collect(FakeDevice(replies), metadata, run)
        self.assertEqual(next(item["status"] for item in manifest if item["file"] == "kernel-a-1-safe.out"), "invalid")
        self.assertNotIn("kernel-a-1-safe.out", values)

    def test_assessment_requires_every_native_and_kernel_sample(self):
        values = self.good_values()
        self.assertTrue(runner.assess(values)["independent_dual_ap_observed"])
        for missing in values:
            with self.subTest(missing=missing):
                changed = deepcopy(values)
                del changed[missing]
                self.assertFalse(runner.assess(changed)["independent_dual_ap_observed"])
        for malformed in (None, [], {"kernel-a-1-safe.out": {"top_level_channel": None}}):
            self.assertFalse(runner.assess(malformed)["independent_dual_ap_observed"])

    def test_diagnostic_snapshots_are_collected_but_cannot_establish_success(self):
        metadata = self.metadata()
        run = runner.create_run(metadata)
        reference = self.good_values()
        replies = []
        diagnostics = []
        for name in runner.evidence_names():
            if name.startswith("owned-ifindex-"):
                replies.append(response(stdout=str(reference[name]["ifindex"]) + "\n"))
            elif name == "logcat-safe.out":
                replies.append(response(stdout="permission_denied\nselinux_denial\nprivate-example\n"))
            elif "-initial-" in name or "-failure-" in name:
                diagnostics.append(name)
                side = name.split("-")[1]
                if name.startswith("status-"):
                    fields = reference[f"status-{side}-1-safe.out"]["fields"]
                    replies.append(response(stdout="\n".join(fields) + "\n"))
                else:
                    replies.append(response(stdout=json.dumps(reference[f"kernel-{side}-1-safe.out"])))
            else:
                replies.append(response(44))
        manifest, values = runner.collect(FakeDevice(replies), metadata, run)
        self.assertEqual(len(diagnostics), 8)
        self.assertTrue(all(name in values for name in diagnostics))
        self.assertTrue(all(item["status"] == "present" for item in manifest if item["file"] in diagnostics))
        self.assertFalse(runner.assess(values)["independent_dual_ap_observed"])
        self.assertEqual(values["logcat-safe.out"]["classifications"], ["permission_denied", "selinux_denial"])
        self.assertNotIn("private-example", json.dumps(values))

    def test_assessment_independently_binds_identity_type_and_channel(self):
        for key, value in (("ifindex", 42), ("executor_uid", False), ("iftype_enum", 2), ("operation", "other")):
            with self.subTest(field=key):
                changed = self.good_values()
                changed["kernel-a-1-safe.out"][key] = value
                self.assertFalse(runner.assess(changed)["independent_dual_ap_observed"])
        for key, value in (("frequency_mhz", 5745), ("channel_width_enum", True),
                           ("center_frequency1_mhz", 5210), ("center_frequency2_mhz", 5775)):
            changed = self.good_values()
            changed["kernel-a-1-safe.out"]["top_level_channel"][key] = value
            self.assertFalse(runner.assess(changed)["independent_dual_ap_observed"])

    def test_conflicting_native_fields_and_duplicate_indices_fail(self):
        for field in ("state=DISABLED", "state=ENABLED", "freq=5745", "freq=5180"):
            changed = self.good_values()
            changed["status-a-1-safe.out"]["fields"].append(field)
            self.assertFalse(runner.assess(changed)["independent_dual_ap_observed"])
        changed = self.good_values()
        changed["owned-ifindex-b"]["ifindex"] = 41
        self.assertFalse(runner.assess(changed)["independent_dual_ap_observed"])

    def test_timeout_dispatches_once_and_still_checks_both_baselines(self):
        report = dict(self.guard_success(), timed_out=True, adb_exit=-1)
        code, result, uploads, guard, final = self.dispatch(report=report)
        self.assertEqual(code, 1)
        uploads.assert_called_once()
        guard.assert_called_once()
        self.assertEqual(final.call_count, 2)
        self.assertFalse(result["automatic_retry"])
        self.assertFalse(result["automatic_cleanup"])

    def test_collection_exception_cannot_skip_final_baselines(self):
        code, result, _, guard, final = self.dispatch(collection_error=RuntimeError("mock unexpected collection failure"))
        self.assertEqual(code, 1)
        self.assertEqual(result["failure"], "evidence_collection_failed")
        self.assertFalse(result["evidence_collection_complete"])
        guard.assert_called_once()
        self.assertEqual(final.call_count, 2)

    def test_first_final_failure_does_not_skip_second_interface(self):
        code, result, _, _, final = self.dispatch(final=[OSError("mock first failure"), {"verified": True}])
        self.assertEqual(code, 1)
        self.assertEqual(final.call_count, 2)
        self.assertFalse(result["final_baseline_verified"])

    def test_dispatch_error_still_collects_and_checks_final_state(self):
        code, result, _, guard, final = self.dispatch(dispatch_error=runner.shared.TrialError("mock_guard_failure"))
        self.assertEqual(code, 1)
        self.assertEqual(result["failure"], "upload_or_dispatch_failed")
        guard.assert_called_once()
        self.assertEqual(final.call_count, 2)

    def test_complete_control_never_claims_mlo_or_hbs(self):
        code, result, _, _, final = self.dispatch()
        self.assertEqual(code, 0)
        self.assertEqual(final.call_count, 2)
        self.assertTrue(result["independent_dual_ap_observed"])
        self.assertEqual(result["client_mlo"], "not_verified")
        self.assertEqual(result["hbs"], "not_verified")
        self.assertNotIn("private-test", json.dumps(result))


if __name__ == "__main__":
    main(verbosity=2)
