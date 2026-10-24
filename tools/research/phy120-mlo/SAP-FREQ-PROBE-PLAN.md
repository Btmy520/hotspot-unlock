# PHY120 later SAP frequency handoff probes — 2026-10-24

This is ordinary ELF/Capstone analysis, not REA evidence. The REA service is unavailable. All addresses below are ELF `.text` section offsets, never loaded addresses.

## Why this profile is needed

The first owned dual-AP run (PID 28961, start ticks 2436204) recorded the second AP request at 5745 MHz, `mcc_allowed=1`, a peer at 5180 MHz, and no `scc_override` event. Both APs nevertheless ended at 5180 MHz. Thus the hypothesized early START_AP forced-SCC branch did not cause that run. This profile brackets the later HDD → SAP → SAP validation path and observes another exact frequency-write instruction.

The first SCC run also recorded SBS configuration byte 184 (`0xb8`), with bit 2 clear. This explains its immediate SBS capability-gate rejection but does not establish a physical hardware limitation.

## Delivery and scope

- `kernel_trace.py` implements the profile, with schema and lifecycle checks in `test_sap_freq_trace.py`.
- New CLI profile: `--profile sap_freq`; eleven fixed sites, no user-supplied addresses, fetch expressions or writes.
- Existing MLO/SCC definitions and lifecycle remain unchanged. Private trace instance, exact module SHA and loaded Build-ID checks, owner-bound cleanup and unchanged global tracing checks are reused.
- Only numeric event-specific fields are exported. Unknown fields, faults, missing fields, out-of-range values and profile mismatches fail closed. `result` is signed errno/DFS result; `status` is unsigned QDF status.
- `sap-freq-probe-manifest.json` records original instruction bytes, exact offsets and definitions. Fixed module SHA: `e600a28ee8c4f5e3dd50b33237c278f776cce3d7d2cb4a58dde0e570f8825185`; required loaded Build-ID: `1baf6ae581cd9c2716cc2b424818b3fa4ed11dbe`. Existing cfg80211 binding is retained.
- Host checks: 29 tests passed (15 existing lifecycle/parser, 7 SCC, 7 SAP); each test forbids subprocess launches. `git apply --check` passed against the integrated repo helper. No device operations were performed by this audit agent.

## Exact sites and register basis

Every instruction probe observes the state before the indicated instruction.

| Event / fixed site | Register and field proof |
| --- | --- |
| `hdd_channel_set`: `wlan_hdd_cfg80211_start_ap+0xadc` = `0x21d874` | Immediately after `wlan_hdd_set_channel` at `0x21d870`. x20 is the selected HDD link context, +8 its vdev byte, +0x2d0 configured MHz; w0 is signed return. The setter stores channel+4 MHz into link+0x2d0 at `0x2194b0` and `0x2194ec`. |
| `hdd_dfs_done`: `wlan_hdd_cfg80211_start_bss+0x328` = `0x21aaf0` | x22 is the input HDD link context, saved at `0x21a804`. The preceding call `wlan_hdd_sap_cfg_dfs_override` returns signed w0: zero/no override, positive selected MHz, or negative failure. Existing config MHz is +0x2d0. This site is skipped by the caller's earlier 2.4 GHz branch. |
| `hdd_ll_override`: same function `+0x340` = `0x21ab08` | Immediately before `str w0,[x22,#0x2d0]`, after `wlan_ll_lt_sap_override_freq`. The old memory value and new w0 are observed together. |
| `hdd_sap_handoff`: same function `+0xf5c` = `0x21b724` | Before the `wlansap_start_bss` call. x22 is still HDD link; x2 loaded from fp-0x78 is its embedded SAP config (HDD link+0x118). SAP config+0x1b8 and HDD link+0x2d0 are the same embedded MHz field, independently checked via both bases. |
| `sap_fsm_start`: `wlansap_start_bss+0x310` = `0x336364` | After `sap_build_start_bss_config`, before `sap_fsm`. x19 is SAP context saved at `0x3360a0`; +0xc is vdev (loaded for the vdev diagnostic at `0x3360c4`). At `0x33611c..0x336128`, config+0x1b8 MHz was copied into context+0. |
| `sap_validate_entry`: `sap_validate_chan` = `0x32f09c` | Entry x0 is SAP context (caller `sap_fsm` sets x0=x19 at `0x332bec`). Export +0 MHz, +0xc vdev, +0x510 byte `cc_switch_mode`. The mode is loaded at `0x32f224` and passed to overlap selection. |
| `sap_overlap_done`: `sap_validate_chan+0x1a8` = `0x32f244` | The call at `0x32f23c` to `sme_check_concurrent_channel_overlap` returns its candidate. At `0x32f240`, w5 = w0 & 0xffff; probe reads this numeric MHz candidate before later concurrency adjustment. x19 context retains original MHz. Candidate 0 means no channel selected. |
| `policy_scc_mode`: `policy_mgr_is_force_scc+0x18` = `0x16e304` | At previous instruction `0x16e300`, w8 loaded policy-context+0x8c8 as u8. Probe sees the unmodified mode; subsequent subtract3/compare4 makes the function true for modes 3..6. This event has no vdev; attribute only using owned process/timing, never pretend the function has a per-vdev parameter. |
| `sap_cc_override`: `sap_validate_chan+0x358` = `0x32f3f4` | Exact `str w8,[x19]` write. Old MHz remains context+0; w8 loaded candidate from sp+0x18 at `0x32f3ec`. Immediately preceding diagnostic says `Override ch freq %d (bw %d) to %d (bw %d) due to CC Intf`. Captures old/new MHz plus +0xc vdev without recording pointer values. |
| `sap_validate_done`: `sap_fsm+0x840` = `0x332bfc` | After the call at `0x332bf8` to `sap_validate_chan`. x19 remains SAP context. Export final current MHz and unsigned w0 QDF status. |
| `start_ret` | Existing return probe for `wlan_hdd_cfg80211_start_ap`; signed errno only. |

## Later override logic

`sap_validate_chan` can run this decision after early START_AP allowed MCC. It requires a concurrent-beaconing session or matching concurrency-mode bits, and nonzero SAP `cc_switch_mode`. It first calls overlap selection; when mode !=5 it then invokes `policy_mgr_valid_sap_conc_channel_check`, which may alter the candidate. The final write requires a nonzero candidate, LTE-coex allowance or safe-channel approval, DFS-SCC allowance or a non-DFS candidate, and no MCC preference exception. The particular MCC preference helper concerns 2467..2484 MHz against a 2412..2462 MHz ACS range; it does not protect a 5180 MHz candidate.

The underlying CSR overlap selector can take a force-SCC shortcut when `policy_mgr_is_force_scc` is true. Accordingly, 5745 and 5180 can be forced to one channel even without spectral overlap. This remains a hypothesis until runtime events show the write.

## Bounded experiment interpretation

Use the existing owned dual-AP runner and acceptance checks. Record owned PID plus process start ticks and correlate only its events for the synchronous handoff. Other PIDs may be legitimate workers but require separate attribution; do not merge them into hostapd evidence. Require all eleven registrations, zero trace buffer loss, probe cleanup, unchanged global tracing, baseline restoration, and saved App configuration/checkpoint byte equality.

If the same vdev remains 5745 through handoff/validation entry, emits `sap_cc_override old_freq=5745 new_freq=5180`, then returns `current_freq=5180 status=0`, this establishes the later SAP write as the convergence point for that run. `policy_scc_mode=3..6` and an overlap candidate 5180 support the force-SCC explanation. If there is no write event, inspect the preceding boundary first; absence alone does not prove firmware behavior. An eventual 5180/5180 outcome still fails the dual-frequency test and establishes neither HBS nor client MLO.

This profile only observes. It does not authorize binary patches, policy memory edits, firmware/sysfs writes, country changes, or replacing the system hotspot.
