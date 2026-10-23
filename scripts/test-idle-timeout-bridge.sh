#!/usr/bin/env bash
# Production handler + reflection backend with local fake APIs; no device or network calls.
set -euo pipefail
PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
TEST_DIR="$(mktemp -d)"
trap 'rm -rf "$TEST_DIR"' EXIT
javac --release 8 -d "$TEST_DIR/classes" \
  "$PROJECT_DIR/binderbridge/src/com/btmy/wifi7hotspot/binderbridge/IdleTimeoutBridge.java" \
  "$PROJECT_DIR/binderbridge/src/com/btmy/wifi7hotspot/binderbridge/IdleTimeoutReflectionBackend.java" \
  "$PROJECT_DIR/binderbridge/test/com/btmy/wifi7hotspot/binderbridge/IdleTimeoutBridgeTest.java"
java -cp "$TEST_DIR/classes" com.btmy.wifi7hotspot.binderbridge.IdleTimeoutBridgeTest > "$TEST_DIR/responses.jsonl"
python3 - "$TEST_DIR/responses.jsonl" <<'PY'
import json, sys
required = {'schema_version', 'operation', 'executor_uid', 'requested_enabled', 'write_state',
            'readback_state', 'saved_enabled', 'saved_timeout_ms', 'error'}
count = 0
for line in open(sys.argv[1], encoding='utf-8'):
    value = json.loads(line)
    assert set(value) == required
    assert type(value['schema_version']) is int and value['schema_version'] == 1
    assert value['operation'] in {'status', 'set'}
    assert value['executor_uid'] is None or type(value['executor_uid']) is int
    assert value['requested_enabled'] is None or type(value['requested_enabled']) is bool
    assert value['write_state'] in {'not_requested', 'not_attempted', 'accepted', 'rejected', 'unconfirmed'}
    assert value['readback_state'] in {'observed', 'matched', 'mismatch', 'unavailable', 'not_read'}
    assert value['error'] in {'none', 'invalid_request', 'unsupported', 'permission_denied',
                            'service_unavailable', 'remote_error', 'invalid_response'}
    if value['readback_state'] in {'observed', 'matched', 'mismatch'}:
        assert type(value['saved_enabled']) is bool
        assert type(value['saved_timeout_ms']) is int and -1 <= value['saved_timeout_ms'] <= 2**63 - 1
        assert value['error'] == 'none'
    else:
        assert value['saved_enabled'] is None and value['saved_timeout_ms'] is None
    if value['operation'] == 'status':
        assert value['requested_enabled'] is None and value['write_state'] == 'not_requested'
    elif value['error'] != 'invalid_request':
        assert type(value['requested_enabled']) is bool
    if value['readback_state'] in {'matched', 'mismatch'}:
        assert value['operation'] == 'set' and value['write_state'] == 'accepted'
        assert (value['requested_enabled'] == value['saved_enabled']) == (value['readback_state'] == 'matched')
    count += 1
assert count >= 40
print(f'PASS: {count} privacy-safe JSON response fixtures parsed independently')
PY
