# Supervised native MLO research runner

`run_first_link.py` is a manually supervised research prototype. It dispatches
one already prepared native trial and collects that trial's evidence. It is not
an App activation backend or a production MLO/HBS switch.

## Prerequisites and review

- A USB-connected, rooted test device with working ADB authorization.
- The previously reviewed executables `/data/local/tmp/wifi7core` and
  `/data/local/tmp/hu-mlo-kernel-read-20261024` already deployed on that device.
- The reviewed `NativeSessionGuard` built locally as
  `guard-build/dex/classes.dex`. The runner hashes and uploads this DEX into the
  trial's dedicated device staging directory.
- A manually reviewed `current-session.json` and matching
  `sessions/<sessionUUID>/run.sh`, `link-a.conf`, and, for a dual-link trial,
  `link-b.conf`. The runner does not generate a session or choose new radio
  parameters. The local session directory must be mode `0700`, and configuration
  files must be mode `0600`.
- An operator who has checked the current device baseline, ownership rules,
  rollback behavior, and the native script before authorizing a trial. The
  expected final baseline is a stopped hotspot with no AP interfaces, hostapd
  process, or experiment netdev.

From this research directory, the invocation is:

```sh
python3 run_first_link.py --serial SERIAL
```

Replace `SERIAL` with the intended USB device's alphanumeric token. It is
mandatory and is passed as its own argument in every `adb -s SERIAL` invocation.
Network ADB endpoints and shell expressions are rejected. Do not add a personal
device serial to source or documentation.

## Inputs, uploads, and evidence ownership

The runner validates the canonical session UUID, fixed metadata paths, interface
name, scope, and supported research parameters. The native script's stage,
session, and interface assignments must match the metadata. Inputs are hashed
before dispatch; device uploads are checked for SHA-256 and mode `0600`.

Each invocation creates exactly one new local directory:

```text
checks/runs/<sessionUUID>/
  session.json
  uploads.json
  guard.json
  guard-stdout.private.txt
  guard-stderr.private.txt
  evidence-manifest.json
  evidence/
  after.json
  summary.json
```

An existing run directory or device staging directory causes refusal. Evidence
files are created without overwrite, with mode `0600`. Every expected collector
has an explicit manifest result, including `present`, `absent`, or a collection
error. An absent file is not replaced with a file from a previous run. Legacy
`checks/first-link-*` files are never inputs to this runner.

Kernel evidence is accepted only when its interface index matches this session's
`owned-ifindex`. Collection failures or an unconfirmed identity cannot become
successful evidence. Public JSON uses structural allowlists and fixed diagnostic
categories instead of native free-form logs. Files ending in `.private.txt`
retain raw guard or command diagnostics for local investigation; do not publish
them as sanitized evidence.

## Completion and abnormal outcomes

The guard is dispatched once. The runner does not automatically retry, remove
device state, or kill a process after an error. The already reviewed native
script has its own bounded trial and ownership-aware rollback behavior; inspect
that script and guard before use.

A host timeout is not proof that the remote process ended. After timeout or any
other abnormal result, use read-only observations to verify session ownership,
process identity, interface index, and actual device state before considering
manual recovery. Do not automatically retry a trial or delete uncertain state.

Exit `0` requires a successful guard result, unchanged saved hotspot configuration
and user checkpoint, complete valid guard output, successful evidence collection,
and a verified final baseline. Optional stage evidence may be explicitly absent;
that absence must remain visible in the manifest. Every other outcome exits
nonzero. Even exit `0` establishes only successful execution and the required
restoration checks. It does not establish that AP MLO or HBS was activated; that
requires separate interpretation of contemporaneous per-link device evidence.

## Validation of this revision

This refactor received 10 host-only static, parameter, and mocked-behavior tests:
metadata validation, mandatory USB serial validation, ADB argument separation,
private non-overwriting writes, unique run directories, guard error handling,
interface-index binding, explicit absent evidence, strict final-baseline checks,
and diagnostic sanitization/strict JSON parsing.

These 10 checks are saved in `test_runner.py` and can be rerun with
`python3 test_runner.py`. Together with 15 result-evaluator tests and two recorded
kernel-fixture tests, the original runner suite contains 27 host-only Python
tests. The Root tracing work adds 15 tests in test_kernel_trace.py, for 42 in
this directory. Run the whole suite here with `python3 -m unittest discover -p 'test_*.py'`. The 27-test
total does not include the separate Rust kernel-reader tests or Java compilation.

The host tests use temporary files and mocked responses. The original refactor
was delivered without a new device run. The following runtime investigation
then exercised one same-netdev MLO failure and one independent-AP channel
mismatch with normal cleanup; saved configuration and checkpoint bytes were
unchanged. The latter used the rebuilt 120-second trial / 75-second TERM grace
guard and the shared 225-second host wait. Timeout and interruption paths have
not received complete device fault-injection coverage. Final diagnostic-only
collector changes have host coverage; they were not a new radio experiment.
See docs/tasks/reports/REPORT-MLO-RUNTIME-20261024.md from the repository root.


## SCC and later SAP frequency profiles (2026-10-24)

`kernel_trace.py prepare --profile scc --serial SERIAL --state /private/state.json`
observes the early AP/AP decision and SBS gate. `--profile sap_freq` observes
HDD-to-SAP frequency handoff and the later concurrent-channel overwrite.
Capture and cleanup use the same state file; do not pass a profile to those
operations. See `SCC-PROBE-PLAN.md`, `SAP-FREQ-PROBE-PLAN.md` and their instruction
manifests before any use. All sites are specific to the bound module hashes
and loaded Build IDs. These are supervised research tools outside the App.

The new profiles add fourteen host tests: 56 tests in this directory, plus
21 independent-AP runner tests. Two fresh device trials confirmed the early
MCC check allowed 5745 MHz, while a later `sap_validate_chan+0x358` write changed
it to 5180 MHz under mode 3. Both runs cleaned up and preserved saved config and
checkpoint bytes. Trace loss and rejected-line counts were zero. Distinct
frequencies, AP MLD and client MLO/HBS were not verified. Full results and next
control-interface work are in `docs/tasks/reports/REPORT-SECURITY-MLO-20261024.md`.
