# PHY120 dual-AP SCC decision probes — 2026-10-24

This is an offline, ordinary ELF/Capstone audit, not REA Evidence. No ADB, target
execution, probe registration, memory write, register modification or driver
patch was performed by this audit. These nine fixed probes are candidates for
the controller's bounded dual-AP trial, not runtime findings.

## Identity and patch

- QCA module SHA-256: `e600a28ee8c4f5e3dd50b33237c278f776cce3d7d2cb4a58dde0e570f8825185`.
- Loaded QCA Build ID required: `1baf6ae581cd9c2716cc2b424818b3fa4ed11dbe`.
- Existing cfg80211 SHA/loaded Build-ID gates are preserved.
- `kernel_trace.py --profile scc` selects the fixed policy probes;
  `test_scc_trace.py` covers their schemas and lifecycle.
- Default remains the existing five-probe `mlo` profile. State explicitly records
  the chosen profile; historical state without a profile remains `mlo`.
- Registration ownership, private trace instance, per-event cleanup, partial
  failure cleanup, private atomic state writes and global-trace preservation are
  reused. The new parser accepts only registered events and fixed per-event
  numeric fields. SCC unknown/missing/out-of-range/fault fields are rejected;
  duplicate fields raise and trigger capture cleanup. No trace prefixes, task
  names, pointer values, SSIDs or credentials are exported.
- `tests.log`: 22 host-only tests passed, comprising 15 existing lifecycle/parser
  tests and 7 SCC tests. Test execution forbids process launches. Synthetic
  denial/override rows must never be described as phone observations.

## Exact instruction and field basis

All `.text` numbers are section-relative ELF offsets, not runtime addresses.
`scc-probe-manifest.json` gives each function-relative offset, four original
instruction bytes and instruction text. Kprobes fire **before** that instruction.

| Event/site | Numeric fields and exact origin |
| --- | --- |
| `scc_decision`, `wlan_hdd_cfg80211_start_ap+0x2f8` = `0x21d090` | Immediately after the call at `0x21d08c` to `policy_mgr_is_ap_ap_mcc_allow`. `w0` is its Boolean return, read as `u8`; false branches toward the override. `w24` is the original requested MHz, loaded from channel `+4` at `0x21cfe4`. `x20` is the selected SAP link context from `0x21ce14`; context `+8` is the vdev byte. `x29=sp+0xc0` at `0x21cdb8`; output `peer_freq` is the u32 at `sp+0x60=x29-0x60`, and `peer_vdev` is the u8 at `x29-0x5c`. The caller initializes them to 0/255 at `0x21d018..0x21d02c`, passes their addresses as x6/x5 at `0x21d074..0x21d078`. Outputs can remain 0/255 and must not be treated as a selected peer in that case. |
| `scc_override`, START_AP `+0xfbc` = `0x21dd54` | Reached after building a replacement chandef and after `w24` is loaded from its channel `+4` at `0x21dd4c`. Thus `override_freq=w24` is the chosen MHz. `x20+8` and `x29-0x5c` retain current/peer vdev IDs. Next instructions redirect x26 to the local replacement chandef and continue normal startup. This is a stronger observation than a policy denial alone; it still does not prove firmware applied the channel. |
| `sap_mcc_service`, `policy_mgr_allow_sap_go_concurrency+0xc8` = `0x16ae34` | Immediately after `wmi_service_enabled(...,0x99)` at `0x16ae2c..0x16ae30`. `w0` Boolean is the firmware service result associated by literal messages with dual beaconing on **different channels on one MAC**. `w19` requested MHz comes from entry w2 at `0x16ad9c`; `w27` peer MHz from the active connection record `+4` at `0x16adfc`. This service is not SBS/HBS capability. |
| `sap_scc_service`, same function `+0x154` = `0x16aec0` | Immediately after `wmi_service_enabled(...,0x98)` at `0x16aeb8..0x16aebc`. Same frequency registers; Boolean service result is dual beaconing on **the same channel on one MAC**. |
| `sap_same_mac`, same function `+0x1e0` = `0x16af4c` | Immediately after `policy_mgr_are_2_freq_on_same_mac` with requested/peer MHz in w1/w2. `w0` Boolean is the same-MAC decision. `w23` is the earlier `policy_mgr_is_hw_dbs_capable` Boolean saved at `0x16adac`. A true same-MAC result continues to the explicit rejection message at `0x16af50`, then returns false at `0x16af9c`. A false result continues inspecting other connections. |
| `sbs_config`, `policy_mgr_is_hw_sbs_capable+0x20` = `0x15a510` | `w8` was loaded with the context byte `+0x62f` at `0x15a50c`. Its **bit 2**, not the whole byte, gates the SBS-enable path. Export only `config_byte`; derive the bit separately. No context pointer is exported. |
| `sbs_fw_service`, same function `+0x4c` = `0x15a53c` | Immediately after `wmi_service_enabled(...,0x55)`; `w0` Boolean. This is the common dual-band firmware service gate. A true result still requires the later hardware-mode list to contain an entry whose first byte has bit 5. |
| `sbs_ret`, return probe on same function | `$retval:u8` is the composite Boolean. The function explicitly returns 0/1. Combined with preceding config/service events, it distinguishes disabled policy, missing service and the remaining hardware-list requirement when those paths were actually observed. No return-to-entry association is inferred across threads. |
| `start_ret`, existing return probe | `$retval:s32`, existing START_AP errno/success convention. |

The policy function's output assignment is explicit: `policy_mgr_is_ap_ap_mcc_allow`
at `0x170d08..0x170d18` copies the chosen existing connection's MHz/u8 ID to the
two output pointers. At `0x170d9c` it calls `policy_mgr_allow_concurrency` for the
original requested MHz; a false result takes `0x170e00` and returns false. The
START_AP caller then builds the peer-frequency chandef at `0x21dbe8..0x21dd5c`.
This makes the prior 149-to-36 result a directly testable policy hypothesis.

## Bounded interpretation and execution notes

The controller should register the fixed SCC profile, run the existing owned
dual-AP trial without changing its radio settings, capture, and always clean up
with its existing finally path. Keep the event group/state file unique. Confirm
all nine registrations and reject a partial profile. Offset/fetch registration
support and actual hits have not been verified on the phone by this audit.

Inspect events for the trial hostapd's known PID and call ordering. Other system
operations can invoke the same policy functions; do not correlate events solely
by adjacency or merge different PIDs. Repeated SBS calls are expected. The trace
prefix PID is an execution thread ID; match the actual observed trial thread(s),
not a guessed process-wide equivalence. Keep capture bounded and check rejected
line counts, trace buffer loss and cleanup. Probes add execution overhead.

An observed `mcc_allowed=0`, peer 5180 and `scc_override=5180`, followed by runtime
channel 5180, would establish this override for that trial. A missing event only
establishes that this capture did not observe that site. It does not prove that
the policy was bypassed. Do not patch return values or write the inspected fields.

## Settings and a real user entry with an incomplete recovery contract

The module contains `wlan_hdd_store_fw_mode_config_sysfs` and its sysfs-create
function. The store handler parses two unsigned values, then calls
`policy_mgr_set_dual_mac_fw_mode_config` at `0x54822c`. That setter maps the two
low-byte truth values into DBS/agile-DFS firmware configuration and submits an
asynchronous command. It does **not** expose an explicit SBS enable argument.

The compiled `fw_mode_config` attribute is mode `0220`, with a null show callback
and the audited store handler. The handler ignores the setter's result and can
return the byte count even when lower layers only logged failure. The setter
changes firmware-mode bits 31/30 and preserves the SBS enable bit 26. This is
not an SBS switch. Live permissions, acknowledged readback and an exact
restoration route remain unverified; no write was performed.

`policy_mgr_get_mcc_scc_switch` reads context `+0x8c8`; `policy_mgr_is_force_scc`
returns true for stored values 3..6. This is not by itself proof it controls the
observed AP/AP override. `policy_mgr_get_dual_mac_feature` reads `+0x8cf`, and the
identified setter's only in-module code reference is firmware initialization
`wma_update_hw_mode_config`. Values 1..3 are treated as dual-MAC disabled by
`policy_mgr_is_dual_mac_disabled_in_ini`. `policy_mgr_get_sbs_cfg` reads `+0x8f0`;
the identified call is firmware-ready initialization. None of these getter names
establish a symmetric userspace setter/readback contract.

## Common-MLD entry search

The bounded all-section relocation plus direct AArch64 B/BL search in
`selected-xrefs.json` again found no caller of `wlan_mlo_mgr_mld_vdev_attach` or
`...detach` in this exact module. This includes direct same-section calls missing
from relocation-only searches. It does not cover arbitrary indirect calls or
other modules. No new safe userspace route for distinct SAP vdevs sharing an MLD
is established. SCC observation remains the useful next experiment; rerunning
the already explained same-netdev link-1 EALREADY path adds no new evidence.

Subsequent device results are recorded in `docs/tasks/reports/REPORT-SECURITY-MLO-20261024.md` from the repository root. The early override hypothesis did not match the first run; the later SAP profile located the rewrite.
