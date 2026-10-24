"""Collect a fixed Root reader's numeric JSON through an owned private directory.

The trusted parent chain includes Android system UID/GID 1000 for /data. This
protects against shell UID 2000; it does not defend against compromised system
or Root processes. No ADB operation runs at import time.
"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shlex
import stat
import struct
import subprocess
import sys
import uuid

MODULE_SHA256 = "e600a28ee8c4f5e3dd50b33237c278f776cce3d7d2cb4a58dde0e570f8825185"
MODULE_PATH = "/vendor_dlkm/lib/modules/qca_cld3_kiwi_v2.ko"
COMMAND_TIMEOUT_SECONDS = 25
MAX_READER_BYTES = 16 * 1024 * 1024
MAX_JSON_BYTES = 16384
READER_FIELDS = {
    "schema_version", "executor_uid", "source", "gWlanMccToSccSwitchMode",
    "enable_sbs", "effective_policy_observed", "firmware_sbs_bit_observed",
    "activation_supported",
}


class CollectionError(RuntimeError):
    """Only fixed public error text; never embed command output or exceptions."""


def read_reader(path):
    """Validate a bounded regular ARM64 ELF before contacting a device."""
    try:
        descriptor = os.open(path, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK)
        with os.fdopen(descriptor, "rb") as stream:
            metadata = os.fstat(stream.fileno())
            if not stat.S_ISREG(metadata.st_mode) or not 64 <= metadata.st_size <= MAX_READER_BYTES:
                raise CollectionError("reader must be a bounded regular ELF file")
            data = stream.read(MAX_READER_BYTES + 1)
    except OSError:
        raise CollectionError("reader could not be opened safely") from None
    if (len(data) != metadata.st_size or data[:7] != b"\x7fELF\x02\x01\x01"
            or struct.unpack_from("<H", data, 16)[0] not in (2, 3)
            or struct.unpack_from("<H", data, 18)[0] != 183):
        raise CollectionError("reader must be a little-endian ARM64 executable ELF")
    return data


def validate_reader_json(raw):
    """Accept exactly the reader contract and return a fresh numeric-only object."""
    if not isinstance(raw, bytes) or not raw or len(raw) > MAX_JSON_BYTES:
        raise CollectionError("reader output size rejected")

    def unique_object(items):
        result = {}
        for key, value in items:
            if key in result:
                raise CollectionError("reader JSON contains duplicate fields")
            result[key] = value
        return result

    try:
        value = json.loads(raw.decode("utf-8"), object_pairs_hook=unique_object)
    except (ValueError, UnicodeError):
        raise CollectionError("reader output is not valid JSON") from None
    if not isinstance(value, dict) or set(value) != READER_FIELDS:
        raise CollectionError("reader JSON field set rejected")
    if (type(value["schema_version"]) is not int or value["schema_version"] != 1
            or type(value["executor_uid"]) is not int or value["executor_uid"] != 0
            or value["source"] != "loaded_cfg_store"):
        raise CollectionError("reader JSON identity rejected")
    for field in ("effective_policy_observed", "firmware_sbs_bit_observed", "activation_supported"):
        if value[field] is not False:
            raise CollectionError("reader JSON observation scope rejected")
    for field, maximum in (("gWlanMccToSccSwitchMode", 6), ("enable_sbs", 1)):
        item = value[field]
        if not isinstance(item, dict) or set(item) != {"state", "value"}:
            raise CollectionError("reader JSON value shape rejected")
        if item["state"] == "observed":
            if type(item["value"]) is not int or not 0 <= item["value"] <= maximum:
                raise CollectionError("reader JSON numeric value rejected")
        elif item["state"] not in ("not_observed", "invalid") or item["value"] is not None:
            raise CollectionError("reader JSON missing value rejected")
    return value


def parent_checks():
    """Exact observed chain; do not generalize arbitrary writable ancestors."""
    return '''set -eu
[ "$(id -u)" = 0 ] || exit 41
[ -d / ] && [ ! -L / ] && [ "$(stat -c '%u:%g:%a' /)" = '0:0:755' ] || exit 42
[ -d /data ] && [ ! -L /data ] || exit 42
case "$(stat -c '%u:%g:%a' /data)" in '1000:1000:771'|'0:0:755') ;; *) exit 42 ;; esac
[ -d /data/adb ] && [ ! -L /data/adb ] && [ "$(stat -c '%u:%g:%a' /data/adb)" = '0:0:700' ] || exit 42
'''


def ownership_checks(directory, token):
    return parent_checks() + f'''[ -d {directory} ] && [ ! -L {directory} ] || exit 43
[ "$(stat -c '%u:%g:%a' {directory})" = '0:0:700' ] || exit 43
[ -f {directory}/owner ] && [ ! -L {directory}/owner ] || exit 43
[ "$(stat -c '%u:%g:%a' {directory}/owner)" = '0:0:600' ] || exit 43
[ "$(cat {directory}/owner)" = '{token}' ] || exit 43
'''


def run_root(serial, script, payload=None):
    """No host shell; discard device stderr and never expose failed stdout."""
    try:
        result = subprocess.run(
            ["adb", "-s", serial, "shell", "-T", "su -c " + shlex.quote(script)],
            input=payload, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
            timeout=COMMAND_TIMEOUT_SECONDS, check=False,
        )
    except subprocess.TimeoutExpired:
        raise CollectionError("device operation timed out") from None
    except OSError:
        raise CollectionError("device operation could not start") from None
    if result.returncode:
        raise CollectionError("device operation rejected")
    return result.stdout


def collect(serial, reader, output):
    """Deploy only after gates, clean exact owned files, publish after cleanup."""
    if not isinstance(serial, str) or not re.fullmatch(r"[A-Za-z0-9._:-]{1,128}", serial):
        raise CollectionError("invalid device serial")
    output = Path(output)
    if output.exists() or output.is_symlink() or not output.parent.is_dir():
        raise CollectionError("output must be a new file in an existing directory")
    binary = read_reader(reader)
    digest = hashlib.sha256(binary).hexdigest()
    preflight = parent_checks() + f'''module_line=$(sha256sum {MODULE_PATH}) || exit 44
set -- $module_line
[ "$1" = '{MODULE_SHA256}' ] || exit 44
printf 'preflight-ok\\n'
'''
    if run_root(serial, preflight) != b"preflight-ok\n":
        raise CollectionError("preflight response rejected")

    token = uuid.uuid4().hex
    directory = "/data/adb/hu-policy-" + token
    create = parent_checks() + f'''umask 077
if ! mkdir -m 700 {directory}; then printf 'not-created\\n'; exit 0; fi
# This trap handles failure between exclusive mkdir and the owner marker.
trap 'rm -f -- {directory}/owner; rmdir -- {directory} 2>/dev/null || :' EXIT
printf '%s\\n' '{token}' > {directory}/owner
trap - EXIT
printf 'created\\n'
'''
    owned = ownership_checks(directory, token)
    failure = None
    parsed = None
    cleanup_verified = False
    cleanup_required = True
    # Register the random identity before mkdir: a timed-out create may have
    # completed remotely. Cleanup below requires its exact private owner marker.
    try:
        created = run_root(serial, create)
        if created == b"not-created\n":
            cleanup_required = False
            raise CollectionError("directory was not created exclusively")
        if created != b"created\n":
            raise CollectionError("directory creation response rejected")
        deploy = owned + f'''umask 077
[ ! -e {directory}/read ] && [ ! -L {directory}/read ] || exit 46
set -C
cat > {directory}/read
printf 'deployed\\n'
'''
        if run_root(serial, deploy, binary) != b"deployed\n":
            raise CollectionError("deployment response rejected")
        verify = owned + f'''[ -f {directory}/read ] && [ ! -L {directory}/read ] || exit 46
[ "$(stat -c '%u:%g:%a' {directory}/read)" = '0:0:600' ] || exit 46
reader_line=$(sha256sum {directory}/read) || exit 47
set -- $reader_line
[ "$1" = '{digest}' ] || exit 47
chmod 500 {directory}/read
printf 'hash-ok\\n'
'''
        if run_root(serial, verify) != b"hash-ok\n":
            raise CollectionError("reader hash verification rejected")
        execute = owned + f'''[ -f {directory}/read ] && [ ! -L {directory}/read ] || exit 46
[ "$(stat -c '%u:%g:%a' {directory}/read)" = '0:0:500' ] || exit 46
reader_line=$(sha256sum {directory}/read) || exit 47
set -- $reader_line
[ "$1" = '{digest}' ] || exit 47
# Bound the remote process too, including a disconnected adb client.
/system/bin/toybox timeout -s KILL 20 {directory}/read
'''
        parsed = validate_reader_json(run_root(serial, execute))
    except CollectionError as error:
        failure = str(error)
    finally:
        cleanup = parent_checks() + f'''if [ ! -e {directory} ] && [ ! -L {directory} ]; then
  printf 'cleanup-ok\\n'; exit 0
fi
''' + owned + f'''if [ -e {directory}/read ] || [ -L {directory}/read ]; then
  [ -f {directory}/read ] && [ ! -L {directory}/read ] || exit 48
  rm -- {directory}/read
fi
rm -- {directory}/owner
rmdir -- {directory}
[ ! -e {directory} ] && [ ! -L {directory} ] || exit 48
printf 'cleanup-ok\\n'
'''
        try:
            cleanup_verified = (not cleanup_required
                                or run_root(serial, cleanup) == b"cleanup-ok\n")
        except CollectionError:
            cleanup_verified = False
    if not cleanup_verified:
        raise CollectionError("owned directory cleanup could not be verified: " + directory)
    if failure is not None:
        raise CollectionError(failure)
    result = {
        "collector_schema_version": 1,
        "reader_sha256": digest,
        "module_sha256": MODULE_SHA256,
        "cleanup_verified": True,
        "reader": parsed,
    }
    try:
        descriptor = os.open(output, os.O_WRONLY | os.O_CREAT | os.O_EXCL | os.O_NOFOLLOW, 0o600)
        with os.fdopen(descriptor, "w") as stream:
            json.dump(result, stream, indent=2)
            stream.write("\n")
            stream.flush()
            os.fsync(stream.fileno())
    except OSError:
        raise CollectionError("validated output could not be created") from None
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True)
    parser.add_argument("--reader", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    try:
        result = collect(args.serial, args.reader, args.output)
    except CollectionError as error:
        print(str(error), file=sys.stderr)
        return 1
    print(json.dumps(result, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
