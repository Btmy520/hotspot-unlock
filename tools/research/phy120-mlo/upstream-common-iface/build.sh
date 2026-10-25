#!/usr/bin/env bash
# Userspace hostapd only. Never installs files or builds/loads kernel modules.
set -euo pipefail
if [[ $# != 2 ]]; then
    echo "usage: $0 /absolute/hostapd-2.12.tar.gz /absolute/new-build-dir" >&2
    exit 2
fi
archive=$1
build_dir=$2
script_dir=$(cd -- "$(dirname -- "$0")" && pwd)
[[ $archive = /* && $build_dir = /* ]] || { echo 'absolute paths required' >&2; exit 2; }
[[ ! -e $build_dir ]] || { echo 'build directory must not exist' >&2; exit 2; }
expected=f43502561c28ba47ab77e18e1a973d07361c68cc8b14178e619bd5796b70eabd
actual=$(sha256sum -- "$archive")
[[ ${actual%% *} = "$expected" ]] || { echo 'source archive hash mismatch' >&2; exit 1; }
mkdir -m 700 -- "$build_dir"
python3 - "$archive" "$build_dir" <<'PY'
import sys, tarfile
with tarfile.open(sys.argv[1]) as archive:
    archive.extractall(sys.argv[2], filter='data')
PY
src=$build_dir/hostapd-2.12
patch --batch --fuzz=0 -d "$src" -p1 < "$script_dir/0001-fixed-channel-fail-closed.patch"
cp -- "$script_dir/build.config" "$src/hostapd/.config"
make -C "$src/hostapd" -j4 CC=aarch64-linux-gnu-gcc \
    LIBNL_INC=/tmp/mlo-cross/root/include hostapd hostapd_cli
cp -- "$src/hostapd/hostapd" "$build_dir/hostapd-2.12-fixed-channel"
cp -- "$src/hostapd/hostapd_cli" "$build_dir/hostapd_cli-2.12-static"
for artifact in hostapd-2.12-fixed-channel hostapd_cli-2.12-static; do
    sha256sum -- "$build_dir/$artifact"
    readelf -h "$build_dir/$artifact"
    if readelf -l "$build_dir/$artifact" | grep -q INTERP; then
        echo 'unexpected dynamic interpreter' >&2
        exit 1
    fi
done
