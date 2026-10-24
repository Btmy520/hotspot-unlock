"""Sanitize four fixed SBS probes without turning incomplete evidence into a state.

The firmware words have different meanings: ``initial_fw`` is an initialization
input, ``current_fw`` is a driver cache, and ``supported`` is the driver's
combined capability result. None demonstrates simultaneous radio operation.
"""

from __future__ import annotations

import re


FIELDS = {
    "init_before": {"policy_sbs", "initial_fw", "current_fw"},
    "init_after": {"policy_sbs", "initial_fw", "current_fw"},
    "capable_snapshot": {"policy_sbs", "current_fw"},
    "capable_ret": {"supported"},
}
SUMMARY_FIELDS = {
    "policy_values": "policy_sbs",
    "initial_fw_bit26_values": "initial_fw_bit26",
    "current_fw_bit26_values": "current_fw_bit26",
    "capability_values": "supported",
}
LOSS_FIELDS = ("overrun", "commit overrun", "dropped events")
STAT_FIELDS = ("entries", *LOSS_FIELDS)

# Prefixes are parsed only to recognize a complete trace record. They are never
# copied to the result; this includes task/PID, CPU, time, symbol, and addresses.
RECORD = re.compile(
    r"^\s*.+?-\d+\s+(?:\(\s*\d+\)\s+)?\[(\d+)\]\s+\S+\s+"
    r"\d+\.\d+:\s+(?:([A-Za-z_][A-Za-z_0-9]*)[:/])?"
    r"([A-Za-z_][A-Za-z_0-9]*):\s*(.*)$"
)
NUMBER = re.compile(r"(?:0x[0-9a-fA-F]+|[0-9]+)\Z")
FIELD = re.compile(r"([A-Za-z_][A-Za-z_0-9]*)=(\S+)\Z")


def _trace_records(trace: str, group: str) -> tuple[list[dict], int, set[int]]:
    events, rejected, cpus = [], 0, set()
    for line in trace.splitlines():
        if not line.strip() or line.lstrip().startswith("#"):
            continue
        match = RECORD.fullmatch(line)
        if not match or match[2] not in (None, group) or match[3] not in FIELDS:
            rejected += 1
            continue
        payload = re.sub(r"^\([^()\r\n]*\)\s*", "", match[4], count=1)
        values = {}
        valid = True
        for token in payload.split():
            field = FIELD.fullmatch(token)
            if not field or field[1] not in FIELDS[match[3]] or field[1] in values:
                valid = False
                break
            key, raw = field.groups()
            if not NUMBER.fullmatch(raw):
                valid = False
                break
            value = int(raw, 16 if raw.startswith("0x") else 10)
            upper = 1 if key in ("policy_sbs", "supported") else 2**32 - 1
            if value > upper:
                valid = False
                break
            values[key] = value
        if not valid or set(values) != FIELDS[match[3]]:
            rejected += 1
            continue
        event = {"event": match[3], **values}
        for word in ("initial_fw", "current_fw"):
            if word in values:
                event[word + "_bit26"] = (values[word] >> 26) & 1
        events.append(event)
        cpus.add(int(match[1]))
    return events, rejected, cpus


def _stats_valid(trace: str, per_cpu_stats: dict[str, str],
                 event_count: int, observed_cpus: set[int]) -> bool:
    headers = re.findall(
        r"^#\s*entries-in-buffer/entries-written:\s*(\d+)/(\d+)\s+#P:(\d+)\s*$",
        trace, re.MULTILINE,
    )
    if len(headers) != 1:
        return False
    entries, written, cpu_count = map(int, headers[0])
    if cpu_count < 1 or entries != written or entries != event_count:
        return False
    cpu_entries = {}
    for label, contents in per_cpu_stats.items():
        cpu = re.fullmatch(r"(?:cpu)?([0-9]+)", label)
        if not cpu or int(cpu[1]) in cpu_entries:
            return False
        values = {}
        for line in contents.splitlines():
            key, separator, value = line.partition(":")
            key = key.strip()
            if key not in STAT_FIELDS:
                continue
            if not separator or key in values or not re.fullmatch(r"\s*[0-9]+\s*", value):
                return False
            values[key] = int(value)
        if set(values) != set(STAT_FIELDS) or any(values[key] for key in LOSS_FIELDS):
            return False
        cpu_entries[int(cpu[1])] = values["entries"]
    return (set(cpu_entries) == set(range(cpu_count))
            and observed_cpus <= set(cpu_entries)
            and sum(cpu_entries.values()) == entries)


def _profiles_valid(profile: str, group: str) -> bool:
    seen = set()
    for line in profile.splitlines():
        if not line.strip():
            continue
        tokens = line.split()
        identity = tokens[0]
        event = identity.removeprefix(group + "/")
        if event not in FIELDS:
            # Other groups may have their own active probes. Their values are
            # unrelated to this isolated instance and are not exported.
            continue
        if (event in seen or len(tokens) != 3
                or any(not re.fullmatch(r"[0-9]+", item) for item in tokens[1:])
                or int(tokens[2]) != 0):
            return False
        seen.add(event)
    return seen == set(FIELDS)


def parse_phase(*, trace: str, per_cpu_stats: dict[str, str],
                kprobe_profile: str, capture_marker: str,
                capture_ok: bool, group: str) -> dict:
    """Return only approved numeric observations, plus explicit capture quality.

    ``capture_ok`` means every host-side fetch succeeded. ``capture_marker``
    must be ``captured`` only after device-side trace/stats/profile reads all
    succeeded. Supply all CPU stats files separately, keyed by ``cpu0`` etc.
    A quality failure leaves counts and summary unknown (``None``). With a
    valid capture, an unobserved field remains an empty list, including the
    expected absence of ``init_after`` when policy is zero.
    """
    if not re.fullmatch(r"[A-Za-z_][A-Za-z_0-9]*", group):
        raise ValueError("invalid probe group")
    events, rejected, cpus = _trace_records(trace, group)
    quality_ok = (
        capture_ok is True and capture_marker.strip() == "captured"
        and rejected == 0
        and _stats_valid(trace, per_cpu_stats, len(events), cpus)
        and _profiles_valid(kprobe_profile, group)
    )
    counts = ({event: sum(item["event"] == event for item in events)
               for event in FIELDS} if quality_ok else None)
    summary = {
        label: (sorted({event[field] for event in events if field in event})
                if quality_ok else None)
        for label, field in SUMMARY_FIELDS.items()
    }
    return {"quality_ok": quality_ok, "rejected_lines": rejected,
            "events": events, "counts": counts, "summary": summary}
