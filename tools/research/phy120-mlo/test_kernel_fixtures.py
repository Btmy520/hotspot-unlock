"""Regression checks using the actual redacted PHY120 GET_INTERFACE replies."""

import json
from pathlib import Path
import unittest

from verify_results import kernel_snapshot, link_matches


FIXTURES = Path(__file__).parent / "fixtures"


class KernelFixtureTests(unittest.TestCase):
    def load(self, name):
        return json.loads((FIXTURES / name).read_text())

    def test_actual_first_link_has_an_80_mhz_channel(self):
        reply = self.load("kernel-first-link.json")
        snapshot = kernel_snapshot(reply, 38)
        self.assertTrue(link_matches(snapshot, 0, 5180, 80, 5210))

    def test_actual_second_record_is_not_a_running_second_channel(self):
        reply = self.load("kernel-two-records-one-channel.json")
        snapshot = kernel_snapshot(reply, 40)
        self.assertEqual(len(snapshot["links"]), 2)
        self.assertTrue(link_matches(snapshot, 0, 5180, 80, 5210))
        self.assertFalse(link_matches(snapshot, 1, 5745, 80, 5775))


if __name__ == "__main__":
    unittest.main()
