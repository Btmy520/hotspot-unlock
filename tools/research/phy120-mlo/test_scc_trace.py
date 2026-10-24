"""Synthetic SCC cases and source-bound probes; no device operations are run."""
import json
import unittest
from unittest.mock import patch

import kernel_trace as trace
import test_kernel_trace as baseline

FakeDevice = baseline.FakeDevice
SERIAL = baseline.SERIAL
owner_state = baseline.owner_state


def row(event, fields):
    return "hostapd-42 [003] .... 21.000001: " + event + ": (0xffff800012345678) " + fields


class SccTraceTests(unittest.TestCase):
    setUp = baseline.TraceTests.setUp
    def test_synthetic_denial_and_override_preserve_numeric_evidence(self):
        rows = [
            row("sap_mcc_service", "requested_freq=5745 peer_freq=5180 supported=0"),
            row("sap_scc_service", "requested_freq=5745 peer_freq=5180 supported=1"),
            row("sap_same_mac", "requested_freq=5745 peer_freq=5180 same_mac=1 dbs_capable=1"),
            row("scc_decision", "vdev=3 requested_freq=5745 mcc_allowed=0 peer_vdev=2 peer_freq=5180"),
            row("scc_override", "vdev=3 override_freq=5180 peer_vdev=2"),
            row("sbs_config", "config_byte=4"),
            row("sbs_fw_service", "supported=1"),
            row("sbs_ret", "supported=0"),
            row("start_ret", "result=0"),
        ]
        result = trace.parse_trace("\n".join(rows), trace.SCC_PROBES)
        self.assertEqual(result["unparsed_line_count"], 0)
        self.assertEqual(len(result["events"]), 9)
        self.assertEqual(result["events"][3]["mcc_allowed"], 0)
        self.assertEqual(result["events"][4]["override_freq"], 5180)
        self.assertEqual(result["events"][7]["supported"], 0)
        self.assertNotIn("ffff8000", json.dumps(result))
        self.assertNotIn("hostapd", json.dumps(result))

    def test_scc_event_specific_schema_is_strict(self):
        for event, fields in [
            ("sap_mcc_service", "requested_freq=5745 peer_freq=5180 supported=2"),
            ("sap_scc_service", "requested_freq=5745 peer_freq=5180 supported=-1"),
            ("sbs_ret", "supported=0xff"),
            ("sbs_config", "config_byte=256"),
            ("scc_override", "vdev=256 override_freq=5180 peer_vdev=2"),
            ("scc_override", "vdev=3 override_freq=4294967296 peer_vdev=2"),
            ("scc_override", "vdev=3 override_freq=(fault) peer_vdev=2"),
            ("scc_override", "vdev=3 override_freq=5180"),
            ("scc_override", "vdev=3 override_freq=5180 peer_vdev=2 pointer=0xffff800000000000"),
            ("sbs_ret", "supported=0 requested_freq=5180"),
        ]:
            with self.subTest(event=event, fields=fields):
                self.assertEqual(trace.parse_trace(row(event, fields), trace.SCC_PROBES),
                                 {"events": [], "unparsed_line_count": 1})
        with self.assertRaisesRegex(ValueError, "duplicate trace field"):
            trace.parse_trace(row("sbs_ret", "supported=0 supported=1"))

    def test_only_registered_profile_events_are_accepted(self):
        result = trace.parse_trace(row("start_entry", "requested_link=0"), trace.SCC_PROBES)
        self.assertEqual(result, {"events": [], "unparsed_line_count": 1})
        with self.assertRaisesRegex(ValueError, "invalid event identity"):
            trace.parse_trace("", ["arbitrary_address"])

    def test_scc_lifecycle_preserves_scope_and_cleans_all_nine_sites(self):
        device = FakeDevice(active=False)
        device.trace_text = row("scc_override", "vdev=3 override_freq=5180 peer_vdev=2")
        with patch.object(trace, "checked", side_effect=device):
            prepared = trace.prepare(SERIAL, self.path, "scc")
            self.assertEqual(prepared["profile"], "scc")
            self.assertEqual(prepared["registered"], list(trace.SCC_PROBES))
            result = trace.capture(SERIAL, self.path)
            self.assertEqual(result["events"][0]["override_freq"], 5180)
            cleaned = trace.cleanup(SERIAL, self.path)
        self.assertTrue(cleaned["cleaned"])
        self.assertTrue(cleaned["global_tracing_unchanged"])
        self.assertFalse(device.events)
        self.assertFalse(device.instance)
        self.assertEqual(sum(" >> " + trace.TRACE + "/kprobe_events" in c and c.startswith("printf ")
                             for c in device.calls), 9)

    def test_profile_mismatch_and_unknown_profile_fail_before_commands(self):
        for state in (owner_state() | {"profile": "scc"},
                      owner_state() | {"profile": "arbitrary"},
                      owner_state() | {"registered": ["scc_override"]}):
            trace.save(self.path, state)
            with patch.object(trace, "checked") as device:
                with self.assertRaises(ValueError):
                    trace.cleanup(SERIAL, self.path)
                device.assert_not_called()
        with patch.object(trace, "checked") as device:
            with self.assertRaisesRegex(ValueError, "invalid trace profile"):
                trace.prepare(SERIAL, self.path, "arbitrary")
            device.assert_not_called()

    def test_scc_partial_registration_failure_is_recoverable(self):
        device = FakeDevice(active=False)
        device.fail_once = ":policy_mgr_allow_sap_go_concurrency+0x154"
        with patch.object(trace, "checked", side_effect=device):
            with self.assertRaisesRegex(RuntimeError, "simulated device failure"):
                trace.prepare(SERIAL, self.path, "scc")
        state = trace.load(self.path, SERIAL)
        self.assertEqual(state["profile"], "scc")
        self.assertTrue(state["cleaned"])
        self.assertFalse(device.events)
        self.assertFalse(device.instance)

    def test_legacy_field_from_another_schema_still_rejected(self):
        self.assertEqual(trace.parse_trace(row("start_entry", "requested_link=0 vdev=2")),
                         {"events": [], "unparsed_line_count": 1})


if __name__ == "__main__":
    unittest.main()
