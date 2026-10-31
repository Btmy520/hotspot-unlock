# Root policy configuration reader

This research-only Rust executable reads two numeric fields from the audited
PHY120 QCA driver's current PSOC configuration store. It is not part of the App,
does not enable MLO/HBS, and does not write driver policy, an INI file or radio
configuration. Product core size and App version remain unchanged.

From this directory:

```sh
cargo fmt -- --check
cargo test --offline
cargo clippy --offline --all-targets -- -D warnings
cargo build --offline --release --target aarch64-unknown-linux-musl
python3 collect_policy_config.py --serial DEVICE_SERIAL \
  --reader target/aarch64-unknown-linux-musl/release/hu-root-policy-read \
  --output policy-observation.json
```

Run Cargo from this directory so that `.cargo/config.toml` supplies the ARM64
linker. The host collector requires an existing ADB connection and user-authorized
Magisk Root. It streams the executable directly into a new Root-owned directory
under `/data/adb`, verifies its hash, runs it, and removes only its own files.
It never executes a Root helper from the shell-owned `/data/local/tmp` directory.
The trusted parent chain includes Android system UID 1000 as well as UID 0;
this is isolation from ordinary App/ADB-shell users, not from a compromised OS.

The executable accepts no parameters. It checks its actual effective UID and
loaded QCA Build-ID before opening a new mount namespace. It makes all mounts
private, verifies propagation flags, and mounts debugfs read-only inside that
namespace. No child process or namespace descriptor is retained. Process exit,
including SIGKILL, releases its namespace; it does not mount debugfs in the
parent or init namespace. Crash/SIGKILL cleanup is based on that kernel lifecycle;
this round tests normal exit and actual UID 2000 rejection, not injected device
crashes or every failure path.

Only `gWlanMccToSccSwitchMode` (0..6) and `enable_sbs` (0/1) are exported.
The raw debugfs text stays in process memory. Missing fields remain
`not_observed`; duplicate, malformed or truncated target lines become `invalid`.
The driver itself has a 32768-byte dump limit. A missing key is neither a default
nor proof that the feature is unsupported. Opening `ini_config` can call the
driver's own `ucfg_cfg_store_print`, which may log configuration internally;
this tool cannot guarantee that the driver emits no log.

The report deliberately sets `effective_policy_observed`,
`firmware_sbs_bit_observed`, and `activation_supported` to false. A current cfg
store read is not a current effective policy/FW/hardware measurement. In
particular, `enable_sbs=1` would permit adoption of an initial firmware SBS bit;
it would not force that bit on or establish physical concurrent radios.

See the adjacent `audit/` manifests and project report
`docs/tasks/reports/REPORT-ROOT-POLICY-CONTROL-20261024.md`. Full offline audit artifacts
are supplied separately with the round's delivery, including original instruction
bytes and entry tables. The module/ELF analysis is ordinary ELF/Capstone evidence;
no REA service result is claimed.
