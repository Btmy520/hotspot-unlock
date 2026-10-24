"""Mock-only deployment and schema checks. No ADB or real process can run."""
import hashlib
import json
from pathlib import Path
import shlex
import stat
import struct
import subprocess
import tempfile
import types
import unittest
from unittest.mock import patch

import collect_policy_config as collector


def valid_reader_result():
    return {
        "schema_version": 1, "executor_uid": 0, "source": "loaded_cfg_store",
        "gWlanMccToSccSwitchMode": {"state": "observed", "value": 3},
        "enable_sbs": {"state": "observed", "value": 0},
        "effective_policy_observed": False, "firmware_sbs_bit_observed": False,
        "activation_supported": False,
    }


class FakeDevice:
    def __init__(self):
        self.calls = []
        self.fail = None
        self.timeout = None
        self.return_override = {}
        self.exclusive_create = True
        self.result = valid_reader_result()
        self.binary = None
        self.created = False
        self.cleaned = False

    def __call__(self, args, **kwargs):
        assert args[:6] == ["adb", "-s", "test-usb", "shell", "-T", args[5]]
        assert args[5].startswith("su -c ")
        assert kwargs["timeout"] <= 30
        assert kwargs["stderr"] == subprocess.DEVNULL
        script = shlex.split(args[5])[2]
        if "preflight-ok" in script:
            stage, output = "preflight", b"preflight-ok\n"
        elif "mkdir -m 700" in script:
            stage = "create"
            output = b"created\n" if self.exclusive_create else b"not-created\n"
        elif "cat >" in script:
            stage, output = "deploy", b"deployed\n"
        elif "chmod 500" in script:
            stage, output = "verify", b"hash-ok\n"
        elif "timeout -s KILL" in script:
            stage, output = "execute", json.dumps(self.result).encode()
        elif "cleanup-ok" in script:
            stage, output = "cleanup", b"cleanup-ok\n"
        else:
            raise AssertionError("unexpected remote operation")
        self.calls.append((stage, script, kwargs.get("input")))
        if self.timeout == stage:
            raise subprocess.TimeoutExpired(args, 25, output=b"private-timeout-output")
        if self.fail == stage:
            return types.SimpleNamespace(returncode=1, stdout=b"private-error-stdout")
        if stage == "create" and self.exclusive_create:
            self.created = True
        if stage == "deploy":
            self.binary = kwargs["input"]
        if stage == "cleanup":
            self.cleaned = True
        return types.SimpleNamespace(returncode=0, stdout=self.return_override.get(stage, output))


class CollectorTests(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory()
        self.addCleanup(self.temporary.cleanup)
        self.base = Path(self.temporary.name)
        self.reader = self.base / "reader"
        binary = bytearray(64)
        binary[:7] = b"\x7fELF\x02\x01\x01"
        struct.pack_into("<HH", binary, 16, 3, 183)
        self.binary = bytes(binary)
        self.reader.write_bytes(self.binary)
        self.output = self.base / "result.json"
        self.device = FakeDevice()
        self.mock = patch.object(collector.subprocess, "run", side_effect=self.device).start()
        self.addCleanup(patch.stopall)

    def collect(self):
        return collector.collect("test-usb", self.reader, self.output)

    def test_success_uses_root_stdin_and_only_owned_cleanup(self):
        result = self.collect()
        self.assertEqual([row[0] for row in self.device.calls],
                         ["preflight", "create", "deploy", "verify", "execute", "cleanup"])
        self.assertEqual(self.device.binary, self.binary)
        self.assertEqual(result["reader_sha256"], hashlib.sha256(self.binary).hexdigest())
        self.assertTrue(result["cleanup_verified"])
        self.assertEqual(result["reader"], valid_reader_result())
        self.assertEqual(json.loads(self.output.read_text()), result)
        self.assertEqual(stat.S_IMODE(self.output.stat().st_mode), 0o600)
        commands = "\n".join(row[1] for row in self.device.calls)
        self.assertNotIn("rm -rf", commands)
        self.assertNotIn("/data/local/tmp", commands)
        self.assertNotIn("adb push", commands)
        cleanup = self.device.calls[-1][1]
        self.assertIn("/owner", cleanup)
        self.assertIn("rmdir -- /data/adb/hu-policy-", cleanup)
        self.assertNotIn("private", self.output.read_text())

    def test_invalid_local_inputs_do_not_contact_device(self):
        for case in ("wrong-elf", "symlink", "existing-output", "bad-serial"):
            with self.subTest(case=case):
                self.reader.unlink(missing_ok=True)
                self.output.unlink(missing_ok=True)
                self.reader.write_bytes(self.binary)
                serial = "test-usb"
                if case == "wrong-elf":
                    self.reader.write_bytes(b"bad")
                elif case == "symlink":
                    other = self.base / "other"
                    other.write_bytes(self.binary)
                    self.reader.unlink()
                    self.reader.symlink_to(other)
                elif case == "existing-output":
                    self.output.write_text("do not replace")
                else:
                    serial = "bad;command"
                with self.assertRaises(collector.CollectionError):
                    collector.collect(serial, self.reader, self.output)
                self.assertEqual(self.device.calls, [])
                if case == "existing-output":
                    self.assertEqual(self.output.read_text(), "do not replace")

    def test_root_parent_or_module_gate_failure_has_zero_device_writes(self):
        self.device.fail = "preflight"
        with self.assertRaisesRegex(collector.CollectionError, "device operation rejected"):
            self.collect()
        self.assertEqual([c[0] for c in self.device.calls], ["preflight"])
        self.assertNotIn("mkdir", self.device.calls[0][1])
        self.assertIn(collector.MODULE_SHA256, self.device.calls[0][1])
        self.assertFalse(self.output.exists())

    def test_exact_parent_chain_and_symlink_rejection_are_fixed(self):
        script = collector.parent_checks()
        self.assertIn("'1000:1000:771'|'0:0:755'", script)
        self.assertIn("'0:0:700'", script)
        for path in ("/", "/data", "/data/adb"):
            self.assertIn("[ ! -L " + path + " ]", script)
        self.assertNotIn("2000", script)

    def test_preexisting_uuid_directory_is_never_cleaned(self):
        self.device.exclusive_create = False
        with self.assertRaisesRegex(collector.CollectionError, "exclusively"):
            self.collect()
        self.assertEqual([c[0] for c in self.device.calls], ["preflight", "create"])
        self.assertFalse(self.device.cleaned)

    def test_hash_mismatch_prevents_execution_but_cleans(self):
        self.device.fail = "verify"
        with self.assertRaises(collector.CollectionError):
            self.collect()
        self.assertNotIn("execute", [c[0] for c in self.device.calls])
        self.assertTrue(self.device.cleaned)
        self.assertFalse(self.output.exists())

    def test_execution_failure_is_sanitized_and_still_cleans(self):
        self.device.fail = "execute"
        with self.assertRaises(collector.CollectionError) as caught:
            self.collect()
        self.assertNotIn("private", str(caught.exception))
        self.assertTrue(self.device.cleaned)
        self.assertFalse(self.output.exists())

    def test_execute_timeout_is_sanitized_and_cleanup_runs(self):
        self.device.timeout = "execute"
        with self.assertRaisesRegex(collector.CollectionError, "timed out") as caught:
            self.collect()
        self.assertNotIn("private", str(caught.exception))
        self.assertTrue(self.device.cleaned)
        self.assertFalse(self.output.exists())

    def test_create_timeout_attempts_token_bound_cleanup(self):
        self.device.timeout = "create"
        with self.assertRaisesRegex(collector.CollectionError, "timed out"):
            self.collect()
        self.assertEqual(self.device.calls[-1][0], "cleanup")
        self.assertIn("$(cat /data/adb/hu-policy-", self.device.calls[-1][1])

    def test_cleanup_failure_never_publishes_success(self):
        self.device.fail = "cleanup"
        with self.assertRaisesRegex(collector.CollectionError, "cleanup could not be verified"):
            self.collect()
        self.assertFalse(self.output.exists())

    def test_unexpected_fields_do_not_leak_and_cleanup_still_runs(self):
        self.device.result["ssid"] = "private-network-name"
        with self.assertRaises(collector.CollectionError) as caught:
            self.collect()
        self.assertNotIn("private", str(caught.exception))
        self.assertTrue(self.device.cleaned)
        self.assertFalse(self.output.exists())

    def test_not_observed_and_invalid_are_explicit_null(self):
        for state in ("not_observed", "invalid"):
            result = valid_reader_result()
            result["enable_sbs"] = {"state": state, "value": None}
            self.assertEqual(collector.validate_reader_json(json.dumps(result).encode()), result)

    def test_schema_rejects_wrong_root_scope_duplicates_and_bad_values(self):
        cases = [
            {"executor_uid": 2000}, {"schema_version": True}, {"source": "file"},
            {"activation_supported": True}, {"effective_policy_observed": 0},
            {"gWlanMccToSccSwitchMode": {"state": "observed", "value": 7}},
            {"gWlanMccToSccSwitchMode": {"state": "observed", "value": -1}},
            {"enable_sbs": {"state": "observed", "value": True}},
            {"enable_sbs": {"state": "not_observed", "value": 0}},
            {"enable_sbs": {"state": "missing", "value": None}},
            {"enable_sbs": {"state": "observed", "value": 0, "raw": "secret"}},
        ]
        for change in cases:
            with self.subTest(change=change):
                with self.assertRaises(collector.CollectionError):
                    collector.validate_reader_json(json.dumps(valid_reader_result() | change).encode())
        for raw in (b'{"schema_version":1,"schema_version":1}', b"private malformed", b"x"*16385):
            with self.assertRaises(collector.CollectionError):
                collector.validate_reader_json(raw)


if __name__ == "__main__":
    unittest.main()
