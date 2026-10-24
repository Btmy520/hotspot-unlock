"""Assess saved MLO trial evidence without contacting or changing a device.

Command acceptance, native state, kernel channel observations, and cleanup are
separate claims. No result from this script establishes client MLO or HBS.
Missing files and files from another ifindex never count as successful evidence.
"""

from __future__ import annotations

import argparse
import json
import re
from pathlib import Path
from typing import Any


BASE = Path(__file__).resolve().parent
CASES = ("single-link-success", "dual-settle-window", "dual-20mhz")
MAX_FILE_BYTES = 131_072
WIDTH_ENUM = {20: 1, 40: 2, 80: 3}
NATIVE_STATES = {"UNINITIALIZED", "DISABLED", "COUNTRY_UPDATE", "ACS", "HT_SCAN", "DFS", "ENABLED"}
STATUS_KEYS = {
    "state", "freq", "channel", "secondary_channel", "vht_oper_chwidth",
    "he_oper_chwidth", "eht_oper_chwidth", "vht_oper_centr_freq_seg0_idx",
    "mld_id[0]", "mld_link_id[0]",
}


def _unique_object(pairs: list[tuple[str, Any]]) -> dict[str, Any]:
    result: dict[str, Any] = {}
    for key, value in pairs:
        if key in result:
            raise ValueError("duplicate JSON field")
        result[key] = value
    return result


def read_text(path: Path) -> str | None:
    """Read only bounded, existing local files; never include raw data in errors."""
    try:
        if path.is_symlink() or path.stat().st_size > MAX_FILE_BYTES:
            return None
        return path.read_text(encoding="utf-8")
    except (OSError, UnicodeError):
        return None


def read_json(path: Path) -> dict[str, Any]:
    try:
        value = json.loads(read_text(path) or "", object_pairs_hook=_unique_object)
        return value if isinstance(value, dict) else {}
    except (ValueError, TypeError):
        return {}


def parse_status(text: str | None) -> dict[str, Any]:
    """Retain only typed fields; never propagate addresses, SSIDs or passwords."""
    result: dict[str, Any] = {}
    if text is None:
        return result
    for line in text.splitlines():
        key, separator, value = line.partition("=")
        if not separator or key not in STATUS_KEYS:
            continue
        if key in result:
            return {}
        if key == "state":
            if value not in NATIVE_STATES:
                return {}
            result[key] = value
        elif re.fullmatch(r"-?[0-9]{1,9}", value):
            result[key] = int(value)
        else:
            return {}
    return result


def read_case(directory: Path, *, prefer_verified: bool = True) -> dict[str, Any]:
    """Prefer the recaptured run directory, never filling its gaps from archives."""
    archive = directory
    legacy_metadata = read_json(directory / "first-link-session.json")
    run_id = legacy_metadata.get("id", "")
    if (prefer_verified and isinstance(run_id, str)
            and re.fullmatch(r"[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}", run_id)):
        canonical = directory.parent / "verified-runs" / run_id
        if canonical.is_dir():
            directory = canonical
    canonical = (directory / "metadata.json").is_file()
    manifest = read_json(directory / "collection.json") if canonical else {}
    metadata = read_json(directory / "metadata.json") if canonical else legacy_metadata
    identity_valid = not canonical or metadata.get("id") == directory.name
    names = {"session.json": "metadata.json", "result.json": "guard.json", "after.json": "after.json"}

    def source(suffix: str) -> Path | None:
        if not identity_valid:
            return None
        if not canonical:
            return directory / ("first-link-" + suffix)
        if suffix in names:
            return directory / names[suffix]
        entry = manifest.get(suffix)
        if not isinstance(entry, dict) or entry.get("present") is not True:
            return None
        return directory / suffix

    def text(suffix: str) -> str | None:
        path = source(suffix)
        return read_text(path) if path else None

    def document(suffix: str) -> dict[str, Any]:
        path = source(suffix)
        return read_json(path) if path else {}

    raw_index = (text("owned-ifindex") or "").strip()
    index = int(raw_index) if re.fullmatch(r"[1-9][0-9]{0,9}", raw_index) else None
    limitations = []
    if canonical and archive != directory and any(
        (archive / ("first-link-" + suffix)).is_file() and source(suffix) is None
        for suffix in ("poll-safe.out", "status-a-safe.out", "status-b-safe.out",
                       "kernel-dual-safe.out", "kernel-dual-second-safe.out")
    ):
        limitations.append("historical_flat_directory_contained_unattributed_files")
    return {
        "source": "verified_run_recapture" if canonical else "legacy_archive",
        "collection_limitations": limitations,
        "session": document("session.json"),
        "result": document("result.json"),
        "after": document("after.json"),
        "ifindex": index,
        "commands": {key: text(suffix) for key, suffix in (
            ("add_a", "add.out"), ("enable_a", "enable.out"),
            ("add_b", "add-b.out"), ("enable_b", "enable-b.out"),
        )},
        "initial_native": parse_status(text("status-safe.out")),
        "native_a": parse_status(text("status-a-safe.out")),
        "native_b": parse_status(text("status-b-safe.out")),
        "initial_kernel": document("kernel-safe.out"),
        "dual_kernels": [document("kernel-dual-safe.out"), document("kernel-dual-second-safe.out")],
        "poll_present": text("poll-safe.out") is not None,
    }


def event_result(result: dict[str, Any], stage: str) -> bool | None:
    """An absent or duplicated event is not affirmative evidence."""
    events = result.get("events")
    if not isinstance(events, list):
        return None
    values = [event.get("ok") for event in events
              if isinstance(event, dict) and event.get("stage") == stage]
    if len(values) != 1 or type(values[0]) is not bool:
        return None
    return values[0]


def command_result(raw: str | None, event: bool | None) -> str:
    if raw is not None and raw.strip() == "OK" and event is True:
        return "accepted"
    if raw is not None and raw.strip() == "FAIL" and event is False:
        return "rejected"
    return "not_verified"


def kernel_snapshot(document: dict[str, Any], expected_index: int | None) -> dict[str, Any]:
    """Validate trial identity before extracting any link observations."""
    rejected = {"valid": False, "reason": "missing_or_invalid_snapshot", "links": []}
    if not document:
        return rejected
    if (type(expected_index) is not int or type(document.get("ifindex")) is not int
            or document["ifindex"] != expected_index
            or type(document.get("wiphy")) is not int or document["wiphy"] != 0):
        return {**rejected, "reason": "snapshot_identity_mismatch"}
    if (document.get("schema_version") != 1 or document.get("read_only") is not True
            or document.get("operation") != "get_interface"
            or document.get("executor_uid") != 0 or document.get("status") != "observed"
            or document.get("iftype_enum") != 3
            or document.get("mlo_links_attribute_present") is not True):
        return rejected
    raw_links = document.get("links")
    if not isinstance(raw_links, list) or len(raw_links) > 16:
        return rejected
    links: list[dict[str, Any]] = []
    ids: set[int] = set()
    for link in raw_links:
        if not isinstance(link, dict):
            return rejected
        identifier = link.get("link_id")
        if type(identifier) is not int or not 0 <= identifier <= 15 or identifier in ids:
            return rejected
        ids.add(identifier)
        observed: dict[str, Any] = {"link_id": identifier}
        for field in ("frequency_mhz", "channel_width_enum", "center_frequency1_mhz"):
            value = link.get(field)
            if value is not None and type(value) is not int:
                return rejected
            observed[field] = value
        links.append(observed)
    return {"valid": True, "reason": "observed", "links": links}


def link_matches(snapshot: dict[str, Any], identifier: int, frequency: int,
                 width_mhz: int, center: int) -> bool:
    return snapshot["valid"] and any(
        link["link_id"] == identifier
        and link["frequency_mhz"] == frequency
        and link["channel_width_enum"] == WIDTH_ENUM.get(width_mhz)
        and link["center_frequency1_mhz"] == center
        for link in snapshot["links"]
    )


def native_matches(native: dict[str, Any], identifier: int, frequency: int, mld: int) -> bool:
    return (native.get("state") == "ENABLED" and native.get("freq") == frequency
            and native.get("mld_link_id[0]") == identifier and native.get("mld_id[0]") == mld)


def baseline_confirmed(after: dict[str, Any]) -> bool:
    status, links = after.get("status", {}), after.get("links", {})
    return (isinstance(status, dict) and isinstance(links, dict)
            and status.get("is_running") is False and links.get("state") == "no_ap"
            and links.get("ap_interface_count") == 0 and links.get("interfaces") == []
            and after.get("hostapd_pids") == "" and after.get("experiment_netdev_exists") is False)


def assess_case(name: str, evidence: dict[str, Any]) -> dict[str, Any]:
    session, result = evidence["session"], evidence["result"]
    dual = session.get("scope") == "dual_5g_mld_link_attempt"
    second_width = session.get("second_width_mhz", 80)
    expected_layout = (session.get("channel") == 36 and session.get("width_mhz") == 80
                       and session.get("mld_id") == 17
                       and (not dual or (session.get("second_channel") == 149 and second_width in (20, 80))))
    commands = {name: command_result(raw, event_result(result, stage))
                for name, raw, stage in (
                    ("link_a_add", evidence["commands"]["add_a"], "add"),
                    ("link_a_enable", evidence["commands"]["enable_a"], "enable"),
                    ("link_b_add", evidence["commands"]["add_b"], "add_b"),
                    ("link_b_enable", evidence["commands"]["enable_b"], "enable_b"),
                )}
    initial = kernel_snapshot(evidence["initial_kernel"], evidence["ifindex"])
    single_confirmed = (expected_layout and commands["link_a_add"] == "accepted"
                        and commands["link_a_enable"] == "accepted"
                        and native_matches(evidence["initial_native"], 0, 5180, 17)
                        and link_matches(initial, 0, 5180, 80, 5210))
    # Some old collection directories retained files when the new run stopped
    # early. Require both a reached evidence stage and matching kernel identity.
    reached_dual_capture = (dual and commands["link_b_enable"] == "accepted"
                            and event_result(result, "evidence") is True)
    snapshots = [kernel_snapshot(doc, evidence["ifindex"]) for doc in evidence["dual_kernels"]]
    dual_attributed = reached_dual_capture and all(item["valid"] for item in snapshots)
    raw_dual_present = (any(evidence["dual_kernels"]) or bool(evidence["native_a"])
                        or bool(evidence["native_b"]) or evidence["poll_present"])
    stale_or_unattributed = dual and raw_dual_present and not dual_attributed
    both_present = dual_attributed and all(
        {link["link_id"] for link in item["links"]} == {0, 1} for item in snapshots
    )
    center_b = 5745 if second_width == 20 else 5775
    both_channels = both_present and all(
        link_matches(item, 0, 5180, 80, 5210)
        and link_matches(item, 1, 5745, second_width, center_b)
        for item in snapshots
    )
    native_a = evidence["native_a"] if dual_attributed else {}
    native_b = evidence["native_b"] if dual_attributed else {}
    shared_mld = event_result(result, "shared_mld") if dual_attributed else None
    distinct_bssids = event_result(result, "distinct_link_addresses") if dual_attributed else None
    native_both = (native_matches(native_a, 0, 5180, 17) and native_matches(native_b, 1, 5745, 17))
    dual_observed = (expected_layout and single_confirmed and both_channels and native_both
                     and shared_mld is True and distinct_bssids is True)
    reasons: list[str] = []
    if not expected_layout:
        reasons.append("unsupported_or_missing_trial_layout")
    if result.get("output_valid") is not True:
        reasons.append("harness_output_invalid_or_unconfirmed")
    if single_confirmed:
        reasons.append("link_a_enabled_with_matching_kernel_channel")
    else:
        reasons.append("single_link_runtime_not_verified")
    if dual:
        if commands["link_b_enable"] == "rejected":
            reasons.append("link_b_enable_rejected")
        if stale_or_unattributed:
            reasons.append("stale_or_unattributed_evidence")
        if dual_attributed and not native_both:
            reasons.append("both_native_links_not_enabled")
        if both_present and not both_channels:
            reasons.append("two_kernel_link_records_without_two_valid_channels")
        if not dual_observed:
            reasons.append("dual_link_runtime_not_verified")
    cleanup_events = all(event_result(result, stage) is True for stage in (
        "cleanup_term", "cleanup_interface", "final_baseline"))
    after_confirmed = baseline_confirmed(evidence["after"])
    if not (cleanup_events and after_confirmed):
        reasons.append("cleanup_not_fully_confirmed")
    return {
        "case": name,
        "evidence_source": evidence.get("source", "test_fixture"),
        "collection_limitations": evidence.get("collection_limitations", []),
        "harness": {field: result.get(field) for field in (
            "script_completed", "script_exit", "output_complete", "output_valid", "adb_exit")},
        "commands": commands,
        "single_link": {
            "native_state": evidence["initial_native"].get("state"),
            "kernel": initial,
            "runtime_observed": bool(single_confirmed),
        },
        "dual_link": {
            "attempted": dual,
            "evidence_attributed": bool(dual_attributed),
            "rejected_evidence_reasons": sorted({item["reason"] for item in snapshots if not item["valid"]}) if dual else [],
            "native_states": [native_a.get("state"), native_b.get("state")],
            "shared_mld_reported": shared_mld,
            "distinct_bssids_reported": distinct_bssids,
            "two_link_records_in_both_samples": bool(both_present),
            "two_correct_channels_in_both_samples": bool(both_channels),
            "kernel_samples": snapshots if dual_attributed else [],
            "runtime_observed": bool(dual_observed),
        },
        "cleanup": {
            "events_reported_success": cleanup_events,
            "independent_after_snapshot_confirms_baseline": after_confirmed,
            "saved_configuration_bytes_unchanged": result.get("saved_configuration_bytes_unchanged") is True,
            "user_checkpoint_bytes_unchanged": result.get("user_checkpoint_bytes_unchanged") is True,
        },
        "client_mlo": "not_verified",
        "hbs": "not_verified",
        "reasons": reasons,
    }


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--checks", type=Path, default=BASE / "checks")
    parser.add_argument("--output", type=Path, default=None)
    args = parser.parse_args()
    result = {
        "schema_version": 1,
        "source": "saved_local_evidence_only",
        "hbs": "not_verified",
        "client_mlo": "not_verified",
        "cases": [assess_case(name, read_case(args.checks / name)) for name in CASES],
    }
    serialized = json.dumps(result, ensure_ascii=False, indent=2) + "\n"
    if args.output:
        args.output.write_text(serialized, encoding="utf-8")
    else:
        print(serialized, end="")


if __name__ == "__main__":
    main()
