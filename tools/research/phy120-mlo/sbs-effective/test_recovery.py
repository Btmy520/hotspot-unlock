"""Host shell checks for recovery after observation failures; no ADB calls."""

from pathlib import Path
import shlex
import subprocess
import tempfile
import unittest


BASE = Path(__file__).resolve().parent
SOURCE = (BASE / "effective.sh").read_text()
PREFLIGHT = '\n[ "$(id -u)" = 0 ]\n'
if PREFLIGHT not in SOURCE:
    raise AssertionError("cannot separate shell definitions from device preflight")
FUNCTIONS = SOURCE.split(PREFLIGHT, 1)[0]


class RecoveryTests(unittest.TestCase):
    def run_case(self, body):
        with tempfile.TemporaryDirectory(prefix="hu-recovery-test-") as temporary:
            stage = Path(temporary)
            setup = FUNCTIONS + "\n" + f"""
PATH=/usr/bin:/bin
STAGE={shlex.quote(str(stage))}
MODSYS="$STAGE/module"
INSTANCE="$STAGE/instance"
TRACE="$STAGE/trace"
INSTANCE_OWNED=0
wifi_command() {{ echo "wifi $*" >> "$STAGE/calls"; return 0; }}
wait_wifi() {{ return 0; }}
ensure_wifi_enabled() {{ wifi_command 5 enable.stdout set-wifi-enabled enabled; }}
iw() {{ echo 'type managed'; }}
pidof() {{ return 1; }}
sleep() {{ return 0; }}
parameters_match() {{ return 0; }}
read_policy() {{ printf '%s\\n' '{{"enable_sbs":{{"state":"observed","value":0}}}}' > "$STAGE/$1.json"; }}
load_original_module() {{ echo load >> "$STAGE/calls"; mkdir -p "$MODSYS"; return 0; }}
arm_probes() {{ echo arm >> "$STAGE/calls"; return 1; }}
restore_original_view() {{ echo restore_view >> "$STAGE/calls"; return 0; }}
"""
            completed = subprocess.run(
                ["sh", "-c", setup + "\n" + body],
                text=True, capture_output=True, timeout=5,
            )
            self.assertEqual(completed.returncode, 0, completed.stderr)
            return {path.name: path.read_text() for path in stage.iterdir() if path.is_file()}

    def test_absent_module_loads_despite_observer_failure(self):
        files = self.run_case("""
capture_trace() { return 1; }
remove_probes() { return 1; }
rc=0
reload_policy restored 0 || rc=$?
echo "$rc" > "$STAGE/result"
""")
        self.assertEqual(files["result"].strip(), "1")
        self.assertIn("load", files["calls"].splitlines())
        self.assertNotIn("arm", files["calls"].splitlines())

    def test_live_module_probe_failure_prevents_radio_mutation(self):
        files = self.run_case("""
mkdir "$MODSYS"
capture_trace() { return 1; }
remove_probes() { return 1; }
rc=0
reload_policy restored 0 || rc=$?
echo "$rc" > "$STAGE/result"
echo "$RADIO_TOUCHED" > "$STAGE/touched"
""")
        self.assertEqual(files["result"].strip(), "1")
        self.assertEqual(files["touched"].strip(), "0")
        self.assertNotIn("calls", files)

    def test_untouched_cleanup_never_changes_wifi(self):
        files = self.run_case("""
capture_trace() { return 0; }
remove_probes() { return 0; }
wifi_command() { echo UNEXPECTED_WIFI >> "$STAGE/calls"; return 1; }
RADIO_TOUCHED=0
cleanup
""")
        self.assertEqual(files["cleanup-state"].strip(), "restored")
        self.assertEqual(files["calls"].splitlines(), ["restore_view"])


if __name__ == "__main__":
    unittest.main()
