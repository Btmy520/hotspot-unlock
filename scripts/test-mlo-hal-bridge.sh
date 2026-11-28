#!/usr/bin/env bash
# Actual handler and reflection backend with host platform fakes; no device/network access.
set -euo pipefail
PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
TEST_DIR="$(mktemp -d)"
trap 'rm -rf "$TEST_DIR"' EXIT
javac --release 17 -d "$TEST_DIR/classes" \
  "$PROJECT_DIR/binderbridge/src/com/btmy/wifi7hotspot/binderbridge/MloHalBridge.java" \
  "$PROJECT_DIR/binderbridge/src/com/btmy/wifi7hotspot/binderbridge/MloHalReflectionBackend.java" \
  "$PROJECT_DIR/binderbridge/test/com/btmy/wifi7hotspot/binderbridge/MloHalBridgeTest.java" \
  "$PROJECT_DIR/binderbridge/test/android/os/DeadObjectException.java" \
  "$PROJECT_DIR/binderbridge/test/android/os/BadParcelableException.java" \
  "$PROJECT_DIR/binderbridge/test/android/os/ParcelFormatException.java"
java -cp "$TEST_DIR/classes" com.btmy.wifi7hotspot.binderbridge.MloHalBridgeTest > "$TEST_DIR/responses.jsonl"
python3 - "$TEST_DIR/responses.jsonl" <<'PY'
import json, sys
required = {'schema_version', 'executor_uid', 'target', 'status', 'interface_version'}
statuses = {'observed', 'root_required', 'service_unavailable', 'unsupported',
            'permission_denied', 'invalid_response', 'remote_error', 'invalid_request'}
count = 0
seen = set()
for line in open(sys.argv[1], encoding='utf-8'):
    value = json.loads(line)
    assert set(value) == required
    assert type(value['schema_version']) is int and value['schema_version'] == 1
    assert type(value['executor_uid']) is int and 0 <= value['executor_uid'] <= 2**31 - 1
    assert value['target'] in {'wifi', 'hostapd', None}
    assert value['status'] in statuses
    if value['status'] == 'observed':
        assert value['executor_uid'] == 0 and value['target'] in {'wifi', 'hostapd'}
        assert type(value['interface_version']) is int and 0 < value['interface_version'] <= 2**31 - 1
    else:
        assert value['interface_version'] is None
    if value['status'] == 'root_required':
        assert value['executor_uid'] != 0 and value['target'] is not None
    elif value['status'] != 'invalid_request':
        assert value['executor_uid'] == 0 and value['target'] is not None
    if value['target'] is None:
        assert value['status'] == 'invalid_request'
    seen.add(value['status'])
    count += 1
assert count >= 90 and seen == statuses
print(f'PASS: {count} privacy-safe HAL response fixtures parsed independently')
PY
# Optional cross-language fixture export; these are synthetic responses only.
if [[ $# -gt 0 ]]; then
  cp "$TEST_DIR/responses.jsonl" "$1"
fi
