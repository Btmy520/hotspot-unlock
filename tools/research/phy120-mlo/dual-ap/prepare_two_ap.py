"""Prepare a private, independent dual-5-GHz-AP control; never execute it."""

import json
import os
from pathlib import Path
import secrets
import sys
import uuid


BASE = Path(__file__).resolve().parent
SCOPE = "independent_dual_5g_ap_control"


def write_private(path: Path, content: str) -> None:
    """Create mode 0600 before writing, refusing existing files and symlinks."""
    fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL | os.O_NOFOLLOW, 0o600)
    try:
        os.fchmod(fd, 0o600)
        with os.fdopen(fd, "w", encoding="utf-8", closefd=False) as stream:
            stream.write(content)
            stream.flush()
            os.fsync(fd)
    finally:
        os.close(fd)


def configuration(interface: str, control: str, channel: int, ssid: str, password: str) -> str:
    """Explicit non-MLO hostapd configuration; vendor adapter flags are unknown."""
    return f"""interface={interface}
driver=nl80211
ctrl_interface={control}
ssid={ssid}
hw_mode=a
channel={channel}
ieee80211n=1
ieee80211ac=1
vht_oper_chwidth=0
vht_oper_centr_freq_seg0_idx={channel}
ieee80211ax=1
he_oper_chwidth=0
he_oper_centr_freq_seg0_idx={channel}
ieee80211be=0
mld_ap=0
wpa=2
wpa_key_mgmt=SAE
rsn_pairwise=CCMP
ieee80211w=2
sae_pwe=2
wpa_passphrase={password}
"""


def prepare_session() -> dict[str, object]:
    session_id = str(uuid.uuid4())
    suffix = secrets.token_hex(4)
    interface_a, interface_b = "hu_a" + suffix, "hu_b" + suffix
    # NativeSessionGuard deliberately accepts only its established session prefix.
    stage = "/data/local/tmp/hu-mlo-" + session_id
    session = "/data/vendor/wifi/hostapd/hu-mlo-" + session_id
    script = (BASE / "two_ap.sh.in").read_text(encoding="utf-8")
    replacements = {"@STAGE@": stage, "@SESSION@": session,
                    "@IFACE_A@": interface_a, "@IFACE_B@": interface_b}
    for marker, value in replacements.items():
        if script.count(marker) != 1:
            raise ValueError("Unexpected template placeholder count")
        script = script.replace(marker, value)

    sessions = BASE / "sessions"
    sessions.mkdir(mode=0o700, exist_ok=True)
    sessions.chmod(0o700)
    local = sessions / session_id
    local.mkdir(mode=0o700)
    password = secrets.token_hex(16)
    for side, interface, channel in (("a", interface_a, 36), ("b", interface_b, 149)):
        # Each SSID is fresh and stays private, as does the shared fresh credential.
        ssid = "HU-AP-" + side.upper() + "-" + secrets.token_hex(6)
        config = configuration(interface, f"{session}/ap-{side}", channel, ssid, password)
        write_private(local / f"ap-{side}.conf", config)
    write_private(local / "run.sh", script)
    metadata: dict[str, object] = {
        "id": session_id, "stage": stage, "session": session, "local": str(local),
        "interface_a": interface_a, "interface_b": interface_b,
        "channel_a": 36, "channel_b": 149, "width": 20,
        "scope": SCOPE,
    }
    write_private(local / "metadata.json", json.dumps(metadata, indent=2) + "\n")
    temporary = BASE / (".current-session-" + session_id + ".tmp")
    write_private(temporary, json.dumps(metadata, indent=2) + "\n")
    os.replace(temporary, BASE / "current-session.json")
    return metadata


def main() -> int:
    try:
        metadata = prepare_session()
    except (OSError, ValueError):
        print("Preparation failed; inspect private local files before retrying.", file=sys.stderr)
        return 1
    print(json.dumps(metadata))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
