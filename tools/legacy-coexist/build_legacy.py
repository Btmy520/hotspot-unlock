#!/usr/bin/env python3
"""Derive an isolated install identity from one verified historical APK.

This never installs or runs the APK. It changes only names/paths and checks the
packaged result again after signing. RF code and the bridge DEX stay historical.
"""

import argparse
import hashlib
import json
from pathlib import Path
import re
import subprocess
import sys
import zipfile
import xml.etree.ElementTree as ET


SOURCE_SHA256 = "bae22bffe7ab20fa7b350c9472a7a48f128edd54e9f9ada97e19bc39cf817090"
CORE_SHA256 = "26bfc323596bec92273ac6bfdea8000cd22857f746a65a82c2a95a5f57d07e0f"
BRIDGE_SHA256 = "e1a6080935cafeea00f8be210a56b67f86aa39e8caae36e7ec4ff7be06ef285b"
ORIGINAL_PACKAGE = "com.btmy.wifi7hotspot"
LEGACY_PACKAGE = ORIGINAL_PACKAGE + ".legacy"
ANDROID = "{http://schemas.android.com/apk/res/android}"
CORE_PATH_OFFSET = 0x4270
ASSET_NAMES = {
    "wifi7core": "wifi1core",
    "binderbridge.dex": "legacybridge.dex",
    "wifi7.sh": "wifi1.sh",
    "shizuku_watchdog.sh": "legacy_watchdog.sh",
    "test_6g_unlock.sh": "legacy_6g_test.sh",
}
ASSET_HASHES = {
    "wifi7core": CORE_SHA256,
    "binderbridge.dex": BRIDGE_SHA256,
    "wifi7.sh": "eff845367eab9f2b8e5d3596ed6a766623901a61fdbc9cc0eac4091a73722cf1",
    "shizuku_watchdog.sh": "c39812b533ea3c19a79846c1e19696eeee69458d9f1bed15d053086eede898ed",
    "test_6g_unlock.sh": "af86f1f863fb4bfc3a0d44eef6cd199c1bf2140a7edfa4200d207b8bf49de56c",
}
# Fixed apktool 3.0.3 decoding is part of the accepted input contract.
SMALI_PATCHES = {
    "MainActivity$21.smali": ("88242d06c592a381cd3ede8d45983e48b28a172f2d3d9a08b102bbdbf3c31027", {"wifi7core": 1}),
    "MainActivity$22.smali": ("61bba2e75122c3c788fb91223699a41aa0cfe0c9eb856fd5fde52c4ebc6b86c7", {"wifi7core": 1}),
    "MainActivity.smali": ("9db4faad218e3fc3a10fa3337ac16d0bc32aaf859a1e496e6d989a50f48de504", {"wifi7core": 1, "shizuku_watchdog.sh": 2}),
    "RadioConfig.smali": ("8fa4988262da1796b7df58f68bed52f20e6e1769d384c60a0da23118a452b5d6", {"wifi7core": 1}),
    "ShellUtils$1.smali": ("d3de08372f84459a8a2c101533263fc12a3c09aa1023476a3759f0fd1c0495b4", {key: 1 for key in ASSET_NAMES}),
}
XML_PATCHES = {
    "AndroidManifest.xml": (
        "b195b94b5b61d0289624bd846e952c001b59e5ed45bfaab3326380624648f655",
        {
            'package="com.btmy.wifi7hotspot"': 'package="com.btmy.wifi7hotspot.legacy"',
            'android:authorities="com.btmy.wifi7hotspot.shizuku"': 'android:authorities="com.btmy.wifi7hotspot.legacy.shizuku"',
            'android:name=".MainActivity"': 'android:name="com.btmy.wifi7hotspot.MainActivity"',
        },
    ),
    "res/values/strings.xml": (
        "0692e5b033b5bec5f444e67c4a884efbda7f165f643df166f12a01cede198b4c",
        {'<string name="app_name">Wi-Fi 7 Turbo Hotspot</string>': '<string name="app_name">Wi-Fi7 Legacy1.0</string>'},
    ),
    "res/values-zh/strings.xml": (
        "1aca8b3f251fcc93b1224a8a47f7f8e15f5665040dd945c2ce97e86213de1170",
        {'<string name="app_name">Wi-Fi 7 极速热点</string>': '<string name="app_name">Wi-Fi7原版1.0</string>'},
    ),
}


def digest(data):
    return hashlib.sha256(data).hexdigest()


def require(condition, message):
    if not condition:
        raise ValueError(message)


def checked_replace(data, old, new, count):
    """Check the entire occurrence count before a single substitution."""
    old, new = old.encode(), new.encode()
    require(data.count(old) == count, f"Unexpected count for {old!r}: expected {count}, got {data.count(old)}")
    require(new not in data, f"Replacement already present: {new!r}")
    return data.replace(old, new)


def patch_core(original):
    require(digest(original) == CORE_SHA256, "Unknown core SHA-256")
    old = b"/data/local/tmp/binderbridge.dex"
    new = b"/data/local/tmp/legacybridge.dex"
    require(len(old) == len(new), "Core replacement must preserve ELF length")
    require(original.count(old) == 1, "Core bridge path must occur exactly once")
    require(original.find(old) == CORE_PATH_OFFSET, "Unexpected core bridge path offset")
    patched = original[:CORE_PATH_OFFSET] + new + original[CORE_PATH_OFFSET + len(old):]
    require(len(patched) == len(original), "ELF size changed")
    require(patched[:CORE_PATH_OFFSET] == original[:CORE_PATH_OFFSET], "Unexpected ELF prefix change")
    require(patched[CORE_PATH_OFFSET + len(old):] == original[CORE_PATH_OFFSET + len(old):], "Unexpected ELF suffix change")
    return patched


def file_map(root):
    return {str(p.relative_to(root)): digest(p.read_bytes()) for p in sorted(root.rglob("*")) if p.is_file()}


def patch_tree(root):
    """Validate every intended change first, then apply the complete patch set."""
    planned = {}
    operations = []
    for name, (expected_hash, replacements) in XML_PATCHES.items():
        original = (root / name).read_bytes()
        require(digest(original) == expected_hash, f"Unknown decoded XML: {name}")
        patched = original
        for old, new in replacements.items():
            patched = checked_replace(patched, old, new, 1)
            operations.append({"file": name, "old": old, "new": new, "count": 1})
        planned[name] = patched

    expected_smali_paths = set()
    for name, (expected_hash, counts) in SMALI_PATCHES.items():
        relative = f"smali/com/btmy/wifi7hotspot/{name}"
        expected_smali_paths.add(relative)
        original = (root / relative).read_bytes()
        require(digest(original) == expected_hash, f"Unknown decoded smali: {relative}")
        patched = original
        # All occurrences must be in string constants; never alter class or method names.
        for line in original.decode().splitlines():
            if any(old in line for old in ASSET_NAMES):
                require(re.match(r'\s*const-string(?:/jumbo)?\s+\w+,\s+"', line) is not None,
                        f"Asset token outside const-string: {relative}")
        for old, count in counts.items():
            patched = checked_replace(patched, old, ASSET_NAMES[old], count)
            operations.append({"file": relative, "old": old, "new": ASSET_NAMES[old], "count": count})
        planned[relative] = patched
    observed_smali_paths = {
        str(p.relative_to(root)) for p in root.rglob("*.smali")
        if any(old.encode() in p.read_bytes() for old in ASSET_NAMES)
    }
    require(observed_smali_paths == expected_smali_paths, "Unexpected asset references in decoded smali")

    require({p.name for p in (root / "assets").iterdir()} == set(ASSET_NAMES), "Unexpected assets")
    for old, new in ASSET_NAMES.items():
        original = (root / "assets" / old).read_bytes()
        require(digest(original) == ASSET_HASHES[old], f"Unknown asset: {old}")
        patched = original
        if old == "wifi7core":
            patched = patch_core(original)
            operations.append({"file": "assets/wifi7core", "offset": CORE_PATH_OFFSET,
                               "old": "/data/local/tmp/binderbridge.dex", "new": "/data/local/tmp/legacybridge.dex", "count": 1})
        elif old in ("wifi7.sh", "test_6g_unlock.sh"):
            count = 3 if old == "wifi7.sh" else 5
            patched = checked_replace(original, "wifi7core", "wifi1core", count)
            operations.append({"file": f"assets/{old}", "old": "wifi7core", "new": "wifi1core", "count": count})
        planned[f"assets/{new}"] = patched
        operations.append({"rename": {"from": f"assets/{old}", "to": f"assets/{new}"}})

    before = file_map(root)
    for relative, data in planned.items():
        (root / relative).write_bytes(data)
    for name in ASSET_NAMES:
        (root / "assets" / name).unlink()
    after = file_map(root)
    changed = {p for p in before.keys() | after.keys() if before.get(p) != after.get(p)}
    expected_changed = set(planned) | {f"assets/{name}" for name in ASSET_NAMES}
    require(changed == expected_changed, "Unexpected changed files")
    return {
        "operations": operations,
        "files": [{"path": p, "before_sha256": before.get(p), "after_sha256": after.get(p)} for p in sorted(changed)],
        "unchanged_file_count": len(before.keys() & after.keys()) - len(changed & before.keys() & after.keys()),
        "bridge_unchanged_sha256": digest((root / "assets/legacybridge.dex").read_bytes()),
    }


def verify_decoded(root, patched_root):
    manifest = ET.parse(root / "AndroidManifest.xml").getroot()
    require(manifest.get("package") == LEGACY_PACKAGE, "Packaged application ID mismatch")
    provider = manifest.find("./application/provider")
    activity = manifest.find("./application/activity")
    require(provider is not None and provider.get(ANDROID + "authorities") == LEGACY_PACKAGE + ".shizuku", "Packaged provider authority mismatch")
    require(activity is not None and activity.get(ANDROID + "name") == ORIGINAL_PACKAGE + ".MainActivity", "Packaged launcher class mismatch")
    for folder, expected in [("values", "Wi-Fi7 Legacy1.0"), ("values-zh", "Wi-Fi7原版1.0")]:
        element = ET.parse(root / f"res/{folder}/strings.xml").getroot().find("string[@name='app_name']")
        require(element is not None and element.text == expected, "Packaged app label mismatch")
    require(file_map(root / "assets") == file_map(patched_root / "assets"), "Packaged asset bytes differ")
    require(file_map(root / "res") == file_map(patched_root / "res"), "Packaged resources or resource IDs differ")
    # Pin the decoder and require every decoded class to match byte for byte.
    # A format change fails closed and needs a separately reviewed tool update.
    expected_smali = file_map(patched_root / "smali")
    actual_smali = file_map(root / "smali")
    require(actual_smali == expected_smali, "Packaged smali differs from the audited patch")
    yml = (root / "apktool.yml").read_text()
    require(re.search(r"(?m)^  versionCode: ['\"]?1['\"]?$", yml) is not None, "Packaged version code changed")
    require(re.search(r"(?m)^  versionName: ['\"]?1\.0\.0['\"]?$", yml) is not None, "Packaged version name changed")
    return {"package": LEGACY_PACKAGE, "version_code": 1, "version_name": "1.0.0",
            "authority": LEGACY_PACKAGE + ".shizuku", "activity": ORIGINAL_PACKAGE + ".MainActivity",
            "bridge_sha256": BRIDGE_SHA256, "all_packaged_assets_match": True,
            "all_resources_and_ids_match": True, "all_smali_match": True}


def verify_archive(path):
    with zipfile.ZipFile(path) as archive:
        names = archive.namelist()
        require(len(names) == len(set(names)), "Duplicate ZIP member names")
        require(archive.testzip() is None, "APK contains a corrupt ZIP member")
        assets = {name.removeprefix("assets/") for name in names
                  if name.startswith("assets/") and not name.endswith("/")}
        require(assets == set(ASSET_NAMES.values()), "Packaged asset inventory mismatch")
    return {"unique_zip_members": True, "zip_crc_valid": True}


def verify_signer_output(output):
    require(output.count("- signature verified [") == 1
            and "- zipalign verified" in output
            and "Successfully processed 1 APKs and 0 errors" in output,
            "Signer did not confirm exactly one aligned, verified APK")


def write_json(path, value):
    path.write_text(json.dumps(value, ensure_ascii=False, indent=2) + "\n")


def build(args):
    source = Path(args.source_apk).resolve(strict=True)
    work = Path(args.work_dir).absolute()
    output = Path(args.output).absolute()
    signer = Path(args.signer).resolve(strict=True)
    require(source.is_file() and digest(source.read_bytes()) == SOURCE_SHA256, "Unknown source APK; expected the archived original 1.0.0")
    require(not work.exists(), "--work-dir must be a new directory")
    require(not output.exists(), "Refusing to overwrite --output")
    require(output.parent.is_dir(), "--output parent must already exist")
    require(output.suffix.lower() == ".apk", "--output must end in .apk")
    version = subprocess.run([args.apktool, "--version"], check=True, capture_output=True, text=True).stdout.strip()
    require(version == "3.0.3", f"Unknown apktool version: {version!r}; expected 3.0.3")
    work.mkdir(parents=True, exist_ok=False)
    report = {"status": "incomplete", "source_apk": str(source), "source_sha256": SOURCE_SHA256,
              "builder_sha256": digest(Path(__file__).read_bytes()),
              "apktool_version": version, "signer_sha256": digest(signer.read_bytes()), "commands": []}

    def run(name, command):
        result = subprocess.run([str(arg) for arg in command], cwd=work, capture_output=True, text=True)
        (work / (name + ".stdout.log")).write_text(result.stdout)
        (work / (name + ".stderr.log")).write_text(result.stderr)
        report["commands"].append({"name": name, "argv": [str(arg) for arg in command], "returncode": result.returncode})
        require(result.returncode == 0, f"{name} failed; see {work / (name + '.stderr.log')}")
        return result.stdout

    try:
        # The immutable archived copy also prevents input mutation during decoding.
        archive = work / "source-original.apk"
        archive.write_bytes(source.read_bytes())
        require(digest(archive.read_bytes()) == SOURCE_SHA256, "Source changed during copy")
        decoded = work / "decoded"
        framework = work / "framework"
        run("decode", [args.apktool, "d", "-p", framework, "-o", decoded, archive])
        changes = patch_tree(decoded)
        write_json(work / "changes.json", changes)
        unsigned = work / "legacy-unsigned.apk"
        run("build", [args.apktool, "b", "-p", framework, "-o", unsigned, decoded])
        # Use an explicit bundled debug key, avoiding implicit ~/.android key selection.
        with zipfile.ZipFile(signer) as bundle:
            key_bytes = bundle.read("debug.keystore")
        key = work / "debug.keystore"
        key.write_bytes(key_bytes)
        report["debug_key_sha256"] = digest(key_bytes)
        signed_dir = work / "signed"
        run("sign", [args.java, "-jar", signer, "--apks", unsigned, "--out", signed_dir, "--ksDebug", key, "--allowResign"])
        candidates = list(signed_dir.glob("*.apk"))
        require(len(candidates) == 1, "Expected exactly one signed APK")
        signed = candidates[0]
        verification = run("signature-verify", [args.java, "-jar", signer, "--apks", signed, "--onlyVerify"])
        verify_signer_output(verification)
        report["archive"] = verify_archive(signed)
        verified = work / "verified"
        run("decode-signed", [args.apktool, "d", "-p", framework, "-o", verified, signed])
        report["packaged"] = verify_decoded(verified, decoded)
        require(digest(source.read_bytes()) == SOURCE_SHA256, "Original source changed")
        data = signed.read_bytes()
        with output.open("xb") as destination:
            destination.write(data)
        report.update(status="verified", output=str(output), output_sha256=digest(data), output_size=len(data))
    except Exception as error:
        report.update(status="failed", error=str(error))
        raise
    finally:
        write_json(work / "verification.json", report)
    return report


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source-apk", required=True)
    parser.add_argument("--work-dir", required=True, help="New build directory; existing paths are rejected")
    parser.add_argument("--output", required=True, help="New signed APK path; never overwritten")
    parser.add_argument("--apktool", default="apktool", help="apktool 3.0.3 executable")
    parser.add_argument("--signer", required=True, help="uber-apk-signer JAR containing debug.keystore")
    parser.add_argument("--java", default="java", help="Java executable (Java 17 recommended)")
    args = parser.parse_args()
    try:
        result = build(args)
    except (OSError, ValueError, subprocess.SubprocessError, zipfile.BadZipFile, KeyError) as error:
        print(f"Build refused: {error}", file=sys.stderr)
        return 1
    print(json.dumps(result, ensure_ascii=False, indent=2))
    return 0


if __name__ == "__main__":
    sys.exit(main())
