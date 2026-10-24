"""Host-only privacy/identity checks; no ADB and no device command execution."""

import json
from pathlib import Path
import shutil
import stat
import subprocess
import tempfile
import unittest
from unittest.mock import patch

import prepare_two_ap as prepare


class PrepareTwoApTests(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory()
        self.addCleanup(self.temporary.cleanup)
        self.base = Path(self.temporary.name)
        shutil.copyfile(prepare.BASE / "two_ap.sh.in", self.base / "two_ap.sh.in")
        self.override = patch.object(prepare, "BASE", self.base)
        self.override.start()
        self.addCleanup(self.override.stop)
        self.metadata = prepare.prepare_session()
        self.local = Path(self.metadata["local"])

    def config(self, side):
        return dict(line.split("=", 1) for line in (self.local / f"ap-{side}.conf").read_text().splitlines())

    def test_credentials_private_and_ssids_independent(self):
        a, b = self.config("a"), self.config("b")
        self.assertEqual(a["wpa_passphrase"], b["wpa_passphrase"])
        self.assertEqual(len(a["wpa_passphrase"]), 32)
        self.assertNotEqual(a["ssid"], b["ssid"])
        public = json.dumps(self.metadata) + (self.local / "run.sh").read_text()
        for secret in (a["wpa_passphrase"], a["ssid"], b["ssid"]):
            self.assertNotIn(secret, public)
        self.assertEqual(stat.S_IMODE(self.local.stat().st_mode), 0o700)
        for name in ("ap-a.conf", "ap-b.conf", "run.sh", "metadata.json"):
            self.assertEqual(stat.S_IMODE((self.local / name).stat().st_mode), 0o600)

    def test_hostapd_non_mlo_control_has_distinct_interfaces(self):
        a, b = self.config("a"), self.config("b")
        self.assertNotEqual(a["interface"], b["interface"])
        self.assertEqual((a["channel"], b["channel"]), ("36", "149"))
        for config in (a, b):
            self.assertEqual(config["ieee80211be"], "0")
            self.assertEqual(config["mld_ap"], "0")
            self.assertNotIn("mld_id", config)
            self.assertNotIn("country_code", config)
            self.assertNotIn("ht_capab", config)
        self.assertEqual(self.metadata["scope"], "independent_dual_5g_ap_control")
        self.assertEqual(self.metadata["width"], 20)

    def test_new_session_does_not_reuse_secrets_or_identifiers(self):
        other = prepare.prepare_session()
        self.assertNotEqual(self.metadata["id"], other["id"])
        self.assertNotEqual(self.metadata["stage"], other["stage"])
        other_config = (Path(other["local"]) / "ap-a.conf").read_text()
        self.assertNotIn(self.config("a")["wpa_passphrase"], other_config)

    def test_private_writer_refuses_replacement_and_symlinks(self):
        destination = self.base / "existing"
        prepare.write_private(destination, "original")
        with self.assertRaises(FileExistsError):
            prepare.write_private(destination, "replacement")
        link = self.base / "link"
        link.symlink_to(destination)
        with self.assertRaises(FileExistsError):
            prepare.write_private(link, "replacement")
        self.assertEqual(destination.read_text(), "original")

    def test_rendered_shell_parses(self):
        script = self.local / "run.sh"
        self.assertNotIn("@IFACE_", script.read_text())
        subprocess.run(["bash", "-n", str(script)], check=True, capture_output=True)

    def test_second_creation_preserves_requested_side_after_ownership_checks(self):
        # Source function definitions only. Every device-facing helper is replaced
        # before create_ap is called; /sys is never written and no iw/ADB is run.
        marker = '\n[ "$(id -u)" = 0 ] || fail root 1 required\n'
        script = (self.local / "run.sh").read_text()
        self.assertEqual(script.count(marker), 1)
        functions = script.split(marker)[0]
        functions = functions.replace(self.metadata["stage"], str(self.local))
        stubs = r'''
no_system_ap() { return 0; }
exclusive_ap_interfaces() { return 0; }
pidof() { return 1; }
cat() {
 case "$1" in
  "/sys/class/net/$IFACE_A/ifindex") printf '41\n';;
  "/sys/class/net/$IFACE_B/ifindex") printf '42\n';;
  *) command cat "$@";;
 esac
}
readlink() { printf '/mock/phy0\n'; }
timeout() {
 [ "$1 $2 $3 $4 $5 $6" = '4 iw phy phy0 interface add' ] || return 99
 printf '%s\n' "$7" >> "$STAGE/create-order"
}
create_ap a
create_ap b
'''
        result = subprocess.run(["bash", "-c", functions + stubs], capture_output=True, text=True)
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertEqual((self.local / "create-order").read_text().splitlines(),
                         [self.metadata["interface_a"], self.metadata["interface_b"]])


if __name__ == "__main__":
    unittest.main()
