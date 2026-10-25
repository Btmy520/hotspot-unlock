"""Offline safety regression checks. No ADB, AP, real addresses or credentials."""
import contextlib
import hashlib
import io
import json
from pathlib import Path
import sys
import shlex
import types
import unittest
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parent))
import probe


def synthetic_address(last, first=2):
    # Assemble in memory; never retain a full address literal in the source.
    return ":".join(format(x, "02x") for x in (first, 0, 0, 0, 0, last))


class SafetyTests(unittest.TestCase):
    def invoke_without_subprocess(self, argv):
        output = io.StringIO()
        with mock.patch.object(sys, "argv", argv), \
             mock.patch.object(probe.subprocess, "run", side_effect=AssertionError("subprocess forbidden")), \
             mock.patch.object(probe.subprocess, "Popen", side_effect=AssertionError("subprocess forbidden")), \
             contextlib.redirect_stdout(output), contextlib.redirect_stderr(io.StringIO()):
            result = probe.main()
        return result, output.getvalue()

    def test_default_plan_never_invokes_adb(self):
        code, output = self.invoke_without_subprocess(["probe.py"])
        self.assertEqual(code, 0)
        self.assertIs(json.loads(output)["device_writes"], False)

    def test_execute_without_approval_never_invokes_adb(self):
        with self.assertRaises(SystemExit) as caught:
            self.invoke_without_subprocess(["probe.py", "--execute"])
        self.assertEqual(caught.exception.code, 2)

    def test_ab_only_plan_never_invokes_adb(self):
        code, output = self.invoke_without_subprocess(["probe.py", "--sequence", "ab-only"])
        self.assertEqual(code, 0)
        plan = json.loads(output)
        self.assertEqual(plan["phases"], ["same_interface_A_link0_B_6_20_link1"])
        self.assertIs(plan["device_writes"], False)

    def test_execute_requires_local_cli_binary(self):
        argv = ["probe.py", "--execute", "--approval", probe.APPROVAL,
                "--binary", "/local/hostapd", "--evidence-dir", "/local/evidence"]
        with self.assertRaises(SystemExit) as caught:
            self.invoke_without_subprocess(argv)
        self.assertEqual(caught.exception.code, 2)

    def test_errno_is_retained_without_raw_log(self):
        result = probe.project_log("nl80211: Beacon set failed: -114 (Operation already in progress)")
        self.assertEqual(result["error"], "Beacon set failed")
        self.assertEqual(result["return_code"], -114)

    def test_bssid_error_retains_cause_without_address(self):
        address = synthetic_address(7)
        result = probe.project_log("Failed to add BSS (BSSID=" + address + ")")
        self.assertEqual(result["error"], "Failed to add BSS")
        self.assertTrue(address not in json.dumps(result))

    def test_ie_payload_is_discarded(self):
        payload = " ".join(format(x, "02x") for x in range(20))
        self.assertIsNone(probe.project_log("nl80211: Beacon head - hexdump(len=20): " + payload))

    def test_unknown_log_cannot_export_identifiers(self):
        address = synthetic_address(9)
        result = probe.project_log("unexpected peer failed " + address)
        self.assertTrue(address not in json.dumps(result))

    def test_status_projects_relationships_not_identifiers(self):
        link, mld = synthetic_address(1), synthetic_address(2)
        raw = "\n".join(("state=ENABLED", "freq=5180", "link_id=0", "num_links=1",
                         "mld_link_id[0]=0", "num_sta[0]=0", "bssid[0]=" + link,
                         "link_addr=" + link, "mld_addr[0]=" + mld))
        public, private = probe.project_status(raw)
        encoded = json.dumps(public)
        self.assertTrue(link not in encoded and mld not in encoded)
        self.assertEqual(public["link_id"], 0)
        self.assertIs(public["bssid_equals_link_addr"], True)
        self.assertIs(public["bssid_equals_mld_addr"], False)
        self.assertIs(public["all_addresses_nonzero_unicast"], True)
        del private, raw

    def test_multicast_address_cannot_pass_address_gate(self):
        link, mld = synthetic_address(1, first=3), synthetic_address(2)
        public, private = probe.project_status("bssid[0]=" + link + "\nlink_addr=" + link
                                               + "\nmld_addr[0]=" + mld)
        self.assertIs(public["all_addresses_nonzero_unicast"], False)
        del private

    def test_nonobject_kernel_json_fails_closed(self):
        for raw in ("null", "[]", '"unexpected"'):
            with self.subTest(shape=raw), self.assertRaises(probe.ProbeError):
                probe.project_kernel(raw, 1, 1)

    def test_kernel_identity_mismatch_fails_closed(self):
        data = {"schema_version": 1, "read_only": True, "operation": "get_interface",
                "executor_uid": 2000, "status": "observed", "ifindex": 1,
                "wiphy": 1, "iftype_enum": 3, "links": []}
        with self.assertRaises(probe.ProbeError):
            probe.project_kernel(json.dumps(data), 1, 1)

    def test_config_has_no_address_or_credential_settings(self):
        runner = probe.Runner.__new__(probe.Runner)
        for band in ("A", "B"):
            config = runner.config("hu_test", "/test/ctrl", band)
            values = dict(line.split("=", 1) for line in config.splitlines())
            self.assertEqual(values["logger_syslog"], "0")
            self.assertEqual(values["max_num_sta"], "0")
            self.assertEqual(values["macaddr_acl"], "1")
            self.assertEqual(values["fixed_channel"], "1")
            forbidden = {"mld_addr", "bssid", "wpa_passphrase", "wpa_psk", "sae_password"}
            self.assertTrue(not forbidden.intersection(values))


class ControlIntegrationTests(unittest.TestCase):
    """Mock all transport/process boundaries; exercise real phase ordering."""

    def setUp(self):
        self.run_guard = mock.patch.object(probe.subprocess, "run", side_effect=AssertionError("ADB forbidden"))
        self.popen_guard = mock.patch.object(probe.subprocess, "Popen", side_effect=AssertionError("ADB forbidden"))
        self.run_guard.start()
        self.popen_guard.start()
        self.addCleanup(self.run_guard.stop)
        self.addCleanup(self.popen_guard.stop)

    def runner(self, reply="PONG\n", cli_remaining=0, corrupt_cli=False, cleanup_error=False):
        runner = probe.Runner.__new__(probe.Runner)
        runner.args = types.SimpleNamespace(adb="never-execute")
        runner.failures = []
        runner.emit = mock.Mock()
        runner.qca_snapshot = mock.Mock(return_value=[0] * len(probe.QCA_ERRORS))
        runner.baseline = mock.Mock(return_value=0)
        runner.calls = []

        def root(script, timeout=5, data=None, check=True):
            runner.calls.append(("root", script))
            if "toybox sha256sum" in script:
                content = b"cli" if "/hostapd_cli " in script else b"daemon"
                return ("wrong" if corrupt_cli and content == b"cli" else hashlib.sha256(content).hexdigest()) + "\n", 0
            if "candidates=$(pidof hostapd_cli" in script:
                return str(cli_remaining) + "\n", 0
            if "hostapd_cli -s " in script and shlex.split(script)[-1] == "ping":
                runner.calls.append(("ping", reply))
                if isinstance(reply, Exception):
                    raise reply
                return reply, 0
            if script.startswith("iw phy "):
                runner.calls.append(("radio_gate_reached", None))
                raise probe.ProbeError("test_stop_before_radio_creation")
            return "", 0

        def start(state, records, executable, command, phase, **kwargs):
            runner.calls.append(("start_preflight", (records, command, kwargs)))
            state["proc"] = mock.Mock()
            state["pid_info"] = (100, 200)

        def finish(*args, **kwargs):
            runner.calls.append(("finish_preflight", None))
            if cleanup_error:
                raise probe.ProbeError("test_preflight_cleanup_failed")

        runner.root = mock.Mock(side_effect=root)
        runner.start_daemon = mock.Mock(side_effect=start)
        runner.finish_daemon = mock.Mock(side_effect=finish)
        return runner

    def test_pong_and_cleanup_precede_radio_creation(self):
        runner = self.runner()
        with self.assertRaisesRegex(probe.ProbeError, "test_stop_before_radio_creation"):
            runner.run_phase("single_A", False, 0, b"daemon", b"cli")
        names = [name for name, _ in runner.calls]
        self.assertLess(names.index("ping"), names.index("finish_preflight"))
        self.assertLess(names.index("finish_preflight"), names.index("radio_gate_reached"))
        records, command, kwargs = next(value for name, value in runner.calls if name == "start_preflight")
        self.assertEqual(command[1:3], ["-d", "-g"])
        self.assertTrue(command[3].startswith("/data/vendor/wifi/hostapd/hu-upstream-"))
        self.assertTrue(command[3].endswith("/preflight/global"))
        self.assertEqual(kwargs, {"deadline": 10})
        self.assertTrue(records.endswith("/preflight"))
        scripts = [value for name, value in runner.calls if name == "root"]
        self.assertTrue(any("chmod 700 " in value and "/clients" in value for value in scripts))
        self.assertTrue(any("chmod 700 " in value and "/hostapd_cli" in value for value in scripts))
        self.assertFalse(any("/vendor/bin/hostapd_cli" in value for value in scripts))

    def test_ping_failures_never_reach_radio(self):
        for reply in ("FAIL\n", "", "UNKNOWN COMMAND\n", "banner\nPONG\n",
                      probe.ProbeError("adb_command_timeout")):
            with self.subTest(reply=type(reply).__name__):
                runner = self.runner(reply=reply)
                with self.assertRaises(probe.ProbeError):
                    runner.run_phase("single_A", False, 0, b"daemon", b"cli")
                self.assertFalse(any(name == "radio_gate_reached" for name, _ in runner.calls))
                runner.finish_daemon.assert_called_once()

    def test_successful_ping_with_cleanup_failure_never_reaches_radio(self):
        runner = self.runner(cleanup_error=True)
        with self.assertRaisesRegex(probe.ProbeError, "test_preflight_cleanup_failed"):
            runner.run_phase("single_A", False, 0, b"daemon", b"cli")
        self.assertFalse(any(name == "radio_gate_reached" for name, _ in runner.calls))
        self.assertTrue(any(item["stage"] == "control_preflight_cleanup" for item in runner.failures))

    def test_cli_hash_mismatch_prevents_daemon_and_radio(self):
        runner = self.runner(corrupt_cli=True)
        with self.assertRaisesRegex(probe.ProbeError, "temporary_binary_hash_mismatch"):
            runner.run_phase("single_A", False, 0, b"daemon", b"cli")
        runner.start_daemon.assert_not_called()
        self.assertFalse(any(name == "radio_gate_reached" for name, _ in runner.calls))

    def test_remaining_cli_retains_stage_and_blocks_radio(self):
        runner = self.runner(cli_remaining=1)
        with self.assertRaisesRegex(probe.ProbeError, "owned_cli_still_running"):
            runner.run_phase("single_A", False, 0, b"daemon", b"cli")
        self.assertFalse(any(name == "radio_gate_reached" for name, _ in runner.calls))
        self.assertFalse(any("rm -rf " in script for name, script in runner.calls if name == "root"))

    def test_every_control_command_uses_uploaded_cli_and_private_s(self):
        runner = self.runner()
        for command in (["ping"], ["raw", "LINKID", "1", "STATUS"]):
            runner.control("/owned", "/vendor-ctrl", "mld", command, "/vendor-ctrl/clients")
            argv = shlex.split(runner.root.call_args.args[0])
            self.assertEqual(argv[:7], ["/owned/hostapd_cli", "-s", "/vendor-ctrl/clients",
                                       "-p", "/vendor-ctrl", "-i", "mld"])
            self.assertEqual(argv[7:], command)

    def test_nonradio_watchdog_and_cleanup_never_delete_netdev(self):
        runner = self.runner()
        script = runner.watchdog("/owned/preflight", None, None, "/owned/hostapd", 10)
        self.assertNotIn("iw dev", script)
        self.assertNotIn("None", script)
        runner.root = mock.Mock(side_effect=[("EXITED\n", 0), ("absent\n", 0)])
        runner.stop_owned("/owned/preflight", None, None, (100, 200), "/owned/hostapd")
        self.assertFalse(any("iw dev" in call.args[0] for call in runner.root.call_args_list))

    def test_cli_candidate_check_is_bounded_and_not_a_proc_inventory_loop(self):
        runner = self.runner()
        runner.assert_cli_stopped("/owned")
        script = runner.root.call_args.args[0]
        self.assertIn("pidof hostapd_cli", script)
        self.assertIn('"$#" -le 16', script)
        self.assertNotIn("/proc/[0-9]*", script)

    def test_missing_local_cli_file_stops_before_device_baseline(self):
        runner = self.runner()
        runner.args.binary = "/local/hostapd"
        runner.args.cli_binary = "/local/hostapd_cli"
        runner.log = mock.Mock()
        with mock.patch.object(probe.Path, "read_bytes", side_effect=[b"daemon", FileNotFoundError()]):
            self.assertEqual(runner.run(), 1)
        runner.baseline.assert_not_called()
        runner.root.assert_not_called()

    def sequence_runner(self, sequence):
        runner = self.runner()
        runner.args.binary = "/local/hostapd"
        runner.args.cli_binary = "/local/hostapd_cli"
        runner.args.sequence = sequence
        runner.log = mock.Mock()
        runner.run_phase = mock.Mock()
        return runner

    def test_ab_only_runs_one_combined_phase(self):
        runner = self.sequence_runner("ab-only")
        with mock.patch.object(probe.Path, "read_bytes", side_effect=[b"daemon", b"cli"]):
            self.assertEqual(runner.run(), 0)
        runner.run_phase.assert_called_once_with("shared_interface_A_B", True, 0, b"daemon", b"cli")

    def test_default_single_a_failure_still_blocks_combined_phase(self):
        runner = self.sequence_runner("a-then-ab")
        runner.run_phase.side_effect = probe.ProbeError("kernel_error_count_changed_or_log_wrapped")
        with mock.patch.object(probe.Path, "read_bytes", side_effect=[b"daemon", b"cli"]):
            self.assertEqual(runner.run(), 1)
        runner.run_phase.assert_called_once_with("single_A", False, 0, b"daemon", b"cli")

    def test_ab_only_failure_has_no_retry_or_single_a_fallback(self):
        runner = self.sequence_runner("ab-only")
        runner.run_phase.side_effect = probe.ProbeError("ap_structure_or_fixed_channel_not_verified")
        with mock.patch.object(probe.Path, "read_bytes", side_effect=[b"daemon", b"cli"]):
            self.assertEqual(runner.run(), 1)
        runner.run_phase.assert_called_once_with("shared_interface_A_B", True, 0, b"daemon", b"cli")


if __name__ == "__main__":
    unittest.main()
