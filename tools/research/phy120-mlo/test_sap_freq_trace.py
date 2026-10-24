"""Host-only SAP frequency handoff cases; all device calls are modeled."""
import json
import unittest
from unittest.mock import patch

import kernel_trace as trace
import test_kernel_trace as baseline

FakeDevice = baseline.FakeDevice
SERIAL = baseline.SERIAL


def row(event, fields):
    return "hostapd-42 [003] .... 21.000001: " + event + ": (0xffff800012345678) " + fields


class SapFrequencyTraceTests(unittest.TestCase):
    setUp = baseline.TraceTests.setUp

    def test_later_sap_override_retains_old_and_new_frequencies(self):
        # Synthetic evidence of the candidate path, not an observed device result.
        rows = [
            row("hdd_channel_set", "vdev=3 config_freq=5745 result=0"),
            row("hdd_dfs_done", "vdev=3 config_freq=5745 result=0"),
            row("hdd_ll_override", "vdev=3 old_freq=5745 new_freq=5745"),
            row("hdd_sap_handoff", "vdev=3 config_freq=5745 sap_config_freq=5745"),
            row("sap_fsm_start", "vdev=3 current_freq=5745"),
            row("sap_validate_entry", "vdev=3 current_freq=5745 cc_switch_mode=3"),
            row("policy_scc_mode", "switch_mode=3"),
            row("sap_overlap_done", "vdev=3 current_freq=5745 candidate_freq=5180"),
            row("sap_cc_override", "vdev=3 old_freq=5745 new_freq=5180"),
            row("sap_validate_done", "vdev=3 current_freq=5180 status=0"),
            row("start_ret", "result=0"),
        ]
        result = trace.parse_trace("\n".join(rows), trace.SAP_FREQ_PROBES)
        self.assertEqual(result["unparsed_line_count"], 0)
        self.assertEqual(len(result["events"]), 11)
        self.assertEqual(result["events"][8]["old_freq"], 5745)
        self.assertEqual(result["events"][8]["new_freq"], 5180)
        self.assertNotIn("ffff8000", json.dumps(result))
        self.assertNotIn("hostapd", json.dumps(result))

    def test_sap_fields_are_exact_and_bounded(self):
        cases = [
            ("policy_scc_mode", "switch_mode=256"),
            ("sap_validate_entry", "vdev=3 current_freq=5745 cc_switch_mode=-1"),
            ("sap_overlap_done", "vdev=3 current_freq=5745 candidate_freq=(fault)"),
            ("sap_cc_override", "vdev=256 old_freq=5745 new_freq=5180"),
            ("sap_cc_override", "vdev=3 old_freq=-1 new_freq=5180"),
            ("sap_cc_override", "vdev=3 old_freq=5745 new_freq=4294967296"),
            ("sap_cc_override", "vdev=3 old_freq=5745 new_freq=(fault)"),
            ("sap_cc_override", "vdev=3 old_freq=5745"),
            ("sap_cc_override", "vdev=3 old_freq=5745 new_freq=5180 pointer=0xffff800000000000"),
            ("sap_validate_done", "vdev=3 current_freq=5180 status=-1"),
            ("sap_validate_done", "vdev=3 current_freq=5180 status=4294967296"),
            ("hdd_dfs_done", "vdev=3 config_freq=5745 result=2147483648"),
        ]
        for event, fields in cases:
            with self.subTest(event=event, fields=fields):
                self.assertEqual(trace.parse_trace(row(event, fields), trace.SAP_FREQ_PROBES),
                                 {"events": [], "unparsed_line_count": 1})
        with self.assertRaisesRegex(ValueError, "duplicate trace field"):
            trace.parse_trace(row("sap_fsm_start", "vdev=3 current_freq=5745 current_freq=5180"))

    def test_signed_dfs_return_is_distinct_from_unsigned_qdf_status(self):
        result = trace.parse_trace("\n".join([
            row("hdd_dfs_done", "vdev=3 config_freq=5745 result=-22"),
            row("sap_validate_done", "vdev=3 current_freq=5745 status=5"),
        ]), trace.SAP_FREQ_PROBES)
        self.assertEqual(result["unparsed_line_count"], 0)
        self.assertEqual(result["events"][0]["result"], -22)
        self.assertEqual(result["events"][1]["status"], 5)

    def test_profile_isolation_rejects_unregistered_events(self):
        for event, fields in [
            ("scc_decision", "vdev=3 requested_freq=5745 mcc_allowed=1 peer_vdev=2 peer_freq=5180"),
            ("start_entry", "requested_link=0"),
        ]:
            self.assertEqual(trace.parse_trace(row(event, fields), trace.SAP_FREQ_PROBES),
                             {"events": [], "unparsed_line_count": 1})
        state = baseline.owner_state() | {"profile": "sap_freq", "registered": ["scc_decision"]}
        trace.save(self.path, state)
        with patch.object(trace, "checked") as device:
            with self.assertRaisesRegex(ValueError, "invalid event identity"):
                trace.cleanup(SERIAL, self.path)
            device.assert_not_called()

    def test_profile_lifecycle_registers_and_removes_exact_eleven_sites(self):
        device = FakeDevice(active=False)
        device.trace_text = row("sap_cc_override", "vdev=3 old_freq=5745 new_freq=5180")
        with patch.object(trace, "checked", side_effect=device):
            prepared = trace.prepare(SERIAL, self.path, "sap_freq")
            self.assertEqual(prepared["registered"], list(trace.SAP_FREQ_PROBES))
            self.assertEqual(prepared["profile"], "sap_freq")
            result = trace.capture(SERIAL, self.path)
            self.assertEqual(result["events"][0]["new_freq"], 5180)
            cleaned = trace.cleanup(SERIAL, self.path)
        self.assertTrue(cleaned["cleaned"])
        self.assertTrue(cleaned["global_tracing_unchanged"])
        self.assertFalse(device.events)
        self.assertFalse(device.instance)
        self.assertEqual(sum(" >> " + trace.TRACE + "/kprobe_events" in c and c.startswith("printf ")
                             for c in device.calls), 11)

    def test_partial_registration_failure_cleans_registered_subset(self):
        device = FakeDevice(active=False)
        device.fail_once = ":sap_validate_chan+0x358"
        with patch.object(trace, "checked", side_effect=device):
            with self.assertRaisesRegex(RuntimeError, "simulated device failure"):
                trace.prepare(SERIAL, self.path, "sap_freq")
        state = trace.load(self.path, SERIAL)
        self.assertTrue(state["cleaned"])
        self.assertEqual(state["profile"], "sap_freq")
        self.assertFalse(device.events)
        self.assertFalse(device.instance)

    def test_legacy_and_scc_profiles_are_unchanged(self):
        self.assertEqual(len(trace.PROBES), 5)
        self.assertEqual(len(trace.SCC_PROBES), 9)
        self.assertEqual(trace.PROBE_SETS["mlo"], trace.PROBES)
        self.assertEqual(trace.PROBE_SETS["scc"], trace.SCC_PROBES)
        self.assertEqual(trace.validate_state(baseline.owner_state(), SERIAL)["registered"],
                         list(trace.PROBES))


if __name__ == "__main__":
    unittest.main()
