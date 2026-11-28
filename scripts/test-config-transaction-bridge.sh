#!/usr/bin/env bash
# Actual transaction engine and full-Parcel reflection transport with synthetic host fixtures.
set -euo pipefail
PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
TEST_DIR="$(mktemp -d)"
trap 'rm -rf "$TEST_DIR"' EXIT
BRIDGE="$PROJECT_DIR/binderbridge/src/com/btmy/wifi7hotspot/binderbridge"
TESTS="$PROJECT_DIR/binderbridge/test/com/btmy/wifi7hotspot/binderbridge"
javac --release 17 -d "$TEST_DIR/classes" \
  "$BRIDGE/CheckpointBridge.java" "$BRIDGE/CheckpointRecord.java" \
  "$BRIDGE/TransactionBridge.java" "$BRIDGE/TransactionRecord.java" \
  "$BRIDGE/TransactionBackend.java" "$BRIDGE/TransactionConfiguration.java" \
  "$TESTS/TransactionBridgeTest.java" "$TESTS/TransactionConfigurationTest.java"
java -cp "$TEST_DIR/classes" com.btmy.wifi7hotspot.binderbridge.TransactionBridgeTest > "$TEST_DIR/responses.jsonl"
java -cp "$TEST_DIR/classes" com.btmy.wifi7hotspot.binderbridge.TransactionConfigurationTest
python3 - "$TEST_DIR/responses.jsonl" <<'PY'
import json, re, sys
required = {'schema_version', 'operation', 'executor_uid', 'status', 'transaction_id',
            'phase', 'configuration_relation', 'write_attempted', 'idle_before',
            'idle_candidate', 'restore_supported', 'activation_supported'}
statuses = {'prepared', 'observed', 'applied', 'restored', 'already_original', 'no_change',
            'discarded', 'absent', 'already_exists', 'conflict', 'unconfirmed', 'invalid_phase',
            'root_required', 'invalid_request', 'incompatible_transaction', 'invalid_journal',
            'unsafe_storage', 'busy', 'unavailable', 'io_error', 'id_mismatch', 'write_rejected'}
phases = {'prepared', 'apply_intent', 'applied', 'restore_intent', 'restored', 'unchanged'}
seen = set()
count = 0
for line in open(sys.argv[1], encoding='utf-8'):
    assert 'PRIVATE' not in line
    value = json.loads(line)
    assert set(value) == required
    assert type(value['schema_version']) is int and value['schema_version'] == 1
    assert type(value['executor_uid']) is int and value['executor_uid'] >= 0
    assert value['restore_supported'] is True and value['activation_supported'] is False
    assert type(value['write_attempted']) is bool
    operation, status, phase = value['operation'], value['status'], value['phase']
    relation = value['configuration_relation']
    assert operation in {'prepare', 'status', 'apply', 'restore', 'discard', None}
    assert status in statuses
    assert relation in {'original', 'candidate', 'both', 'other', 'unknown'}
    metadata = [value[k] for k in ('transaction_id', 'phase', 'idle_before', 'idle_candidate')]
    if value['transaction_id'] is None:
        assert metadata == [None] * 4 and relation == 'unknown'
    else:
        assert re.fullmatch(r'[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}', value['transaction_id'])
        assert phase in phases and all(type(value[k]) is bool for k in ('idle_before', 'idle_candidate'))
        same = value['idle_before'] == value['idle_candidate']
        assert phase == 'prepared' or same == (phase == 'unchanged')
        if relation == 'both': assert same
        if relation in {'original', 'candidate'}: assert not same
    if status == 'invalid_request': assert operation is None and not value['write_attempted']
    else: assert operation is not None
    if status == 'root_required':
        assert value['executor_uid'] != 0 and metadata == [None] * 4 and not value['write_attempted']
    elif status != 'invalid_request':
        assert value['executor_uid'] == 0
    if value['write_attempted']: assert operation in {'apply', 'restore'}
    if status == 'prepared': assert operation == 'prepare' and phase == 'prepared' and relation in {'original', 'both'}
    if status == 'observed': assert operation == 'status' and not value['write_attempted']
    if status == 'applied': assert operation == 'apply' and phase == 'applied' and relation == 'candidate' and value['write_attempted']
    if status == 'restored': assert operation == 'restore' and phase == 'restored' and relation == 'original' and value['write_attempted']
    if status == 'already_original': assert operation == 'restore' and phase == 'restored' and relation == 'original' and not value['write_attempted']
    if status == 'no_change': assert operation in {'apply', 'restore'} and phase == 'unchanged' and relation == 'both' and not value['write_attempted']
    if status == 'discarded': assert operation == 'discard' and relation in {'original', 'both'} and not value['write_attempted']
    if status == 'absent': assert operation == 'status' and metadata == [None] * 4
    if status == 'id_mismatch': assert metadata == [None] * 4 and not value['write_attempted']
    count += 1
    seen.add(status)
assert seen == statuses
print(f'PASS: {count} actual transaction response fixtures parsed independently')
PY
if [[ $# -gt 0 ]]; then
  cp "$TEST_DIR/responses.jsonl" "$1"
fi
