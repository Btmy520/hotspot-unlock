"""Host-only tests: no ADB, target execution, radio changes or real trace writes."""
import json
import re
import stat
import subprocess
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import device_io
import kernel_trace as trace

BASE = Path(__file__).resolve().parent
SERIAL = "test-usb-device"
GROUP = "hu_mlo_012345abcdef"


def owner_state():
    return {
        "version": trace.STATE_VERSION,
        "device_serial": SERIAL,
        "module_sha256": dict(trace.MODULE_IDENTITIES),
        "module_build_ids": dict(trace.MODULE_BUILD_IDS),
        "group": GROUP,
        "registered": list(trace.PROBES),
        "instance_created": True,
        "global_tracing_before": "0",
        "ready": True,
    }


class FakeDevice:
    """Model only the narrow tracefs operations under test, never execute shell."""
    def __init__(self, active=True):
        self.calls = []
        self.group = GROUP
        self.instance = active
        self.events = set(trace.PROBES) if active else set()
        self.fail_once = None
        self.fail_always = None
        self.hash_override = None
        self.build_override = None
        self.trace_text = ""
        self.other_event = "r16:another_session/start_ret driver:fn result=$retval:s32\n"

    def __call__(self, serial, command):
        assert serial == SERIAL
        self.calls.append(command)
        if self.fail_once and self.fail_once in command:
            self.fail_once = None
            raise RuntimeError("simulated device failure")
        if self.fail_always and self.fail_always in command:
            raise RuntimeError("simulated device failure")
        if command.startswith("sha256sum "):
            module = command.rsplit("/", 1)[1][:-3]
            return (self.hash_override or trace.MODULE_IDENTITIES[module]) + "  module.ko\n"
        if command.startswith("od -An -tx1 -v "):
            module = command.split("/sys/module/", 1)[1].split("/", 1)[0]
            note = "040000001400000003000000474e5500" + trace.MODULE_BUILD_IDS[module]
            return self.build_override or " ".join(note[i:i+2] for i in range(0, len(note), 2))
        if command == f"cat {trace.TRACE}/tracing_on":
            return "0\n"
        if command.startswith("mkdir "):
            self.group = command.rsplit("/", 1)[1]
            self.instance = True
            return ""
        if "|| rmdir " in command:
            self.instance = False
            return ""
        if command.startswith("if grep -qE "):
            pattern = command.split("'", 2)[1]
            name = pattern.split("/", 1)[1].split(" ", 1)[0]
            canonical = f"r16:{self.group}/{name} " if name == "start_ret" else f"p:{self.group}/{name} "
            if re.search(pattern, canonical):
                self.events.discard(name)
            # Removal must be restricted to the exact persisted owner identity.
            assert f"-:{self.group}/{name}" in command
            assert "another_session" not in command
            return ""
        if command == f"cat {trace.TRACE}/kprobe_events":
            return self.other_event + "".join(f"p:{self.group}/{name} driver:fn\n" for name in sorted(self.events))
        if command.startswith("if test -d "):
            return "1" if self.instance else "0"
        if command.startswith("head -c "):
            return self.trace_text
        if " >> " + trace.TRACE + "/kprobe_events" in command:
            name = re.search(r"[pr]:hu_mlo_[0-9a-f]{12}/(\w+)", command)[1]
            self.events.add(name)
            return ""
        if command.startswith("printf ") or command.startswith("test ! -d "):
            assert "> " + trace.TRACE + "/tracing_on" not in command
            return ""
        raise AssertionError("unexpected fake command")


class TraceTests(unittest.TestCase):
    def setUp(self):
        # Even an accidentally unmocked device_io path cannot execute ADB.
        self.no_process = patch.object(device_io.subprocess, "run", side_effect=AssertionError("process launch forbidden"))
        self.no_process.start()
        self.addCleanup(self.no_process.stop)
        self.temporary = tempfile.TemporaryDirectory()
        self.addCleanup(self.temporary.cleanup)
        self.path = Path(self.temporary.name) / "trace.json"

    def test_real_observation_values_round_trip_without_pointer_export(self):
        expected = json.loads((BASE / "fixtures/trace-first-events.json").read_text())["events"]
        # These rows reconstruct kernel formatting around the actual saved numeric
        # observations. Raw kernel trace text was intentionally not persisted.
        rows = ["# tracer: nop"]
        for event in expected:
            fields = " ".join(f"{key}={value}" for key, value in event.items() if key in trace.FIELDS)
            rows.append(f" hostapd-{event['pid']} [004] .... {event['boot_seconds']:.6f}: "
                        f"{event['event']}: (0xffff800012345678) {fields}")
        result = trace.parse_trace("\n".join(rows))
        self.assertEqual(result, {"events": expected, "unparsed_line_count": 0})
        output = json.dumps(result)
        self.assertNotIn("ffff8000", output)
        self.assertNotIn("hostapd", output)
        self.assertEqual(result["events"][-1]["result"], -114)

    def test_unknown_fields_cannot_escape_allowlist(self):
        text = "hostapd-12 [000] .... 20.000001: start_ctx: (private) vdev=2 sap_link=0 requested_link=0x1 pointer=0xffff800012345678 ssid=private-name"
        result = trace.parse_trace(text)
        self.assertEqual(result["events"][0]["requested_link"], 1)
        self.assertEqual(set(result["events"][0]), {"pid", "boot_seconds", "event", "vdev", "sap_link", "requested_link"})
        self.assertNotIn("private", json.dumps(result))

    def test_fault_trailing_junk_and_out_of_type_range_are_rejected(self):
        for value in ("(fault)", "1oops", "-1", "4294967296", "0xffff800012345678"):
            with self.subTest(value=value):
                text = f"hostapd-12 [000] .... 20.000001: start_entry: (x) requested_link={value}"
                self.assertEqual(trace.parse_trace(text), {"events": [], "unparsed_line_count": 1})

    def test_duplicate_field_is_not_silently_reassigned(self):
        with self.assertRaisesRegex(ValueError, "duplicate trace field"):
            trace.parse_trace("hostapd-12 [000] .... 20.000001: start_entry: requested_link=0 requested_link=1")

    def test_wrong_device_group_or_event_never_operates(self):
        variants = [dict(device_serial="other-device"), dict(group="../../other"),
                    dict(registered=["start_ret; dangerous"]), dict(registered=["start_ret", "start_ret"]),
                    dict(instance_created="true"), dict(module_sha256={}), dict(module_build_ids={})]
        for changes in variants:
            with self.subTest(changes=changes):
                trace.save(self.path, owner_state() | changes)
                for operation in (trace.capture, trace.cleanup):
                    with patch.object(trace, "checked") as call:
                        with self.assertRaises(ValueError):
                            operation(SERIAL, self.path)
                        call.assert_not_called()

    def test_historical_unbound_state_never_operates(self):
        state = owner_state()
        del state["version"]
        trace.save(self.path, state)
        with patch.object(trace, "checked") as call:
            with self.assertRaisesRegex(ValueError, "unsupported trace state"):
                trace.cleanup(SERIAL, self.path)
            call.assert_not_called()

    def test_r16_cleanup_removes_owned_events_and_preserves_others(self):
        trace.save(self.path, owner_state())
        device = FakeDevice()
        with patch.object(trace, "checked", side_effect=device):
            result = trace.cleanup(SERIAL, self.path)
        self.assertTrue(result["cleaned"])
        self.assertTrue(result["global_tracing_unchanged"])
        self.assertFalse(device.instance)
        self.assertFalse(device.events)
        self.assertIn("another_session", device.other_event)
        self.assertTrue(any("^[pr][0-9]*:" in command and "/start_ret " in command for command in device.calls))

    def test_cleanup_continues_after_a_failed_step(self):
        trace.save(self.path, owner_state())
        device = FakeDevice()
        device.fail_once = "/events/" + GROUP + "/enable"
        with patch.object(trace, "checked", side_effect=device):
            result = trace.cleanup(SERIAL, self.path)
        self.assertTrue(result["cleaned"])
        self.assertIn("disable-events", result["cleanup_failed_steps"])
        self.assertFalse(device.events)

    def test_cleanup_requires_absence_readback_and_retains_identity(self):
        trace.save(self.path, owner_state())
        device = FakeDevice()
        device.fail_always = "/start_ret "
        with patch.object(trace, "checked", side_effect=device):
            with self.assertRaisesRegex(RuntimeError, "cleanup incomplete"):
                trace.cleanup(SERIAL, self.path)
        state = json.loads(self.path.read_text())
        self.assertFalse(state["cleaned"])
        self.assertEqual(state["device_serial"], SERIAL)
        self.assertEqual(state["group"], GROUP)
        self.assertEqual(device.events, {"start_ret"})

    def test_prepare_binds_disk_and_loaded_module_before_any_mutation(self):
        for kind in ("hash_override", "build_override"):
            with self.subTest(kind=kind):
                device = FakeDevice(active=False)
                setattr(device, kind, "wrong-identity")
                with patch.object(trace, "checked", side_effect=device):
                    with self.assertRaisesRegex(ValueError, "module identity changed"):
                        trace.prepare(SERIAL, self.path)
                self.assertFalse(device.instance)
                self.assertFalse(self.path.exists())
                self.assertTrue(all(command.startswith(("sha256sum ", "od ")) for command in device.calls))

    def test_complete_lifecycle_is_scoped_and_uses_private_output(self):
        device = FakeDevice(active=False)
        device.trace_text = "hostapd-12 [000] .... 20.000001: start_ret: (redacted) result=-114"
        with patch.object(trace, "checked", side_effect=device):
            prepared = trace.prepare(SERIAL, self.path)
            self.assertTrue(prepared["ready"])
            self.assertEqual(prepared["module_build_ids"], trace.MODULE_BUILD_IDS)
            captured = trace.capture(SERIAL, self.path)
            self.assertEqual(captured["events"][0]["result"], -114)
            cleaned = trace.cleanup(SERIAL, self.path)
        self.assertTrue(cleaned["cleaned"])
        self.assertFalse(device.instance)
        self.assertFalse(device.events)
        output_path = self.path.with_name("trace-events.json")
        self.assertEqual(stat.S_IMODE(output_path.stat().st_mode), 0o600)
        self.assertFalse(any("> " + trace.TRACE + "/tracing_on" in command for command in device.calls))

    def test_prepare_failure_cleans_even_when_post_mkdir_save_failed(self):
        device = FakeDevice(active=False)
        original_save = trace.save
        count = 0

        def intermittent_save(path, value):
            nonlocal count
            count += 1
            if count == 2:
                raise OSError("simulated failed owner-state publication")
            original_save(path, value)

        with patch.object(trace, "checked", side_effect=device), patch.object(trace, "save", side_effect=intermittent_save):
            with self.assertRaisesRegex(OSError, "failed owner-state"):
                trace.prepare(SERIAL, self.path)
        self.assertFalse(device.instance)
        self.assertTrue(json.loads(self.path.read_text())["cleaned"])

    def test_capture_failure_cleans_probes_before_raising(self):
        trace.save(self.path, owner_state())
        device = FakeDevice()
        device.trace_text = "hostapd-12 [000] .... 20.000001: start_entry: requested_link=0 requested_link=1"
        with patch.object(trace, "checked", side_effect=device):
            with self.assertRaisesRegex(ValueError, "duplicate trace field"):
                trace.capture(SERIAL, self.path)
        self.assertFalse(device.events)
        self.assertFalse(device.instance)
        self.assertFalse(self.path.with_name("trace-events.json").exists())

    def test_owner_state_atomic_private_write(self):
        trace.save(self.path, owner_state())
        self.assertEqual(stat.S_IMODE(self.path.stat().st_mode), 0o600)
        old = self.path.read_text()
        with patch.object(trace.os, "replace", side_effect=OSError("simulated replace failure")):
            with self.assertRaises(OSError):
                trace.save(self.path, owner_state() | {"ready": False})
        self.assertEqual(self.path.read_text(), old)
        self.assertEqual(list(self.path.parent.iterdir()), [self.path])

    def test_device_errors_do_not_publish_stderr_or_command(self):
        result = subprocess.CompletedProcess([], 1, stdout="", stderr="private 0xffff800012345678")
        with patch.object(device_io, "root", return_value=result):
            with self.assertRaises(RuntimeError) as raised:
                device_io.checked(SERIAL, "sensitive-command")
        self.assertEqual(str(raised.exception), "device command failed (exit 1)")
        with patch.object(device_io.subprocess, "run", side_effect=subprocess.TimeoutExpired("sensitive-command", 20, stderr="private")):
            with self.assertRaises(TimeoutError) as raised:
                device_io.root(SERIAL, "sensitive-command")
        self.assertEqual(str(raised.exception), "device command timed out")
        self.assertTrue(raised.exception.__suppress_context__)


if __name__ == "__main__":
    unittest.main()
