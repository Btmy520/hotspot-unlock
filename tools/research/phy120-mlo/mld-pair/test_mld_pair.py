"""Host-only tests for the two-netdev common-MLD preparation and validation."""

from pathlib import Path
import os
import stat
import tempfile
import unittest

import prepare_mld_pair
import run_mld_pair


class ConfigurationTest(unittest.TestCase):
    def test_links_share_mld_id_and_keep_distinct_channels(self) -> None:
        a = prepare_mld_pair.configuration("hu_a", "/tmp/a", 36, 42, 80, "ssid", "pw")
        b = prepare_mld_pair.configuration("hu_b", "/tmp/b", 149, 155, 20, "ssid", "pw")
        for text in (a, b):
            self.assertIn("mld_ap=1\n", text)
            self.assertIn("mld_id=17\n", text)
            self.assertNotIn("mld_addr=", text)
        self.assertIn("channel=36\n", a)
        self.assertIn("channel=149\n", b)
        self.assertIn("eht_oper_chwidth=1\n", a)
        self.assertIn("eht_oper_chwidth=0\n", b)

    def test_explicit_common_mld_address_is_shared(self) -> None:
        address = "02:11:22:33:44:55"
        a = prepare_mld_pair.configuration("hu_a", "/tmp/a", 36, 42, 80, "ssid", "pw", address)
        b = prepare_mld_pair.configuration("hu_b", "/tmp/b", 149, 155, 80, "ssid", "pw", address)
        self.assertIn("mld_addr=" + address, a)
        self.assertIn("mld_addr=" + address, b)

    def test_template_placeholders_are_replaced_once(self) -> None:
        script = prepare_mld_pair.render_script("/stage", "/session", "hu_a", "hu_b")
        self.assertNotIn("@STAGE@", script)
        self.assertNotIn("@SESSION@", script)
        self.assertNotIn("@IFACE_A@", script)
        self.assertNotIn("@IFACE_B@", script)
        self.assertIn("STAGE='/stage'", script)
        self.assertIn("IFACE_B='hu_b'", script)


class MetadataTest(unittest.TestCase):
    identity = "8e0a3ac6-1b1f-4ccf-8ec3-2dff00a0c624"

    def metadata(self, directory: Path) -> dict:
        identity = self.identity
        return {
            "id": identity,
            "scope": "two_netdev_common_ap_mld",
            "stage": "/data/local/tmp/hu-mlo-" + identity,
            "session": "/data/vendor/wifi/hostapd/hu-mlo-" + identity,
            "local": str(directory),
            "interface_a": "hu_mla702ef5",
            "interface_b": "hu_mlb702ef5",
            "channel_a": 36,
            "channel_b": 149,
            "width_mhz": 80,
            "width_b_mhz": 80,
            "mld_id": 17,
            "explicit_mld_addr": True,
        }

    def session_directory(self, base: Path) -> Path:
        directory = base / "sessions" / self.identity
        directory.mkdir(parents=True, mode=0o700)
        os.chmod(directory, 0o700)
        return directory.resolve()

    def test_valid_metadata(self) -> None:
        with tempfile.TemporaryDirectory() as temporary:
            base = Path(temporary).resolve()
            metadata = self.metadata(self.session_directory(base))
            self.assertEqual(run_mld_pair.validate_metadata(metadata, base), metadata)

    def test_rejects_wrong_scope_and_parameters(self) -> None:
        with tempfile.TemporaryDirectory() as temporary:
            base = Path(temporary).resolve()
            metadata = self.metadata(self.session_directory(base))
            for key, value in (("scope", "independent_dual_5g_ap_control"),
                               ("interface_b", metadata["interface_a"]),
                               ("channel_b", 36),
                               ("width_b_mhz", 40),
                               ("mld_id", 18),
                               ("explicit_mld_addr", "true")):
                broken = dict(metadata)
                broken[key] = value
                with self.assertRaises(ValueError):
                    run_mld_pair.validate_metadata(broken, base)

    def test_rejects_loose_session_directory(self) -> None:
        with tempfile.TemporaryDirectory() as temporary:
            base = Path(temporary).resolve()
            directory = self.session_directory(base)
            os.chmod(directory, 0o755)
            with self.assertRaises(ValueError):
                run_mld_pair.validate_metadata(self.metadata(directory), base)


if __name__ == "__main__":
    unittest.main()
