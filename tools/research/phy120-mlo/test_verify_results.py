"""Regression tests for evidence limits; these never contact an Android device."""

import copy
import json
from pathlib import Path
import tempfile
import unittest

from verify_results import assess_case, kernel_snapshot, parse_status, read_case


FIXTURES = Path(__file__).resolve().parent / "fixtures" / "evidence-cases.json"


def write_case_files(directory, evidence, *, canonical=False):
    """Materialize bounded fixture inputs inside a test-owned temporary directory."""
    directory.mkdir(parents=True)
    documents = {
        "session.json": evidence["session"],
        "result.json": evidence["result"],
        "after.json": evidence["after"],
    }
    canonical_names = {"session.json": "metadata.json", "result.json": "guard.json", "after.json": "after.json"}
    for suffix, value in documents.items():
        filename = canonical_names[suffix] if canonical else "first-link-" + suffix
        (directory / filename).write_text(json.dumps(value), encoding="utf-8")

    contents = {"owned-ifindex": str(evidence["ifindex"]) + "\n"}
    for key, suffix in (("add_a", "add.out"), ("enable_a", "enable.out"),
                        ("add_b", "add-b.out"), ("enable_b", "enable-b.out")):
        contents[suffix] = evidence["commands"][key]
    for key, suffix in (("initial_native", "status-safe.out"),
                        ("native_a", "status-a-safe.out"), ("native_b", "status-b-safe.out")):
        native = evidence[key]
        contents[suffix] = "".join(f"{field}={value}\n" for field, value in native.items()) if native else None
    for suffix, value in (
        ("kernel-safe.out", evidence["initial_kernel"]),
        ("kernel-dual-safe.out", evidence["dual_kernels"][0]),
        ("kernel-dual-second-safe.out", evidence["dual_kernels"][1]),
    ):
        contents[suffix] = json.dumps(value) if value else None
    contents["poll-safe.out"] = "1 HT_SCAN\n" if evidence["poll_present"] else None
    manifest = {}
    for suffix, value in contents.items():
        manifest[suffix] = {"present": value is not None}
        if value is not None:
            filename = suffix if canonical else "first-link-" + suffix
            (directory / filename).write_text(value, encoding="utf-8")
    if canonical:
        (directory / "collection.json").write_text(json.dumps(manifest), encoding="utf-8")


class AssessmentTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.observations = json.loads(FIXTURES.read_text(encoding="utf-8"))["cases"]

    def setUp(self):
        self.dual = copy.deepcopy(self.observations["dual-settle-window"])

    def stale_archive_fixture(self):
        """Reproduce the old collector retaining the previous run's later snapshots."""
        evidence = copy.deepcopy(self.observations["dual-20mhz"])
        for field in ("native_a", "native_b", "dual_kernels", "poll_present"):
            evidence[field] = copy.deepcopy(self.dual[field])
        return evidence

    def successful_fixture(self):
        """Hypothetical fixture, deliberately distinct from device observations."""
        evidence = copy.deepcopy(self.dual)
        evidence["native_b"]["state"] = "ENABLED"
        for snapshot in evidence["dual_kernels"]:
            snapshot["links"][1].update(frequency_mhz=5745, channel_width_enum=3,
                                         center_frequency1_mhz=5775)
        return evidence

    def test_actual_settle_window_is_not_dual_runtime(self):
        result = assess_case("test", self.dual)
        self.assertTrue(result["single_link"]["runtime_observed"])
        self.assertTrue(result["dual_link"]["two_link_records_in_both_samples"])
        self.assertFalse(result["dual_link"]["runtime_observed"])
        self.assertEqual(result["dual_link"]["native_states"], ["ENABLED", "HT_SCAN"])

    def test_complete_hypothetical_evidence_still_does_not_prove_hbs(self):
        result = assess_case("test", self.successful_fixture())
        self.assertTrue(result["dual_link"]["runtime_observed"])
        self.assertEqual(result["hbs"], "not_verified")
        self.assertEqual(result["client_mlo"], "not_verified")

    def test_losing_second_link_in_second_sample_is_not_success(self):
        evidence = self.successful_fixture()
        evidence["dual_kernels"][1]["links"].pop()
        result = assess_case("test", evidence)
        self.assertFalse(result["dual_link"]["runtime_observed"])
        self.assertFalse(result["dual_link"]["two_link_records_in_both_samples"])

    def test_ht_scan_is_not_success_even_with_valid_kernel_channels(self):
        evidence = self.successful_fixture()
        evidence["native_b"]["state"] = "HT_SCAN"
        self.assertFalse(assess_case("test", evidence)["dual_link"]["runtime_observed"])

    def test_script_exit_zero_does_not_upgrade_missing_channel(self):
        self.dual["result"]["script_exit"] = 0
        self.assertFalse(assess_case("test", self.dual)["dual_link"]["runtime_observed"])

    def test_wrong_width_or_center_does_not_count(self):
        for field, value in (("channel_width_enum", 1), ("center_frequency1_mhz", 5745)):
            with self.subTest(field=field):
                evidence = self.successful_fixture()
                evidence["dual_kernels"][0]["links"][1][field] = value
                self.assertFalse(assess_case("test", evidence)["dual_link"]["runtime_observed"])

    def test_separate_samples_never_merge_into_two_concurrent_links(self):
        evidence = self.successful_fixture()
        evidence["dual_kernels"][0]["links"] = evidence["dual_kernels"][0]["links"][:1]
        evidence["dual_kernels"][1]["links"] = evidence["dual_kernels"][1]["links"][1:]
        self.assertFalse(assess_case("test", evidence)["dual_link"]["runtime_observed"])

    def test_duplicate_link_id_is_invalid(self):
        document = self.successful_fixture()["dual_kernels"][0]
        document["links"][1]["link_id"] = 0
        self.assertFalse(kernel_snapshot(document, self.dual["ifindex"])["valid"])

    def test_old_ifindex_cannot_be_attributed(self):
        evidence = self.successful_fixture()
        evidence["dual_kernels"][0]["ifindex"] += 1
        result = assess_case("test", evidence)
        self.assertFalse(result["dual_link"]["evidence_attributed"])
        self.assertIn("stale_or_unattributed_evidence", result["reasons"])

    def test_actual_20mhz_prefers_recapture_and_does_not_fill_gaps(self):
        current = copy.deepcopy(self.observations["dual-20mhz"])
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            archive = root / "dual-20mhz"
            canonical = root / "verified-runs" / current["session"]["id"]
            write_case_files(archive, self.stale_archive_fixture())
            write_case_files(canonical, current, canonical=True)
            evidence = read_case(archive)
        result = assess_case("test", evidence)
        self.assertEqual(result["evidence_source"], "verified_run_recapture")
        self.assertIn("historical_flat_directory_contained_unattributed_files", result["collection_limitations"])
        self.assertTrue(result["single_link"]["runtime_observed"])
        self.assertEqual(result["commands"]["link_b_enable"], "rejected")
        self.assertFalse(result["dual_link"]["evidence_attributed"])
        self.assertEqual(result["dual_link"]["kernel_samples"], [])
        self.assertEqual(result["dual_link"]["native_states"], [None, None])

    def test_legacy_20mhz_leftovers_are_explicitly_rejected(self):
        with tempfile.TemporaryDirectory() as temporary:
            archive = Path(temporary) / "dual-20mhz"
            write_case_files(archive, self.stale_archive_fixture())
            evidence = read_case(archive, prefer_verified=False)
        result = assess_case("test", evidence)
        self.assertIn("stale_or_unattributed_evidence", result["reasons"])
        self.assertIn("snapshot_identity_mismatch", result["dual_link"]["rejected_evidence_reasons"])

    def test_single_link_harness_failure_is_preserved(self):
        evidence = copy.deepcopy(self.observations["single-link-success"])
        result = assess_case("test", evidence)
        self.assertTrue(result["single_link"]["runtime_observed"])
        self.assertIs(result["harness"]["output_valid"], False)
        self.assertEqual(result["harness"]["adb_exit"], 1)
        self.assertIn("harness_output_invalid_or_unconfirmed", result["reasons"])

    def test_no_shared_mld_evidence_is_not_success(self):
        evidence = self.successful_fixture()
        evidence["result"]["events"] = [event for event in evidence["result"]["events"]
                                           if event["stage"] != "shared_mld"]
        self.assertFalse(assess_case("test", evidence)["dual_link"]["runtime_observed"])

    def test_cleanup_needs_independent_after_snapshot(self):
        evidence = self.successful_fixture()
        evidence["after"]["experiment_netdev_exists"] = True
        result = assess_case("test", evidence)
        self.assertFalse(result["cleanup"]["independent_after_snapshot_confirms_baseline"])
        self.assertIn("cleanup_not_fully_confirmed", result["reasons"])

    def test_status_drops_private_fields_and_rejects_duplicate_state(self):
        status = parse_status("state=ENABLED\nssid=secret\nbssid[0]=00:11:22:33:44:55\n")
        self.assertEqual(status, {"state": "ENABLED"})
        self.assertEqual(parse_status("state=HT_SCAN\nstate=ENABLED\n"), {})


if __name__ == "__main__":
    unittest.main()
