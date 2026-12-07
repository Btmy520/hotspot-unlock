#!/usr/bin/env bash
# Host-only Android 12/14/16 reflection & schema-v1 JSON contract tests for SoftApControlBridge.
set -euo pipefail

PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
TEST_DIR="$(mktemp -d)"
trap 'rm -rf "$TEST_DIR"' EXIT

BRIDGE="$PROJECT_DIR/binderbridge/src/com/btmy/wifi7hotspot/binderbridge"
TESTS="$PROJECT_DIR/binderbridge/test/com/btmy/wifi7hotspot/binderbridge"

javac --release 17 -Xlint:all -Werror -d "$TEST_DIR/classes" \
  "$BRIDGE/SoftApControlBridge.java" \
  "$TESTS/SoftApControlBridgeTest.java"

java -cp "$TEST_DIR/classes" com.btmy.wifi7hotspot.binderbridge.SoftApControlBridgeTest > "$TEST_DIR/responses.jsonl"

python3 - "$TEST_DIR/responses.jsonl" <<'PY'
import json, sys

ops_seen = set()
tiers_seen = set()
error_kinds = set()
count = 0

for line in open(sys.argv[1], encoding="utf-8"):
    assert "PRIVATE_" not in line, f"secret leaked in response: {line}"
    obj = json.loads(line)
    assert obj["schema_version"] == 1
    op = obj["op"]
    status = obj["status"]
    assert op in {"probe_api", "apply", "stop"}
    assert status in {"ok", "error"}
    ops_seen.add(op)
    if op == "probe_api":
        assert status == "ok"
        for flag in (
            "wifi_service",
            "tethering_service",
            "ieee80211ax_setter",
            "ieee80211be_setter",
            "max_bandwidth_setter",
            "allowed_acs_channels_setter",
            "tethering_request_builder",
            "tethering_request_inline_softap",
            "tethering_parcel_uid_field",
        ):
            assert type(obj[flag]) is bool, f"missing boolean {flag}"
    elif status == "ok":
        assert type(obj["tether_code"]) is int
        assert type(obj["ap_state"]) is int
        if op == "apply":
            assert obj["fallback_tier"] in {1, 2, 3}
            tiers_seen.add(obj["fallback_tier"])
    else:
        assert type(obj["error_kind"]) is str and obj["error_kind"]
        assert type(obj["detail"]) is str and obj["detail"]
        error_kinds.add(obj["error_kind"])
    count += 1

assert ops_seen == {"probe_api", "apply", "stop"}, f"missing ops: {ops_seen}"
assert tiers_seen == {1, 2, 3}, f"missing fallback tiers: {tiers_seen}"
for expected_kind in ("unsupported", "tether_rejected", "root_required", "invalid_request", "service_unavailable"):
    assert expected_kind in error_kinds, f"missing error_kind: {expected_kind}"

print(f"PASS: {count} multi-SDK SoftApControlBridge JSON responses verified")
PY
