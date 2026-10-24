"""Synthetic checks for the SBS numeric-only evidence boundary."""

import json
import unittest

from observe import FIELDS, parse_phase


GROUP = "hu_sbs_test"


def sample(records=(), *, grouped=False):
    records = list(records)
    trace = (f"# tracer: nop\n# entries-in-buffer/entries-written: "
             f"{len(records)}/{len(records)}   #P:2\n")
    trace += "\n".join(
        f" private-task-321 [000] ...1. 12.123456: {record}" for record in records)
    stats = {
        f"cpu{cpu}": (f"entries: {len(records) if cpu == 0 else 0}\n"
                      "overrun: 0\ncommit overrun: 0\ndropped events: 0\n"
                      "bytes: 512\noldest event ts: 12.000000\n")
        for cpu in range(2)
    }
    profile = "\n".join(
        f"{GROUP + '/' if grouped else ''}{event} 4 0" for event in FIELDS)
    return dict(trace=trace, per_cpu_stats=stats, kprobe_profile=profile,
                capture_marker="captured\n", capture_ok=True, group=GROUP)


class ObserveTests(unittest.TestCase):
    def test_valid_words_remain_distinct_and_private_prefix_is_discarded(self):
        result = parse_phase(**sample([
            "init_before: (0xffffff0000123456) policy_sbs=0x1 initial_fw=0x04000000 current_fw=0x0",
            "init_after: (0xffffff0000123456) policy_sbs=1 initial_fw=67108864 current_fw=67108864",
            "capable_snapshot: (0xffffff0000123456) policy_sbs=1 current_fw=67108864",
            "capable_ret: (0xffffff0000123456 <- 0xffffff0000234567) supported=0",
        ]))
        self.assertTrue(result["quality_ok"])
        self.assertEqual(result["summary"], {
            "policy_values": [1], "initial_fw_bit26_values": [1],
            "current_fw_bit26_values": [0, 1], "capability_values": [0],
        })
        exported = json.dumps(result)
        for private in ("private-task", "321", "ffffff", "12.123456", "pid"):
            self.assertNotIn(private, exported)

    def test_zero_policy_does_not_require_init_after(self):
        result = parse_phase(**sample([
            "init_before: policy_sbs=0 initial_fw=0 current_fw=0",
            "capable_ret: supported=0",
        ], grouped=True))
        self.assertTrue(result["quality_ok"])
        self.assertEqual(result["counts"]["init_after"], 0)
        self.assertEqual(result["summary"]["policy_values"], [0])

    def test_valid_empty_trace_has_no_implied_false(self):
        result = parse_phase(**sample())
        self.assertTrue(result["quality_ok"])
        self.assertTrue(all(value == [] for value in result["summary"].values()))

    def test_capture_must_succeed_on_both_sides(self):
        for replacement in ({"capture_ok": False}, {"capture_ok": 1},
                            {"capture_marker": ""}, {"capture_marker": "failed"}):
            with self.subTest(replacement=replacement):
                result = parse_phase(**(sample() | replacement))
                self.assertFalse(result["quality_ok"])
                self.assertIsNone(result["counts"])
                self.assertTrue(all(value is None for value in result["summary"].values()))

    def test_invalid_or_extra_trace_fields_are_rejected(self):
        for record in (
            "capable_ret: supported=2", "capable_ret: supported=-1",
            "capable_ret: supported=(fault)", "capable_ret: supported=0 supported=1",
            "capable_ret: supported=0 address=0xffffff", "capable_ret: ",
            "init_before: policy_sbs=1 initial_fw=4294967296 current_fw=0",
            "init_before: policy_sbs=1 initial_fw=0 current_fw=1.0",
            "other: supported=1", "capable_ret: supported=1 trailing",
        ):
            with self.subTest(record=record):
                result = parse_phase(**sample([record]))
                self.assertFalse(result["quality_ok"])
                self.assertEqual(result["rejected_lines"], 1)
                self.assertEqual(result["events"], [])

    def test_each_cpu_and_each_loss_counter_is_required(self):
        for key in ("entries", "overrun", "commit overrun", "dropped events"):
            for replacement in ("", f"{key}: broken\n", f"{key}: 0\n{key}: 0\n"):
                with self.subTest(key=key, replacement=replacement):
                    args = sample()
                    args["per_cpu_stats"]["cpu1"] = args["per_cpu_stats"]["cpu1"].replace(
                        f"{key}: 0\n", replacement)
                    self.assertFalse(parse_phase(**args)["quality_ok"])
        args = sample()
        del args["per_cpu_stats"]["cpu1"]
        self.assertFalse(parse_phase(**args)["quality_ok"])

    def test_loss_or_entry_count_mismatch_is_unknown(self):
        for key in ("entries", "overrun", "commit overrun", "dropped events"):
            with self.subTest(key=key):
                args = sample()
                args["per_cpu_stats"]["cpu1"] = args["per_cpu_stats"]["cpu1"].replace(
                    f"{key}: 0\n", f"{key}: 1\n")
                self.assertFalse(parse_phase(**args)["quality_ok"])

    def test_header_is_mandatory_and_must_match_trace(self):
        for trace in ("", "# entries-in-buffer/entries-written: 0/1 #P:2\n",
                      "# entries-in-buffer/entries-written: 0/0 #P:0\n"):
            self.assertFalse(parse_phase(**(sample() | {"trace": trace}))["quality_ok"])

    def test_profiles_need_all_four_probes_and_no_missed_or_duplicates(self):
        for mutate in (
            lambda text: text.replace("capable_ret 4 0", ""),
            lambda text: text.replace("capable_ret 4 0", "capable_ret 4 1"),
            lambda text: text.replace("capable_ret 4 0", "capable_ret 4"),
            lambda text: text + f"\n{GROUP}/capable_ret 4 0",
        ):
            args = sample()
            args["kprobe_profile"] = mutate(args["kprobe_profile"])
            self.assertFalse(parse_phase(**args)["quality_ok"])

    def test_unrelated_profile_group_cannot_fill_missing_probe(self):
        args = sample(grouped=True)
        args["kprobe_profile"] = args["kprobe_profile"].replace(
            f"{GROUP}/capable_ret", "other_group/capable_ret")
        self.assertFalse(parse_phase(**args)["quality_ok"])

    def test_grouped_trace_is_accepted_only_for_our_group(self):
        for group, expected in ((GROUP, True), ("other_group", False)):
            args = sample([f"{group}:capable_ret: supported=1"])
            self.assertEqual(parse_phase(**args)["quality_ok"], expected)

    def test_invalid_group_is_rejected_without_echoing_value(self):
        with self.assertRaisesRegex(ValueError, "^invalid probe group$"):
            parse_phase(**(sample() | {"group": "private/value"}))


if __name__ == "__main__":
    unittest.main()
