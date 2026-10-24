"""Exercise the real shell preflight expressions without touching a device."""
from pathlib import Path
import subprocess
import tempfile
import unittest

BASE = Path(__file__).resolve().parent


def line_starting(script, prefix):
    lines = (BASE / script).read_text().splitlines()
    return next(line for line in lines if line.startswith(prefix))


def run_gate(setup, expressions):
    return subprocess.run(
        ['sh', '-c', 'set -e\n' + setup + '\n' + expressions + '\necho admitted'],
        capture_output=True, text=True, check=False,
    )


class PreflightTests(unittest.TestCase):
    def test_ap_and_daemon_are_rejected_but_idle_is_admitted(self):
        for script in ('toggle.sh', 'reload.sh'):
            gates = '\n'.join((line_starting(script, '! grep'),
                               line_starting(script, '! pidof')))
            for grep_result, pidof_result, admitted in ((0, 1, False),
                                                       (1, 0, False),
                                                       (1, 1, True)):
                with self.subTest(script=script, ap=grep_result, daemon=pidof_result):
                    setup = (f'grep() {{ return {grep_result}; }}\n'
                             f'pidof() {{ return {pidof_result}; }}')
                    result = run_gate(setup, gates)
                    self.assertEqual(result.returncode == 0, admitted)
                    self.assertEqual('admitted' in result.stdout, admitted)

    def test_symlink_target_is_rejected_even_when_file_exists(self):
        with tempfile.TemporaryDirectory() as temporary:
            directory = Path(temporary)
            (directory / 'original').write_text('fixture')
            (directory / 'link').symlink_to(directory / 'original')
            for script in ('toggle.sh', 'reload.sh'):
                gate = line_starting(script, '[ ! -L "$TARGET" ]')
                result = run_gate(f'TARGET={directory}/link', gate)
                self.assertNotEqual(result.returncode, 0)
                self.assertNotIn('admitted', result.stdout)

    def test_missing_module_does_not_skip_parameter_gate(self):
        gate = line_starting('reload.sh', 'module_live &&')
        result = run_gate('module_live() { return 1; }\nparameters_match() { return 0; }', gate)
        self.assertNotEqual(result.returncode, 0)
        self.assertNotIn('admitted', result.stdout)

    def test_empty_namespace_is_rejected(self):
        gate = line_starting('reload.sh', '[ -n "$init_namespace" ]')
        result = run_gate('init_namespace=""; self_namespace=""', gate)
        self.assertNotEqual(result.returncode, 0)
        self.assertNotIn('admitted', result.stdout)


if __name__ == '__main__':
    unittest.main()
