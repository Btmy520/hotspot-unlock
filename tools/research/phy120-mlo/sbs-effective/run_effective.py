"""Measure fixed SBS policy/firmware-input probes during an owned reload trial.

Raw material remains in private/. Importing this module never invokes ADB.
"""
import argparse
import importlib.util
import json
import os
from pathlib import Path
import re
import sys

from observe import parse_phase

BASE = Path(__file__).resolve().parent
DEFAULT_REPO = Path('/home/btmy520/RustroverProjects/wifi7hotspot')
PHASES = ('baseline-reload', 'candidate-runtime', 'restored')
TRACE_SUFFIXES = ('trace.txt', 'stats.txt', 'profile.txt', 'capture-state')


def load_switch(repo):
    path = repo / 'tools/research/phy120-mlo/sbs-switch/run_trial.py'
    spec = importlib.util.spec_from_file_location('sbs_switch_dependency', path)
    module = importlib.util.module_from_spec(spec)
    sys.modules[spec.name] = module
    spec.loader.exec_module(module)
    return module


def split_cpu_stats(text):
    """Keep CPU identities distinct; reject duplicates and unlabelled data."""
    result = {}
    current = None
    for line in text.splitlines(keepends=True):
        if line.startswith('# cpu='):
            name = line.removeprefix('# cpu=').strip()
            if not re.fullmatch(r'cpu\d+', name) or name in result:
                return {}
            current = name
            result[current] = ''
        elif current is None:
            if line.strip():
                return {}
        else:
            result[current] += line
    return result


def observe_phases(files, capture_ok, group):
    result = {}
    for phase in PHASES:
        names = {suffix: f'{phase}.{suffix}' for suffix in TRACE_SUFFIXES}
        raw = {suffix: files[name].decode('utf-8', errors='replace')
               for suffix, name in names.items()}
        result[phase] = parse_phase(
            trace=raw['trace.txt'],
            per_cpu_stats=split_cpu_stats(raw['stats.txt']),
            kprobe_profile=raw['profile.txt'],
            capture_marker=raw['capture-state'],
            capture_ok=all(capture_ok.get(name, False) for name in names.values()),
            group=group,
        )
    return result


def run(serial, repo, output):
    if not re.fullmatch(r'[A-Za-z0-9._:-]{1,128}', serial):
        raise ValueError('invalid_serial')
    switch = load_switch(repo)
    collector = switch.load_collector(repo)
    reader = collector.read_reader(repo / switch.READER_DIRECTORY / switch.READER_BINARY)
    os.umask(0o077)
    output = switch.create_output(output)
    private = output / 'private'
    report_path = output / 'checks/effective.json'
    names = switch.TRIGGERS['reload'].files + tuple(
        f'{phase}.{suffix}' for phase in PHASES for suffix in TRACE_SUFFIXES
    ) + tuple(f'{phase}.failed-wifi-status.txt' for phase in PHASES)
    trigger = switch.Trigger('effective.sh', names, 300, 180, 510)
    # Reuse fixed Root staging and original one-byte candidate validation.
    switch.BASE = BASE
    switch.JOURNAL_ACTIONS += ('probes_armed', 'probe_setup_failed', 'enable_retry')
    client = switch.RootClient(serial, private)
    report = {
        'schema_version': 1,
        'trigger': 'reload',
        'purpose': 'observe_effective_sbs',
        'trial_exit': None,
        'cleanup_state': 'not_collected',
        'stage_removed': False,
        'measurement_succeeded': False,
        'independent_hardware_readback': False,
        'hbs_or_mlo_verified': False,
        'errors': [],
    }
    try:
        stage, owned, digest = switch.prepare_stage(
            client, collector, private, trigger, reader,
        )
        session = json.loads((private / 'session.json').read_text())
        report['candidate_sha256'] = digest
        execute = owned + (
            '/system/bin/toybox timeout -s TERM '
            f'-k {trigger.recovery_seconds} {trigger.remote_seconds} '
            f'/system/bin/sh {stage}/trial.sh'
        )
        try:
            execution = client.run(execute, timeout=trigger.host_seconds, check=False)
            report['trial_exit'] = execution.returncode
        except switch.TrialError as error:
            report['errors'].append(str(error))
        files, captured = switch.collect_artifacts(client, owned, stage, names, private)
        report.update(switch.build_observation_report(collector, files, captured, 'reload'))
        report['phases'] = observe_phases(files, captured, session['group'])
        switch.write_json(report_path, report)
        switch.remove_restored_stage(client, owned, stage, names, report)
        quality = all(value['quality_ok'] for value in report['phases'].values())
        report['measurement_succeeded'] = (
            report['trial_exit'] == 0
            and switch.trial_evidence_complete(report)
            and quality
            and all(value['counts'].get('init_before', 0) > 0
                    for value in report['phases'].values())
        )
        if not report['measurement_succeeded']:
            report['errors'].append('effective_observation_incomplete_or_trial_failed')
    except (switch.TrialError, ValueError) as error:
        report['errors'].append(str(error))
    switch.write_json(report_path, report)
    return report


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--serial', required=True)
    parser.add_argument('--repo', type=Path, default=DEFAULT_REPO)
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    report = run(args.serial, args.repo, args.output)
    print(json.dumps(report, indent=2))
    return 0 if report['measurement_succeeded'] else 1


if __name__ == '__main__':
    raise SystemExit(main())
