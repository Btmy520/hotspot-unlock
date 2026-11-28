#!/usr/bin/env bash
# Actual checkpoint handler/storage/Parcel transport with synthetic host fixtures.
set -euo pipefail
PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
TEST_DIR="$(mktemp -d)"
trap 'rm -rf "$TEST_DIR"' EXIT
javac --release 17 -d "$TEST_DIR/classes" \
  "$PROJECT_DIR/binderbridge/src/com/btmy/wifi7hotspot/binderbridge/CheckpointBridge.java" \
  "$PROJECT_DIR/binderbridge/src/com/btmy/wifi7hotspot/binderbridge/CheckpointRecord.java" \
  "$PROJECT_DIR/binderbridge/src/com/btmy/wifi7hotspot/binderbridge/CheckpointBackend.java" \
  "$PROJECT_DIR/binderbridge/src/com/btmy/wifi7hotspot/binderbridge/CheckpointStorage.java" \
  "$PROJECT_DIR/binderbridge/src/com/btmy/wifi7hotspot/binderbridge/CheckpointParcel.java" \
  "$PROJECT_DIR/binderbridge/test/com/btmy/wifi7hotspot/binderbridge/CheckpointBridgeTest.java"
java -cp "$TEST_DIR/classes" com.btmy.wifi7hotspot.binderbridge.CheckpointBridgeTest > "$TEST_DIR/responses.jsonl"
python3 - "$TEST_DIR/responses.jsonl" <<'PY'
import json, sys
required = {'schema_version', 'operation', 'executor_uid', 'status', 'configuration_match', 'parcel_bytes'}
statuses = {'created', 'present', 'absent', 'checked', 'discarded', 'already_exists',
            'root_required', 'invalid_request', 'incompatible_checkpoint', 'invalid_checkpoint',
            'unsafe_storage', 'busy', 'unavailable', 'io_error'}
seen = set()
count = 0
for line in open(sys.argv[1], encoding='utf-8'):
    assert 'PRIVATE' not in line
    value = json.loads(line)
    assert set(value) == required
    assert type(value['schema_version']) is int and value['schema_version'] == 1
    assert type(value['executor_uid']) is int and 0 <= value['executor_uid'] <= 2**31 - 1
    status, operation = value['status'], value['operation']
    assert status in statuses and operation in {'create', 'status', 'check', 'discard', None}
    if status in {'created', 'present', 'checked'}:
        assert type(value['parcel_bytes']) is int and 0 < value['parcel_bytes'] <= 65536
        if status == 'present':
            assert operation == 'status' and value['configuration_match'] is None
        elif status == 'created':
            assert operation == 'create' and value['configuration_match'] is True
        else:
            assert operation == 'check' and type(value['configuration_match']) is bool
    else:
        assert value['parcel_bytes'] is None and value['configuration_match'] is None
    if status == 'root_required':
        assert value['executor_uid'] != 0 and operation is not None
    elif status != 'invalid_request':
        assert value['executor_uid'] == 0 and operation is not None
    if status == 'invalid_request': assert operation is None
    if status == 'discarded': assert operation == 'discard'
    if status == 'already_exists': assert operation == 'create'
    if status == 'absent': assert operation in {'status', 'check', 'discard'}
    count += 1
    seen.add(status)
assert count >= 100 and seen == statuses
print(f'PASS: {count} privacy-safe checkpoint response fixtures parsed independently')
PY
if [[ $# -gt 0 ]]; then
  cp "$TEST_DIR/responses.jsonl" "$1"
fi
