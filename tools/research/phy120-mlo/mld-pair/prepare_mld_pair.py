"""Prepare a private two-netdev common-AP-MLD trial; never execute it.

The generated configurations share one MLD identity (``mld_id=17``) and one ESS
(SSID/credential), while each link gets its own netdev and control directory.
They contain a fresh test credential and stay in a mode-0700 session directory;
nothing sensitive is printed or written to metadata.
"""

from pathlib import Path
import json
import os
import secrets
import sys
import uuid


BASE = Path(__file__).resolve().parent
SCOPE = "two_netdev_common_ap_mld"
MLD_ID = 17


def write_private(path: Path, content: str) -> None:
    """Create a mode-0600 file before writing any potentially secret bytes."""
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


def configuration(
    interface: str,
    control: str,
    channel: int,
    center: int,
    width: int,
    ssid: str,
    password: str,
    mld_addr: str | None = None,
) -> str:
    """Build one EHT link that joins the shared AP MLD."""
    if width == 80:
        ht_capab = "ht_capab=[HT40+]\n"
        vht_width, vht_center = 1, center
        he_width, he_center = 1, center
        eht_width, eht_center = 1, center
    elif width == 20:
        ht_capab = ""
        vht_width, vht_center = 0, channel
        he_width, he_center = 0, channel
        eht_width, eht_center = 0, channel
    else:
        raise ValueError("unsupported width")
    return f"""interface={interface}
driver=nl80211
ctrl_interface={control}
ssid={ssid}
hw_mode=a
channel={channel}
ieee80211n=1
{ht_capab}ieee80211ac=1
vht_oper_chwidth={vht_width}
vht_oper_centr_freq_seg0_idx={vht_center}
ieee80211ax=1
he_oper_chwidth={he_width}
he_oper_centr_freq_seg0_idx={he_center}
ieee80211be=1
eht_oper_chwidth={eht_width}
eht_oper_centr_freq_seg0_idx={eht_center}
mld_ap=1
mld_id={MLD_ID}
{"mld_addr=" + mld_addr if mld_addr else ""}
wpa=2
wpa_key_mgmt=SAE SAE-EXT-KEY
rsn_pairwise=CCMP
ieee80211w=2
sae_pwe=2
wpa_passphrase={password}
"""


def render_script(stage: str, session: str, interface_a: str, interface_b: str) -> str:
    """Substitute fixed generated identifiers into the reviewed shell template."""
    template = (BASE / "mld_pair.sh.in").read_text(encoding="utf-8")
    replacements = {
        "@STAGE@": stage,
        "@SESSION@": session,
        "@IFACE_A@": interface_a,
        "@IFACE_B@": interface_b,
        "@PHYDEV@": "phy0",
    }
    for marker, value in replacements.items():
        if template.count(marker) != 1:
            raise ValueError("Unexpected shell-template placeholder count")
        template = template.replace(marker, value)
    return template


def prepare_session(width_b: int = 80, explicit_mld_addr: bool = False) -> dict[str, object]:
    """Create reviewable local inputs; no subprocess, ADB, or device I/O occurs."""
    session_id = str(uuid.uuid4())
    suffix = secrets.token_hex(3)
    interface_a, interface_b = "hu_mla" + suffix, "hu_mlb" + suffix
    stage = "/data/local/tmp/hu-mlo-" + session_id
    session = "/data/vendor/wifi/hostapd/hu-mlo-" + session_id
    script = render_script(stage, session, interface_a, interface_b)

    sessions = BASE / "sessions"
    sessions.mkdir(mode=0o700, exist_ok=True)
    sessions.chmod(0o700)
    local = sessions / session_id
    local.mkdir(mode=0o700)
    local.chmod(0o700)

    ssid = "HU-MLD-" + secrets.token_hex(5)
    password = secrets.token_hex(16)
    mld_addr = None
    if explicit_mld_addr:
        octets = [0x02] + [secrets.randbelow(256) for _ in range(5)]
        mld_addr = ":".join(f"{octet:02x}" for octet in octets)
    config_a = configuration(interface_a, f"{session}/mld-a", 36, 42, 80, ssid, password, mld_addr)
    config_b = configuration(interface_b, f"{session}/mld-b", 149, 155, width_b, ssid, password, mld_addr)
    write_private(local / "mld-a.conf", config_a)
    write_private(local / "mld-b.conf", config_b)
    write_private(local / "run.sh", script)

    metadata: dict[str, object] = {
        "id": session_id,
        "interface_a": interface_a,
        "interface_b": interface_b,
        "stage": stage,
        "session": session,
        "local": str(local),
        "scope": SCOPE,
        "channel_a": 36,
        "channel_b": 149,
        "width_mhz": 80,
        "width_b_mhz": width_b,
        "mld_id": MLD_ID,
        "explicit_mld_addr": explicit_mld_addr,
    }
    write_private(local / "metadata.json", json.dumps(metadata, indent=2) + "\n")
    temporary = BASE / (".current-session-" + session_id + ".tmp")
    write_private(temporary, json.dumps(metadata, indent=2) + "\n")
    os.replace(temporary, BASE / "current-session.json")
    return metadata


def main() -> int:
    width_b = 80
    explicit_mld_addr = False
    arguments = sys.argv[1:]
    if len(arguments) >= 2 and arguments[0] == "--b-width":
        width_b = int(arguments[1])
        arguments = arguments[2:]
    if arguments == ["--explicit-mld-addr"]:
        explicit_mld_addr = True
    elif arguments:
        print("Unsupported arguments.", file=sys.stderr)
        return 1
    try:
        metadata = prepare_session(width_b, explicit_mld_addr)
    except (OSError, ValueError):
        # Never log configuration, credentials or exception payload.
        print("Preparation failed; inspect local private files before retrying.", file=sys.stderr)
        return 1
    print(json.dumps(metadata))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
