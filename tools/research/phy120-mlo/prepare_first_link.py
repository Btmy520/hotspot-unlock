"""Prepare an isolated single-link trial without deploying or executing it.

The generated hostapd configuration contains a fresh password. It stays in its
private session directory and is never included in stdout or session metadata.
The separately reviewed shell template owns the actual device lifecycle.
"""

from pathlib import Path
import json
import os
import secrets
import sys
import uuid


BASE = Path(__file__).resolve().parent
TEMPLATE = BASE / "first_link.sh.in"


def write_new_private(path: Path, content: str) -> None:
    """Create a new file as 0600 before any potentially secret bytes are written."""
    descriptor = os.open(
        path,
        os.O_WRONLY | os.O_CREAT | os.O_EXCL | os.O_NOFOLLOW | os.O_CLOEXEC,
        0o600,
    )
    try:
        os.fchmod(descriptor, 0o600)
        with os.fdopen(descriptor, "w", encoding="utf-8", closefd=False) as stream:
            stream.write(content)
            stream.flush()
            os.fsync(descriptor)
    finally:
        os.close(descriptor)


def configuration(interface: str, session: str, session_id: str) -> str:
    """Build only the first 5 GHz, 80 MHz link with a fresh test credential."""
    password = secrets.token_hex(16)
    return f"""interface={interface}
driver=nl80211
ctrl_interface={session}/link-a
ssid=HU-MLO-Test-{session_id[:8]}
hw_mode=a
channel=36
ieee80211n=1
ht_capab=[HT40+]
ieee80211ac=1
vht_oper_chwidth=1
vht_oper_centr_freq_seg0_idx=42
ieee80211ax=1
he_oper_chwidth=1
he_oper_centr_freq_seg0_idx=42
ieee80211be=1
eht_oper_chwidth=1
eht_oper_centr_freq_seg0_idx=42
mld_ap=1
mld_id=17
wpa=2
wpa_key_mgmt=SAE SAE-EXT-KEY
rsn_pairwise=CCMP
ieee80211w=2
sae_pwe=2
wpa_passphrase={password}
"""


def render_script(stage: str, session: str, interface: str) -> str:
    """Substitute fixed generated identifiers into the independently reviewed script."""
    script = TEMPLATE.read_text(encoding="utf-8")
    replacements = {"@STAGE@": stage, "@SESSION@": session, "@IFACE@": interface}
    for marker, value in replacements.items():
        if script.count(marker) != 1:
            raise ValueError("Unexpected shell-template placeholder count")
        script = script.replace(marker, value)
    return script


def publish_metadata(metadata: dict[str, object]) -> None:
    """Atomically update the non-sensitive pointer after both session files exist."""
    temporary = BASE / f".current-session-{metadata['id']}.tmp"
    write_new_private(temporary, json.dumps(metadata, indent=2) + "\n")
    os.replace(temporary, BASE / "current-session.json")


def prepare_session() -> dict[str, object]:
    """Create reviewable local inputs; no subprocess, ADB, or device I/O occurs."""
    session_id = str(uuid.uuid4())
    interface = "hu_mlo" + str(secrets.randbelow(900_000) + 100_000)
    stage = "/data/local/tmp/hu-mlo-" + session_id
    session = "/data/vendor/wifi/hostapd/hu-mlo-" + session_id
    script = render_script(stage, session, interface)

    local = BASE / "sessions" / session_id
    local.mkdir(parents=True, mode=0o700)
    local.chmod(0o700)
    write_new_private(local / "link-a.conf", configuration(interface, session, session_id))
    write_new_private(local / "run.sh", script)

    metadata: dict[str, object] = {
        "id": session_id,
        "interface": interface,
        "stage": stage,
        "session": session,
        "local": str(local),
        "scope": "single_5g_mld_link_attempt",
        "channel": 36,
        "width_mhz": 80,
        "mld_id": 17,
    }
    publish_metadata(metadata)
    return metadata


def main() -> int:
    try:
        metadata = prepare_session()
    except (OSError, ValueError):
        # Never log the generated configuration, credential or exception payload.
        print("Session preparation failed; inspect local private files before retrying.", file=sys.stderr)
        return 1
    print(json.dumps(metadata))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
