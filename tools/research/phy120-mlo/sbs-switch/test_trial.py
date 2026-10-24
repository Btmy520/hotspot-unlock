"""Host-only invariants for the temporary SBS trial; never invokes ADB."""
import hashlib
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import Mock, patch

import run_trial as trial


class CandidateTests(unittest.TestCase):
    def candidate_for_fixture(self, source):
        # Synthetic data exercises parsing without embedding a device INI.
        identity = hashlib.sha256(source).hexdigest()
        with patch.object(trial, 'ORIGINAL', identity):
            return trial.candidate(source)

    def test_changes_only_the_existing_zero_byte(self):
        for newline in (b'\n', b'\r\n'):
            with self.subTest(newline=newline):
                source = newline.join((
                    b'# Synthetic fixture', b'other_option=7',
                    b'enable_sbs=0', b'END', b'# Keep trailing bytes', b'',
                ))
                result = self.candidate_for_fixture(source)
                offset = source.index(b'enable_sbs=0') + len(b'enable_sbs=')
                self.assertEqual(len(result), len(source))
                self.assertEqual(result[:offset], source[:offset])
                self.assertEqual(result[offset:offset + 1], b'1')
                self.assertEqual(result[offset + 1:], source[offset + 1:])

    def test_rejects_changed_source_identity(self):
        source = b'enable_sbs=0\nEND\n'
        with patch.object(trial, 'ORIGINAL', '0' * 64):
            with self.assertRaisesRegex(ValueError, 'source_identity_changed'):
                trial.candidate(source)

    def test_rejects_missing_duplicate_or_malformed_end(self):
        for source in (
            b'enable_sbs=0\n',
            b'enable_sbs=0\nEND\nEND\n',
            b'enable_sbs=0\nEND invalid\n',
        ):
            with self.subTest(source=source):
                with self.assertRaisesRegex(ValueError, 'ambiguous_ini'):
                    self.candidate_for_fixture(source)

    def test_rejects_key_after_end(self):
        with self.assertRaisesRegex(ValueError, 'ambiguous_ini'):
            self.candidate_for_fixture(b'END\nenable_sbs=0\n')

    def test_rejects_missing_or_ambiguous_zero_key(self):
        for source in (
            b'other_option=7\nEND\n',
            b'enable_sbs=1\nEND\n',
            b'enable_sbs=0\nenable_sbs=0\nEND\n',
        ):
            with self.subTest(source=source):
                with self.assertRaisesRegex(ValueError, 'ambiguous_ini'):
                    self.candidate_for_fixture(source)


class TraceQualityTests(unittest.TestCase):
    STATS = (
        'entries: 3\noverrun: 0\ncommit overrun: 0\ndropped events: 0\n'
    )
    CAPTURE_OK = {
        'trace.txt': True,
        'trace-stats.txt': True,
        'trace-capture-status': True,
    }

    def check_unknown(self, trace='', stats=None, capture_ok=None, status='captured'):
        counts, _, quality_ok = trial.trace_quality(
            trace,
            self.STATS if stats is None else stats,
            self.CAPTURE_OK if capture_ok is None else capture_ok,
            status,
        )
        self.assertIsNone(counts)
        self.assertFalse(quality_ok)

    def test_counts_events_only_after_complete_lossless_capture(self):
        trace = (
            'task-1 [000] ... 1.0: context_create: (hdd_context_create)\n'
            'task-1 [000] ... 1.1: cfg_parse: (cfg_parse)\n'
            'task-1 [000] ... 1.2: psoc_open: (ucfg_policy_mgr_psoc_open)\n'
            'task-1 [000] ... 1.3: cfg_parser: (unrelated_symbol)\n'
        )
        counts, losses, quality_ok = trial.trace_quality(
            trace, self.STATS, self.CAPTURE_OK, 'captured\n',
        )
        self.assertEqual(counts, {'context_create': 1, 'cfg_parse': 1, 'psoc_open': 1})
        self.assertEqual(losses, [0, 0, 0])
        self.assertTrue(quality_ok)

    def test_missing_or_failed_host_capture_is_unknown_not_zero(self):
        for name in self.CAPTURE_OK:
            for missing in (False, True):
                with self.subTest(name=name, missing=missing):
                    capture_ok = dict(self.CAPTURE_OK)
                    if missing:
                        del capture_ok[name]
                    else:
                        capture_ok[name] = False
                    self.check_unknown(capture_ok=capture_ok)

    def test_failed_device_capture_is_unknown_even_when_file_download_succeeds(self):
        for status in ('failed', '', 'captured partially'):
            with self.subTest(status=status):
                self.check_unknown(status=status)

    def test_missing_or_incomplete_loss_counters_are_unknown(self):
        for stats in (
            '',
            'entries: 0\n',
            'entries: 0\noverrun: 0\ncommit overrun: 0\n',
            self.STATS + 'entries: 0\n',
        ):
            with self.subTest(stats=stats):
                self.check_unknown(stats=stats)

    def test_any_lost_events_make_counts_unknown(self):
        for counter in ('overrun', 'commit overrun', 'dropped events'):
            with self.subTest(counter=counter):
                stats = self.STATS.replace(counter + ': 0\n', counter + ': 1\n')
                self.check_unknown(stats=stats)

    def test_zero_requires_successful_capture_and_valid_stats(self):
        counts, _, quality_ok = trial.trace_quality(
            '# No events recorded\n', self.STATS, self.CAPTURE_OK, 'captured',
        )
        self.assertEqual(counts, {'context_create': 0, 'cfg_parse': 0, 'psoc_open': 0})
        self.assertTrue(quality_ok)

    def test_duplicate_counter_cannot_replace_a_missing_counter(self):
        stats = self.STATS.replace('dropped events: 0', 'overrun: 0')
        self.check_unknown(stats=stats)


class HostSafetyTests(unittest.TestCase):
    def test_hash_verification_rejects_missing_and_wrong_hashes(self):
        for raw in (b'', b'wrong /a\n', trial.ORIGINAL.encode()):
            with self.subTest(raw=raw):
                with self.assertRaises(trial.TrialError):
                    trial.checked_digest(raw, trial.ORIGINAL)
        trial.checked_digest((trial.ORIGINAL + '  /a\n').encode(), trial.ORIGINAL)

    def test_output_directory_must_be_new(self):
        with tempfile.TemporaryDirectory() as parent:
            output = Path(parent) / 'new'
            self.assertEqual(trial.create_output(output), output)
            self.assertTrue((output / 'private').is_dir())
            self.assertTrue((output / 'checks').is_dir())
            with self.assertRaises(trial.TrialError):
                trial.create_output(output)

    def test_output_rejects_dangling_symlink_and_missing_parent(self):
        with tempfile.TemporaryDirectory() as parent:
            link = Path(parent) / 'link'
            link.symlink_to(Path(parent) / 'absent')
            for path in (link, Path(parent) / 'absent' / 'new'):
                with self.subTest(path=path):
                    with self.assertRaises(trial.TrialError):
                        trial.create_output(path)

    def test_host_predicates_do_not_use_optimizable_assert(self):
        import ast
        source = Path(trial.__file__).read_text()
        self.assertFalse(any(isinstance(node, ast.Assert) for node in ast.walk(ast.parse(source))))

    def test_journal_and_cleanup_text_are_whitelisted(self):
        for raw in (b'private device data', b'baseline-reload loaded\nsecret', b'\xff'):
            with self.subTest(raw=raw):
                self.assertEqual(trial.journal_observation(raw, True), ([], 'invalid'))
        self.assertEqual(trial.journal_observation(b'', False), ([], 'missing'))
        self.assertEqual(
            trial.journal_observation(b'candidate-runtime wait_enabled_failed\n', True),
            (['candidate-runtime wait_enabled_failed'], 'valid'),
        )
        self.assertEqual(trial.cleanup_observation(b'unknown secret\n', True), 'invalid')
        self.assertEqual(trial.cleanup_observation(b'restored\n', True), 'restored')

    def test_cleanup_never_runs_for_incomplete_or_unknown_restoration(self):
        client = Mock()
        for state in ('missing', 'invalid', 'incomplete', 'not_collected'):
            with self.subTest(state=state):
                with self.assertRaisesRegex(trial.TrialError, 'retain_stage_for_recovery'):
                    trial.remove_restored_stage(client, 'owned\n', '/data/adb/stage', (), {
                        'cleanup_state': state,
                    })
        client.run.assert_not_called()

    def test_cleanup_requires_valid_zero_readback_before_removing_files(self):
        client = Mock()
        with self.assertRaisesRegex(trial.TrialError, 'restored_readback_is_valid'):
            trial.remove_restored_stage(client, 'owned\n', '/data/adb/stage', (), {
                'cleanup_state': 'restored', 'observations': {},
            })
        client.run.assert_not_called()

    def test_cleanup_uses_exact_known_paths_and_keeps_owner_if_extra_entries_remain(self):
        client = Mock()
        client.run.return_value.stdout = (trial.ORIGINAL + '  /path\n').encode()
        report = {
            'cleanup_state': 'restored',
            'observations': {'restored.json': {'enable_sbs': {'state': 'observed', 'value': 0}}},
        }
        trial.remove_restored_stage(client, 'owned\n', '/data/adb/stage', ('restored.json',), report)
        cleanup = client.run.call_args_list[1].args[0]
        self.assertNotIn('rm -r', cleanup)
        self.assertIn('rm -f -- /data/adb/stage/restored.json', cleanup)
        self.assertLess(cleanup.index('*) exit 48'), cleanup.index('rm -- /data/adb/stage/owner'))
        self.assertTrue(report['stage_removed'])

    def test_remote_and_host_timeouts_leave_recovery_budget(self):
        for trigger in trial.TRIGGERS.values():
            self.assertGreater(trigger.host_seconds, trigger.remote_seconds + trigger.recovery_seconds)
        reload_trigger = trial.TRIGGERS['reload']
        self.assertEqual((reload_trigger.remote_seconds, reload_trigger.recovery_seconds), (300, 180))


class ObservationTests(unittest.TestCase):
    class RejectedReader(RuntimeError):
        pass

    def collector(self):
        collector = Mock()
        collector.CollectionError = self.RejectedReader

        def validate(raw):
            if raw != b'valid':
                raise self.RejectedReader('fixed-error')
            return {'enable_sbs': {'state': 'observed', 'value': 0}}

        collector.validate_reader_json.side_effect = validate
        return collector

    def test_invalid_empty_reader_does_not_skip_valid_final_readback(self):
        files = {'baseline.json': b'', 'candidate-runtime.json': b'broken', 'restored.json': b'valid'}
        captured = dict.fromkeys(files, True)
        values, invalid, states = trial.reader_observations(self.collector(), files, captured)
        self.assertEqual(invalid, ['baseline.json', 'candidate-runtime.json'])
        self.assertEqual(states['restored.json'], 'valid')
        self.assertEqual(values['restored.json']['enable_sbs']['value'], 0)

    def test_missing_reader_is_distinct_from_invalid_reader(self):
        values, invalid, states = trial.reader_observations(
            self.collector(), {'baseline.json': b''}, {'baseline.json': False},
        )
        self.assertEqual((values, invalid, states), ({}, [], {'baseline.json': 'missing'}))

    def test_collection_continues_after_one_file_cannot_be_read(self):
        client = Mock()
        client.run.side_effect = [
            subprocess.CompletedProcess([], 0, b'restored\n', b''),
            trial.TrialError('device_command_could_not_start'),
            subprocess.CompletedProcess([], 0, b'valid', b''),
        ]
        with tempfile.TemporaryDirectory() as directory:
            files, captured = trial.collect_artifacts(
                client, 'owned\n', '/data/adb/stage',
                ('baseline.json', 'restored.json'), Path(directory),
            )
        self.assertFalse(captured['baseline.json'])
        self.assertTrue(captured['restored.json'])
        self.assertEqual(files['cleanup-state'], b'restored\n')

    def test_restore_success_does_not_convert_failed_trial_to_cli_success(self):
        with patch.object(trial, 'run_trial', return_value={
            'trial_exit': 1, 'cleanup_state': 'restored', 'stage_removed': True,
            'trial_succeeded': False,
        }), patch('builtins.print'):
            self.assertEqual(trial.main([
                '--serial', 'synthetic', '--trigger', 'reload', '--output', '/not-used',
            ]), 1)

    def test_invalid_candidate_evidence_blocks_trial_success(self):
        states = dict.fromkeys(
            ('baseline.json', 'mounted.json', 'candidate-runtime.json', 'restored.json'), 'valid',
        )
        states['candidate-runtime.json'] = 'invalid'
        self.assertFalse(trial.trial_evidence_complete({
            'trigger': 'toggle', 'trace_quality_ok': True, 'observation_states': states,
        }))


if __name__ == '__main__':
    unittest.main()
