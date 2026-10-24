# Owned-child Netlink observer

This is a supervised research observer, outside the App and product core. It
uses `ptrace` only on a child it creates and that child's same-process threads.
There is no PID-attach option. It does not alter tracee registers, Netlink
payloads, SELinux policy, country code, or firmware. A live trace adds syscall
latency and can therefore change timing; it is not a zero-impact observation.

## Local toolchain and device capability boundary

The local machine has Rust, the cached `libc` crate, and the
`aarch64-unknown-linux-musl` target with the self-contained `rust-lld` linker.
The output is an ARM64 static ELF, with no Android dynamic-libc or NDK runtime
dependency. No additional crate or network download is required. A local
`strace` executable was not found.

The supervising agent reports that the phone has Root in the Magisk domain,
SELinux Enforcing, no `strace`, and an existing `tcpdump`; tracefs exposes
`kprobe_events`, and BTF is available. These are reported device capabilities,
not observations made by this implementation task. `nlmon` availability has not
been established. Broad packet capture can include credentials or management
frame contents, so this observer instead emits only reviewed structural fields.
The parent task independently manages any kprobe work.

## Build and checks

```sh
cargo test --offline
cargo clippy --offline --all-targets -- -D warnings
cargo fmt --check
cargo build --offline --release --target aarch64-unknown-linux-musl
```

The binary is `target/aarch64-unknown-linux-musl/release/hu-mlo-netlink-trace`.
Seven host tests cover CLI scope, numeric whitelist parsing, family discovery,
truncation/duplicate fields, ACK association, and capped/uncapped EXT_ACK
privacy. One additional owned-child integration test is explicitly ignored:
an attempted run failed because the current host sandbox rejected
`PTRACE_TRACEME`, before any Netlink request. It can be run in an environment
that permits ptrace using:

```sh
cargo test --offline host_ptrace_observes -- --ignored --test-threads=1
```

The supervising agent subsequently ran the read-only self-test on the phone
with ARM64 SHA-256
`b522bf7b9195c21a10d9b4aae2dae8a6c06fccc610f7a5688e9e730a750283f3`.
The six events in `../checks/trace-selftest-events.jsonl` show effective UID
`1010`, `sendmsg` returning all 32 requested bytes, family ID `59`, child exit
`0`, and a successful final result. This verifies that restricted self-test
path on this phone. No hostapd/AP activation trace or timeout/clone regression
has been performed with this observer; parser tests and self-test success do
not establish those paths.

## Read-only device self-test

An operator first creates a new private, non-symlink directory
`/data/local/tmp/hu-mlo-<UUID>` with mode `0700` and deploys the reviewed binary.
Use a fresh lowercase UUID and execute under Root:

```sh
hu-mlo-netlink-trace --self-test --session UUID --ifindex 1 --seconds 10
```

This creates a new `netlink-trace-selftest.jsonl` inside that stage with mode
`0600`; an existing file causes refusal. The interface number is a positive
parser fixture in this mode, not an interface to query or modify. There is no
vendor session directory prerequisite and no hostapd launch.

The tool forks its own read-only test child, establishes tracing, and changes
that child's UID/GID to `1010`. The child sends one
`CTRL_CMD_GETFAMILY("nl80211")` request and exits. This checks
`PTRACE_GET_SYSCALL_INFO`, syscall observation after the UID change, remote
memory reading, and Generic Netlink family discovery without creating an AP or
altering any radio configuration. Success requires exit status `0`, a
`generic_socket_observed` event with `tracee_euid: 1010`, a positive send result,
`family_observed`, and `trace_finished` with `child_exit: 0`. Incompleteness
returns nonzero. A successful self-test still does not validate hostapd exec,
thread creation, timeout detach, or an AP activation trace.

## Supervised hostapd trace

This mode requires a reviewed external guard and a clean experiment baseline.
The operator must prepare the matching vendor session directory and ensure
system hotspot ownership cannot be confused with this trial. It refuses an
existing hostapd process or existing session `global` path. There remains a
race with a separately started system daemon; this observer is not a framework
transaction or a complete hotspot lifecycle manager.

```sh
hu-mlo-netlink-trace --session UUID --ifindex EXPECTED_IFINDEX --seconds 90
```

The only executable and argument vector it can launch is:

```text
/vendor/bin/hw/hostapd -dd -g /data/vendor/wifi/hostapd/hu-mlo-UUID/global
```

The child inherits Root initially and may change to UID `1010` as the vendor
binary normally does. Its stdout/stderr are discarded to `/dev/null`, so raw
hostapd debug logs never enter this observer's output. The observer creates
`/data/local/tmp/hu-mlo-UUID/netlink-trace.jsonl` exclusively with mode `0600`.
It never accepts a custom executable, arbitrary argv, or an existing target PID.

`tracee_started` records the child PID and `/proc` start-time ticks;
`hostapd_exec_observed` confirms its executable path. The shell's background PID
is the observer, not hostapd. The external guard must use the reported child
identity and its own checks when issuing control commands or cleaning up.
This task does not modify the experiment templates.

## Output and interpretation

- Newly opened Generic Netlink sockets and successful descriptor duplicates are
  tracked. `sendmsg` entry buffers are read while the tracee is stopped; their
  decoded attempt and actual syscall return are emitted at the corresponding
  exit. Non-peek `recvmsg` buffers are decoded only after a positive return.
  Peers must have Netlink family and kernel port ID `0`.
- `nl80211` is learned from the Generic Netlink control reply. Captured commands
  are START_AP `15`, SET_BEACON `14`, STOP_AP `16`, TRIGGER_SCAN `33`, scan result
  `34`, scan abort `35`, ADD_LINK `148`, and REMOVE_LINK `149`.
- A request exposes only fd, sequence, family, command, flags, ifindex, whether
  that index matches the reviewed input, link ID from attribute `313`, and
  frequency/width/center-frequency numbers. Missing fields remain `null`.
- An ACK is attributed by fd, sequence, and family to a captured request. Error
  `-114` remains a numeric observation. EXT_ACK exposes its presence, capped
  status, invalid-attribute offset, missing type/nest, and whether a message
  existed. All free-form EXT_ACK text is redacted, including echoed attributes.
- Raw Netlink bytes, SSIDs, MAC addresses, beacon bodies, keys, and user log text
  are never written. Unknown attribute payloads are ignored, not rendered.

A successful `sendmsg` is not a successful AP operation; ACK success is not
proof of simultaneous radio operation. Correlate the sequence and observed
link ID with native/kernel snapshots and any separately reviewed driver trace.
No output here proves MLO client negotiation, concurrent traffic, or HBS.

## Bounds, failures, and cleanup

The requested deadline is bounded to 5–180 seconds. A datagram is limited to
64 KiB and 32 iovecs, total captured traffic to 4 MiB, output to 8192 events,
and outstanding reviewed requests to 128. Malformed data and unexpected exec
or descendant identities abort observation with a fixed error label.

`PTRACE_GET_SYSCALL_INFO` requires a supporting kernel, ordinarily Linux 5.3+.
There is no guessed entry/exit-register fallback. Remote memory uses
`process_vm_readv`, with `PTRACE_PEEKDATA` as an established-tracer fallback;
the tool does not change access policy to make either work.

On normal timeout or observation failure, it checks the original child's
start-time identity, stops that process, attempts bounded detach of its tracked
threads, then resumes it after all detachments succeed. The external guard
retains responsibility for owned-daemon shutdown and interface cleanup.
`PTRACE_O_EXITKILL` is enabled for this tool's tracees as an abnormal-exit
fallback: a crash or incomplete detach can terminate the experiment child.
Do not assume a timeout means hostapd exited, and do not retry or remove state
before verifying actual ownership. No user process is attached or signalled.

Coverage is limited to `sendmsg`/`recvmsg` on observed sockets. `sendto`,
`recvfrom`, batched-message APIs, inherited sockets, and alias-fd ACK matching
are not implemented. They must be investigated if the trace is incomplete.
Current tests do not establish live clone handling or detach correctness on
the phone. Keep these limits visible when interpreting a self-test result.
