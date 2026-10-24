"""Exercise the real shell retry functions with host-only command stubs."""

from pathlib import Path
import re
import shlex
import subprocess
import tempfile
import unittest


SOURCE = Path(__file__).with_name("effective.sh").read_text()


def shell_function(name):
    match = re.search(r"^" + name + r"\(\) \{\n.*?^\}", SOURCE, re.M | re.S)
    if match is None:
        raise AssertionError(f"missing shell function: {name}")
    return match.group(0)


FUNCTIONS = "\n".join(shell_function(name) for name in ("wait_wifi", "ensure_wifi_enabled"))


class EnableRetryTests(unittest.TestCase):
    def run_retry(self, statuses, setter_codes=(0, 0), module_live=True, clock_step=10):
        """Each status is (text, exit code); fake time bounds each failed wait."""
        status_cases = "\n".join(
            f"{index}) printf '%s\\n' {shlex.quote(text)} > \"$STAGE/$2\"; return {code} ;;"
            for index, (text, code) in enumerate(statuses, 1)
        )
        setter_cases = "\n".join(
            f"{index}) return {code} ;;"
            for index, code in enumerate(setter_codes, 1)
        )
        with tempfile.TemporaryDirectory(prefix="hu-enable-retry-test-") as directory:
            stage = Path(directory)
            # A failed command must not turn an existing disabled sample into permission to retry.
            (stage / "wifi-status.txt").write_text("Wifi is disabled\n")
            script = f"""
set -eu
STAGE={shlex.quote(directory)}
reload_label=test-phase
{FUNCTIONS}
bump() {{
    old=0
    [ ! -e "$1" ] || old=$(cat "$1")
    next=$((old + 1))
    echo "$next" > "$1"
    echo "$next"
}}
date() {{
    tick=$(bump "$STAGE/clock")
    echo $(( (tick - 1) * {clock_step} ))
}}
sleep() {{ :; }}
module_live() {{ [ {int(module_live)} = 1 ]; }}
wifi_command() {{
    if [ "$3" = set-wifi-enabled ]; then
        count=$(bump "$STAGE/setters")
        printf '%s\\n' setter_result > "$STAGE/$2"
        case "$count" in
{setter_cases}
        *) return 97 ;;
        esac
    fi
    [ "$3" = status ] || return 98
    count=$(bump "$STAGE/statuses")
    case "$count" in
{status_cases}
    *) printf '%s\\n' unexpected_status_call > "$STAGE/$2"; return 99 ;;
    esac
}}
result=0
ensure_wifi_enabled || result=$?
echo "$result" > "$STAGE/result"
"""
            completed = subprocess.run(
                ["sh", "-c", script], capture_output=True, text=True, timeout=5,
            )
            self.assertEqual(completed.returncode, 0, completed.stderr)
            read_count = lambda name: int((stage / name).read_text()) if (stage / name).exists() else 0
            journal = (stage / "reload-journal").read_text() if (stage / "reload-journal").exists() else ""
            return read_count("result"), read_count("setters"), read_count("statuses"), journal.count("enable_retry")

    def test_enabled_needs_one_setter_and_two_samples(self):
        self.assertEqual(self.run_retry([("Wifi is enabled", 0)] * 2), (0, 1, 2, 0))

    def test_disabled_live_module_retries_once_then_succeeds(self):
        self.assertEqual(self.run_retry([
            ("Wifi is disabled", 0), ("Wifi is enabled", 0), ("Wifi is enabled", 0),
        ]), (0, 2, 3, 1))

    def test_persistently_disabled_stops_after_one_retry(self):
        self.assertEqual(self.run_retry([("Wifi is disabled", 0)] * 2), (1, 2, 2, 1))

    def test_unknown_state_does_not_retry(self):
        self.assertEqual(self.run_retry([("Wifi state unavailable", 0)]), (1, 1, 1, 0))

    def test_setter_failure_does_not_retry(self):
        self.assertEqual(self.run_retry([], setter_codes=(1,)), (1, 1, 0, 0))

    def test_failed_status_with_disabled_text_does_not_retry(self):
        self.assertEqual(self.run_retry([("Wifi is disabled", 1)]), (1, 1, 1, 0))

    def test_failed_status_with_empty_output_does_not_reuse_old_sample(self):
        self.assertEqual(self.run_retry([("", 1)]), (1, 1, 1, 0))

    def test_timeout_without_a_new_sample_does_not_reuse_old_disabled(self):
        self.assertEqual(self.run_retry([], clock_step=30), (1, 1, 0, 0))

    def test_failed_stability_sample_does_not_retry(self):
        self.assertEqual(self.run_retry([
            ("Wifi is enabled", 0), ("Wifi is disabled", 1),
        ]), (1, 1, 2, 0))

    def test_transient_enabled_then_disabled_retries_once(self):
        self.assertEqual(self.run_retry([
            ("Wifi is enabled", 0), ("Wifi is disabled", 0),
            ("Wifi is enabled", 0), ("Wifi is enabled", 0),
        ]), (0, 2, 4, 1))

    def test_disabled_without_live_module_does_not_retry(self):
        self.assertEqual(self.run_retry([("Wifi is disabled", 0)], module_live=False), (1, 1, 1, 0))


if __name__ == "__main__":
    unittest.main()
