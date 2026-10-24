"""Run the supervised forced-link A/B/C matrix on a rooted PHY120.

The runner creates one temporary AP MLD link, tries the three fixed nl80211
operations, records only sanitized JSON evidence, and always attempts cleanup.
It never edits saved configuration, the vendor INI, the country code or SELinux.
"""

from __future__ import annotations

import argparse
import hashlib
import json
from pathlib import Path
import shlex
import subprocess
import sys
import uuid


BASE = Path(__file__).resolve().parent
DEVICE_DIR = "/data/adb/hu-mlo-research"
DEVICE_BINARY = DEVICE_DIR + "/hu-mlo-nl"
LOCAL_BINARY = BASE / "target/aarch64-unknown-linux-musl/release/hu-mlo-nl"
CONTROL = "/data/adb/hu-mlo/mlo-control.sh"
STATE = "/data/adb/hu-mlo/state/state.env"


def adb(serial: str, command: str, timeout: int = 30):
    return subprocess.run(
        ["adb", "-s", serial, "shell", command],
        capture_output=True, text=True, timeout=timeout, check=False,
    )


def root(serial: str, command: str, timeout: int = 30):
    return adb(serial, "su -c " + shlex.quote(command), timeout)


def last_json(text: str):
    for line in reversed(text.splitlines()):
        line = line.strip()
        if line.startswith("{") and line.endswith("}"):
            try:
                return json.loads(line)
            except json.JSONDecodeError:
                return None
    return None


def run_json(serial: str, command: str, timeout: int = 30):
    result = root(serial, command, timeout)
    return result, last_json(result.stdout)


def deploy(serial: str) -> dict:
    if not LOCAL_BINARY.is_file():
        raise RuntimeError("binary_missing")
    digest = hashlib.sha256(LOCAL_BINARY.read_bytes()).hexdigest()
    push = subprocess.run(
        ["adb", "-s", serial, "push", str(LOCAL_BINARY), "/data/local/tmp/hu-mlo-nl.tmp"],
        capture_output=True, text=True, timeout=60, check=False,
    )
    if push.returncode != 0:
        raise RuntimeError("upload_failed")
    command = (
        f"set -e; mkdir -p {DEVICE_DIR}; chmod 700 {DEVICE_DIR}; "
        f"cp /data/local/tmp/hu-mlo-nl.tmp {DEVICE_BINARY}; "
        f"chmod 700 {DEVICE_BINARY}; rm -f /data/local/tmp/hu-mlo-nl.tmp; "
        f"sha256sum {DEVICE_BINARY}"
    )
    result = root(serial, command, 30)
    if result.returncode != 0 or digest not in result.stdout:
        raise RuntimeError("deploy_failed")
    return {"sha256": digest}


def matrix(serial: str, run: Path) -> dict:
    evidence = {}
    state = {}
    b_iface = "hmlob" + uuid.uuid4().hex[:8]
    b_created = False
    b_index = None
    b_add_attempted = False
    c_add_attempted = False
    start = None

    def save(name: str, value) -> None:
        evidence[name] = value
        (run / (name + ".json")).write_text(json.dumps(value, indent=2) + "\n", encoding="utf-8")

    try:
        baseline = root(serial, "pidof hostapd; /data/local/tmp/wifi7core links --json", 20)
        save("baseline", {"pidof": baseline.stdout.splitlines()[:1], "exit": baseline.returncode})

        start, started = run_json(serial, CONTROL + " start", 120)
        save("start", started or {"raw_exit": start.returncode})
        if not started or started.get("status") != "started":
            raise RuntimeError("start_failed")
        a_iface = started["iface"]
        a_index = started["ifindex"]
        wiphy = started["wiphy"]
        state["a_ifindex"] = a_index

        state_result = root(serial, f". {shlex.quote(STATE)}; "
                                   f"/vendor/bin/hostapd_cli -p \"$SESSION/link-a\" -i \"$INTERFACE\" status "
                                   f"| awk -F= '$1==\"mld_addr[0]\" {{print $2}}'", 20)
        mld_addr = state_result.stdout.strip()
        if not mld_addr:
            raise RuntimeError("mld_addr_missing")
        save("link0", {"iface": a_iface, "ifindex": a_index, "wiphy": wiphy})

        get_a, a_before = run_json(serial, f"{DEVICE_BINARY} get {a_index} {wiphy}", 20)
        save("get_a_before", a_before or {"raw_exit": get_a.returncode})

        # A: create the second interface with explicit MLD attributes.
        new_ap, new_ap_json = run_json(
            serial,
            f"{DEVICE_BINARY} new-ap --ifname {b_iface} --wiphy {wiphy} --mld-addr {mld_addr} --link-id 1",
            30,
        )
        save("new_ap", new_ap_json or {"raw_exit": new_ap.returncode})
        exists = root(serial, f"if [ -e /sys/class/net/{b_iface} ]; then echo present; fi", 20)
        b_created = "present" in exists.stdout
        if not b_created:
            # Fallback: a plain AP netdev keeps B/C measurable when A is rejected.
            fallback = root(serial, f"/system/bin/iw phy phy{wiphy} interface add {b_iface} type __ap", 20)
            save("new_ap_fallback", {"exit": fallback.returncode})
            exists = root(serial, f"if [ -e /sys/class/net/{b_iface} ]; then echo present; fi", 20)
            b_created = "present" in exists.stdout
        if not b_created:
            raise RuntimeError("second_interface_missing")
        b_index_result = root(serial, f"cat /sys/class/net/{b_iface}/ifindex", 20)
        b_index = int(b_index_result.stdout.strip())
        up = root(serial, f"/system/bin/ip link set dev {b_iface} up", 20)
        save("b_up", {"exit": up.returncode})
        b_mac_result = root(serial, f"cat /sys/class/net/{b_iface}/address", 20)
        b_mac = b_mac_result.stdout.strip()
        if not b_mac:
            raise RuntimeError("second_mac_missing")
        get_b, b_before = run_json(serial, f"{DEVICE_BINARY} get {b_index} {wiphy}", 20)
        save("get_b_before", b_before or {"raw_exit": get_b.returncode})

        # B: add link1 on the second netdev.
        b_add_attempted = True
        add_b, add_b_json = run_json(
            serial,
            f"{DEVICE_BINARY} add-link --ifindex {b_index} --link-id 1 --mld-addr {mld_addr} "
            f"--mac {b_mac} --freq 5745 --width 3 --center 5775",
            30,
        )
        save("add_link_b", add_b_json or {"raw_exit": add_b.returncode})
        get_a2, a_after_b = run_json(serial, f"{DEVICE_BINARY} get {a_index} {wiphy}", 20)
        save("get_a_after_b", a_after_b or {"raw_exit": get_a2.returncode})
        get_b2, b_after_b = run_json(serial, f"{DEVICE_BINARY} get {b_index} {wiphy}", 20)
        save("get_b_after_b", b_after_b or {"raw_exit": get_b2.returncode})

        # C: add link1 on the first netdev with complete channel attributes.
        c_add_attempted = True
        add_c, add_c_json = run_json(
            serial,
            f"{DEVICE_BINARY} add-link --ifindex {a_index} --link-id 1 --mld-addr {mld_addr} "
            f"--mac {b_mac} --freq 5745 --width 3 --center 5775",
            30,
        )
        save("add_link_a", add_c_json or {"raw_exit": add_c.returncode})
        get_a3, a_after_c = run_json(serial, f"{DEVICE_BINARY} get {a_index} {wiphy}", 20)
        save("get_a_after_c", a_after_c or {"raw_exit": get_a3.returncode})
        get_b3, b_after_c = run_json(serial, f"{DEVICE_BINARY} get {b_index} {wiphy}", 20)
        save("get_b_after_c", b_after_c or {"raw_exit": get_b3.returncode})

        dmesg = root(serial, "dmesg | tail -n 200", 20)
        safe = [
            line for line in dmesg.stdout.splitlines()
            if any(token in line.lower() for token in ("mlo", "mld", "add_link", "vdev"))
        ]
        save("dmesg", safe[-40:])
        return {"status": "completed", "a_iface": a_iface, "b_iface": b_iface,
                "a_ifindex": a_index, "b_ifindex": b_index, "wiphy": wiphy}
    except Exception as failure:
        save("error", {"type": type(failure).__name__, "reason": str(failure)})
        return {"status": "failed", "reason": str(failure), "b_iface": b_iface, "b_ifindex": b_index}
    finally:
        # Remove link1 from either interface, then the second interface, then link0.
        if b_index is not None and b_add_attempted:
            root(serial, f"{DEVICE_BINARY} del-link --ifindex {b_index} --link-id 1", 20)
        if c_add_attempted:
            root(serial, f"{DEVICE_BINARY} del-link --ifindex {state.get('a_ifindex', 0)} --link-id 1", 20)

        if b_created:
            root(serial, f"{DEVICE_BINARY} del-iface --ifindex {b_index}", 20)
            root(serial, f"if [ -e /sys/class/net/{b_iface} ]; then /system/bin/iw dev {b_iface} del; fi", 20)
        if start is not None:
            stop, stopped = run_json(serial, CONTROL + " stop", 60)
            save("stop", stopped or {"raw_exit": stop.returncode})
        final = root(serial, "pidof hostapd; /data/local/tmp/wifi7core links --json", 20)
        save("final", {"pidof": final.stdout.splitlines()[:1], "exit": final.returncode})


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True)
    arguments = parser.parse_args(argv)
    runs = BASE / "checks/runs"
    runs.mkdir(parents=True, exist_ok=True, mode=0o700)
    run = runs / str(uuid.uuid4())
    run.mkdir(mode=0o700)
    summary = {"status": "failed"}
    try:
        summary["deploy"] = deploy(arguments.serial)
        summary.update(matrix(arguments.serial, run))
    except Exception as failure:
        summary["reason"] = str(failure)
    (run / "summary.json").write_text(json.dumps(summary, indent=2) + "\n", encoding="utf-8")
    print(json.dumps({"run": str(run), **summary}, indent=2))
    return 0 if summary.get("status") == "completed" else 1


if __name__ == "__main__":
    raise SystemExit(main())
