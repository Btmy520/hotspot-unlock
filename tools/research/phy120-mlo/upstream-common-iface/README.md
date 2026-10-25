# Upstream hostapd 2.12 common-interface MLD probe

Research only: PHY120, Android 16, QCA kiwi_v2. The intended radio profile is
link 0 = channel 36 / 80 MHz / center 5210 MHz, link 1 = channel 6 / 20 MHz /
center 2437 MHz. Non-MLO AP remains the product default and fallback.

## Latest A+B-first trial on 2026-10-25

After the user explicitly requested A+B before further single-A diagnosis,
`--sequence ab-only` ran one combined phase with all other gates intact.
The zero-config PING and cleanup passed on the phone. Both link setup events
appeared and userspace masks reached 3. One AP-ENABLED was followed by
`Beacon set failed: -114 (Operation already in progress)` and daemon exit.
Kernel logs show the same vdev 2 receiving START AP first at 5180/bw3, then
at 2437/bw1. A+B did not pass; STATUS/kernel-link snapshots and client
association were not reached. The runner removed its interface and stages.
Fresh REA analysis of the matching module confirms ADD_LINK returns zero
without allocating a link, and START_AP returns -114 when the default
netdev context already holds a beacon. These are static findings consistent
with the live same-vdev logs, not new in-function runtime tracing.

The new trial added one diff-context and one TWT peer-not-found message,
with no new MLO SAP concurrency rejection. The diff-context message preceded
B startup and must not be attributed solely to B. Full diagnosis and the
independent final state are in REPORT-MLO-HOSTAPD-AB-FIRST-20261025.md.

## Earlier single-A result on 2026-10-25

The user approved the temporary test. The first invocation timed out during a
read-only process scan and never created an AP. After replacing per-process
`cat` calls with one `ps` query, the single-A trial reached `AP-ENABLED`.
The kernel reported `START AP: mode SAP(1) 5180 bw 3 sub20 0`.
Vendor `hostapd_cli` then exited 255 with `Permission denied`; STATUS and the
per-link kernel reader did not complete. Single A therefore **did not pass**
the full structural gate, and A+B was never started.

The same interval added one `mlo_mgr_ml_peer_exist_on_diff_ml_ctx` and one
`wlan_twt_init_context: Peer object not found` message. There was no added
`MLO SAP concurrency check fails`. No station was admitted; the TWT message
is not evidence of a client handshake failure. These errors remain stop gates.

A later zero-config global-socket test created no interface and requested no
MLD. Vendor CLI failed both with its default client path and an explicit
private path. The static upstream CLI returned `PONG` with `-s` in that same
private setup. This proves a working alternative client, not the underlying
cause of the vendor client's failure. SELinux remained Enforcing; permissions
were not widened. All temporary resources were removed.

The runner deploys both local binaries, verifies their hashes, uses an explicit
private CLI socket directory, and gates radio creation on a zero-config PING.
That integration was subsequently exercised in the A+B-first trial above.
Client MLO and a shared QCA MLD context remain unverified.

## What the source establishes

In hostapd 2.12, `hostapd_bss_setup_multi_link()` matches an existing MLD using
`conf->iface`, not `mld_addr`. Two configuration files must therefore name the
same interface and be passed to one process, A first and B second. This differs
from the abandoned arrangement with two netdevs and a repeated MLD address.

The first link initializes the driver; the second reuses its `drv_priv`.
`mld_addr` selects the first interface's hardware/MLD address; `bssid` selects
each link's address. Both fields can be omitted: the existing upstream code
keeps the netdev address as MLD address and generates per-link addresses. The
probe uses that path so configuration and evidence need not store complete
MAC addresses. Address relationships must be checked in memory, with only
booleans retained.

This proves a userspace path, **not a shared QCA MLD context**. The driver may
ACK ADD_LINK without creating a distinct link vdev. `valid_links` and
`active_links` are local nl80211 wrapper bitmaps updated after ACK, not a kernel
readback. A second START_AP may still fail; preserve its actual errno.

## Fixed channel patch

The unmodified 2.12 HT40 scan can exchange primary and secondary channels or
downgrade bandwidth. The research `fixed_channel=1` option preserves the scan
and validation and fails if those paths would change the requested channel or
width. Default behavior remains unchanged when the option is omitted.

Do not substitute `no_pri_sec_switch=1`: upstream 2.12 does not parse that
option, and merely exposing its internal field would skip the scan.
The patch covers startup scan/HT validation paths. It does not cover runtime
20/40 coexistence actions, DFS/CSA, or firmware decisions; exact RF parameters
must still be read back from the kernel before reporting success.

## Approval boundary

Do not execute the probe without explicit user approval of this experiment.
It creates a temporary AP netdev and requests MLO links through normal nl80211
operations. This exercises the QCA MLD path and is covered by the user's
high-risk MLD-context gate. A command-line acknowledgement is a guard against
accidental invocation, not a replacement for the user's approval.

Scope of the approved temporary experiment:

1. Revalidate the attached USB device, real UID 0, module hash, SCC=3/SBS=0,
   Wi-Fi enabled, idle wlan0, and absence of any hostapd/AP.
2. Deploy the patched userspace binary and upstream CLI to a unique temporary
   stage; verify both hashes. The hostapd copy receives the existing hostapd
   execution label. CLI uses its normal temporary-file label and an explicit
   root-private client directory. Require a zero-config global PING and clean
   server exit before creating an AP netdev. Vendor files, the
   original temporary binary, policy values, kernel modules and persistent
   settings are not modified.
3. By default (`--sequence a-then-ab`), start one short single-link A trial. Require hostapd ENABLED and kernel
   link 0 at 5180/80/5210. Stop it, delete owned resources, and independently
   recheck the baseline before attempting A+B in a new stage.
4. Start one process with two configs naming the same netdev. An explicitly
   authorized `--sequence ab-only` selects only this combined phase, without
   relaxing its PING, identity, channel, cleanup or QCA error gates. A is listed
   first; B uses channel 6 and no HT40 capability. No automatic retry or
   fallback to an independent B/add-link experiment.
5. Both configs reject all stations (`macaddr_acl=1`, no accepted addresses,
   `max_num_sta=0`). The short beacon-only probe uses no credentials, IP,
   DHCP, bridge or NAT. It does not validate SAE/PMF/4-way or client MLO.

The phone may temporarily lose Wi-Fi functionality; a driver/firmware fault
could require a manual reboot. The runner must terminate only its own verified
PID, remove only its own verified netdev and temporary directories, and report
recovery independently. It must never automatically reload modules, force
policy, use killall, or remove `/data/adb/hu-mlo` or `hu-mlo-research`.
The detached watchdog must complete a PID/starttime/session/UID handshake
before AP startup. It sends TERM at 20 seconds, then KILL after a two-second
grace only if the original process identity still matches. Kernel D state or
failed interface deletion can still prevent recovery; this is not a hard
real-time guarantee. All escalation and unresolved cleanup are reported.
If ordinary cleanup fails, stop and report the remaining resources. A reboot
or any further high-risk recovery requires a separate user decision.

## Evidence and privacy

No raw hostapd log, STATUS response, iw output, dmesg dump, credentials, device
serial or full MAC may be written to evidence. Beacon/IE hexdumps can contain
addresses without colon separators: drop them, do not merely mask colon MACs.
Only structured state, numeric RF fields, errno and address-relation booleans
are retained. `logger_syslog=0` also disables hostapd's separate syslog path.
Keep actual failed commands/errno and do not label incomplete
cleanup as restored.

Evidence levels:

- Shared userspace object: first/non-first link events, same interface,
  `num_links=2`. Not QCA context proof.
- AP structure: per-link ENABLED and kernel readback of both requested links
  and RF parameters. Still not proof of successful client aggregation.
- QCA context: existing read-only vdev-to-MLD mapping, if available. Absence
  of a policy rejection alone does not establish a shared context.
- Client MLO: subsequent authorized test with A/B station, successful 4-way,
  DP peers and client MLO_STATUS. The beacon-only probe cannot satisfy this.

Existing historical REA reference, not re-executed by this source study:
`ev_8f2cc84ef25a4387ff44451dad1e2302050699f8a711654ee6e47c80302e7e89`.

## Source scope

Source is the pre-existing local `/tmp/hostapd-2.12.tar.gz`, SHA-256
`f43502561c28ba47ab77e18e1a973d07361c68cc8b14178e619bd5796b70eabd`.
The source files used for the semantic analysis match that archive. This does
not independently authenticate the archive against an upstream signature.
No kernel source/headers/Module.symvers are assumed or used.

## Local build and review

`build.sh` requires the already installed aarch64 GCC/sysroot and existing
static libraries under `/tmp/mlo-cross/root`, plus the existing
`/tmp/libatomic_asneeded.a` link workaround. `build.config` records the actual
flags. It refuses an existing output directory and verifies the archive hash
before applying the patch with zero fuzz. It neither downloads dependencies
nor installs a binary on the host or phone.

```sh
bash build.sh /tmp/hostapd-2.12.tar.gz /absolute/new-build-directory
python3 probe.py --plan
python3 probe.py --plan --sequence ab-only
python3 -m unittest discover -s . -p test_probe.py -v
```

The 2026-10-25 local build succeeded as a static AArch64 ELF without an
interpreter segment. `build-manifest.json` records the binary and input hashes.
glibc emitted static-link warnings for dynamic loading/name lookup functions;
single-A startup and a separate upstream CLI PING have now run on Android,
while full link readback and broader runtime behavior remain unverified. No
kernel module was built. Offline regression checks cover the no-ADB default,
approval/CLI gates, privacy projections, actual errno and invalid schema
rejection. The preflight integration passed on the phone in the A+B-first trial; mocked
coverage and ordinary cleanup do not establish recovery from driver faults.

The executable probe requires both `--execute` and an explicit acknowledgement
flag, local `--binary` and `--cli-binary` paths, and a new evidence directory. Review `--help` after the
user has approved the described scope. Do not treat the existence of these
files or a filesystem permission grant as authorization to run the probe.
