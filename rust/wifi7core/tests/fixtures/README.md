# PHY120 live client telemetry fixtures

Captured on 2026-10-19 from a USB-connected PHY120, KSU UID 0, AP `wlan2`,
associated Linux WCN785x peer `3a:12:05:a2:ff:3d`, 5220 MHz / 160 MHz.
Each `.bin` contains a complete generic-netlink **attribute payload** (netlink
and generic headers excluded), in the device's little-endian encoding.

- `phy120-station.bin`: nl80211 GET_STATION. The accepted association IEs include
  extension 108 (EHT). Ordinary rate attributes incorrectly contain legacy MCS
  and low bitrate values; they must not be used as the real EHT PHY rate.
- `phy120-remote.bin`: QCA vendor command 121, REMOTE attribute 3 (peer MAC).
  Connected response attributes 15/16: **1,729,400 / 2,402,000 kbps**.
  Attributes 11/13: 3,803 / 3,503 packets. These are not theoretical estimates.
- `phy120-extended.bin`: QCA vendor command 186, MAC attribute 1. Per-MCS
  arrays 51/52 contain current-peer frame counts, including MCS 12/13.
  The RX array's child attributes also use ID 51 on this driver; position,
  not the child attribute ID, identifies each MCS index.

The peer's `iw dev wlp4s0 link` independently reported EHT-MCS/EHT-NSS/EHT-GI.
Capability IEs alone are deliberately insufficient to display Wi-Fi 7. On this
firmware they must be corroborated by per-peer high-MCS frame statistics. This
is an evidence-based fallback, not a direct negotiated-standard field from the
firmware. Unsupported/missing evidence remains unknown; absence of high MCS
frames is not evidence of Wi-Fi 6. Verification here covers this device/firmware,
not every Qualcomm firmware or vendor modulation extension.

ABI references (public OPPO driver, validated against the above real samples):

- Repository: `oppo-source/android_kernel_modules_and_devicetree_oppo_sm8650`
- Branch: `oppo/sm8650_u_14.0.1_oppo_find_x7_ultra`
- `vendor/qcom/opensource/wlan/qcacld-3.0/core/hdd/src/wlan_hdd_station_info.c`
  (`hdd_get_connected_station_info`, extended station MCS serialization)
- `vendor/qcom/opensource/wlan/qca-wifi-host-cmn/os_if/linux/qca_vendor.h`
- AOSP `external/wpa_supplicant_8/src/common/qca-vendor.h`

The disconnected cache uses different units and a different response shape;
regression tests reject it rather than displaying its values as live kbps.


## Current SAP capability fallback fixture

`phy120-current-sap-cn.txt` contains only the four current `mCurrentSoftApCapability`
lines read on 2026-10-19 from PHY120, Root UID 0, driver country CN. All snapshots
agree: the 6 GHz SAP list is empty. SSID, MAC, credentials and history are omitted.
It tests current-capability fallback when `getUsableChannels` is unsupported;
an unsupported API and an authoritative empty fallback are distinct outcomes.

## Read-only capability diagnostics

The three `phy120-*-features.txt` / `phy120-interface-combinations.txt` fixtures
are sanitized extracts captured on 2026-10-22, Android 16, Root UID 0:

- `phy120-softap-features.txt`: the exact two lines from
  `cmd wifi get-softap-supported-features`.
- `phy120-wifi-features.txt`: the bracketed feature list from
  `cmd wifi get-wifi-supported-features`.
- `phy120-interface-combinations.txt`: only `iw phy`'s valid interface
  combinations, with a generic PHY heading. It reports a single combination
  allowing AP <= 2, total <= 2, channels <= 2. This does not prove HBS, the band
  pair, MLO, simultaneous transmission or a working dual-AP product backend.

No device serial, MAC address, SSID, credentials or full system dump is included.
Malformed, denied, empty, multi-PHY and cross-combination cases are synthetic
negative tests in `orchestrator/capabilities.rs`. The diagnostic uses the existing
Binder channel query at 20 MHz with no full-dump fallback, and all commands have
a four-second timeout with one-second kill grace and reject responses larger
than 64 KiB before parsing. Capture still uses the existing executor interface;
the size check bounds parsing rather than the process output buffer. A missing
timeout command fails closed.

## Current AP-interface observations

`phy120-iw-dev-ap-without-channel.txt` and `phy120-iw-dev-no-ap.txt` are separate
Root `iw dev` snapshots captured on 2026-10-23 during a changing device state.
The first observes `wlan2` with role AP but no channel line. The second observes
only NAN/managed interfaces. They are not one atomic snapshot and must not be
merged. MAC addresses are replaced with a placeholder and SSID is redacted.
The report serialization drops both fields entirely.

The AP snapshot proves only an AP-role interface was present, not that it had
an active frequency or transmitted traffic. The no-AP snapshot does not prove
tethering is disabled. Neither snapshot proves MLO or HBS. Synthetic tests add
independent multi-interface channel/width records and malformed/partial cases.
The parser rejects unknown channel formats rather than guessing, including
narrow 5/10 MHz and unsupported primary-channel plans. Recognized 5 GHz primaries
include the existing project plan plus 169/173/177; 2.4 GHz channel 14 is observed
at 2484 MHz without making it a configurable project channel.

## Active idle-shutdown policy

`phy120-idle-timeout-active-sanitized.txt` was collected read-only on 2026-10-23
from the connected PHY120 by the primary agent. It retains only active warden,
manager and graveyard boundaries, role/up flags, timeout-enabled flags and the
idle timeout from each SoftApInfo map. Other-component headings are anonymized;
SSID, credentials, MAC addresses and unrelated dump contents are omitted.
The single tethered active manager precedes both graveyards; three later managers
are historical and must never supply runtime policy. The reported effective
value is 2147483647 ms, including the actual space after the equals sign. It is
not replaced by 600000 ms or inferred from the saved configuration. Negative
variants in the parser tests are synthetic, not additional device observations.

`idle-timeout-bridge-responses.jsonl` contains all 55 synthetic JSON responses
emitted by the Java production handler's local reflection-backend regression
suite on 2026-10-23. Rust decodes every response and checks request-compatible
cases against its strict state/identity contract. These contain only allowlisted
schema fields and no real device data. Regenerate with `IdleTimeoutBridgeTest`
after compiling the three Java sources listed by `scripts/test-idle-timeout-bridge.sh`.

## Duration protocol and legacy bridge compatibility

`idle-timeout-bridge-responses-v2.jsonl` contains the 100 synthetic responses
from the schema-2 Java production handler/reflection-backend suite on 2026-10-23.
It adds required nullable `requested_timeout_ms`, strict integer/range failures,
separate flag/duration mismatches, an API rejecting system-default before write,
and a framework normalizing requested -1 to 0 (a mismatch, never retried).
The schema-1 fixture remains unchanged to exercise read/flag-only compatibility.
The new core normalizes those legacy reports to schema 2 with a null requested
duration. An explicit duration must first receive a successful schema-2 status
response, so an old bridge is rejected before any set. A later response downgrade
cannot acknowledge a duration write or trigger a retry.

Host CLI tests process all 89 valid UID-0 requests across both fixtures through
a fake transport. Their merged stdout/stderr must remain a single JSON object
for success, mismatch, rejected, accepted-but-unreadable and uncertain writes.
No Android service or network is accessed by these tests.

## AP MLO diagnostics, 2026-10-23 captures

- `phy120-mlo-softap-features-20261023.txt`: exact dedicated SoftAP command output collected by the primary agent in `work/app-mlo-diagnostics/checks/softap_features.txt`, after the same channel reported UID 0.
- `phy120-mlo-resources-20261023-sanitized.txt`: current resource-cache header/boundaries and exact maxMLD/bridged lines from `work/app-mlo-diagnostics/checks/resources.txt`. All non-target resource lines were removed. These observations are not proof of MLO/HBS activation.

`mlo-diagnostics-reports.jsonl` contains synthetic schema snapshots: Root with the captured gate/resource values and synthetic HAL versions; partial Root results; UID 2000; failed identity; maximum u32 nonroot UID. They are cross-language protocol fixtures, not captures of successful activation. Rust tests compare them to orchestrator output.

`mlo-hal-bridge-responses.jsonl` is generated by the Java host HAL bridge tests (119 synthetic cases, including nonroot and invalid requests). Rust validates the same strict response contract; these are not device HAL observations.

## Guarded saved-idle transactions, 2026-10-24

`config-transaction-reports.jsonl` contains 46 synthetic schema-1 reports shared
with the App. They include unchanged and changed candidates, durable intents,
external configuration conflicts, known setter attempts and unknown attempts
when Rust cannot trust an apply/restore bridge reply. A null `write_attempted`
is a local transport result, never an accepted bridge assertion. A null
`operation` is an invalid bridge request; the App rejects it because it cannot
associate the result with its pending operation.

`config-transaction-bridge-responses.jsonl` preserves the 81 distinct responses
from 141 Java `TransactionBridgeTest` outputs. Random test UUIDs are replaced
with the fixed public correlation ID `12345678-1234-5678-9abc-123456789abc` before
deduplication. No device configuration or credentials are present. Rust checks
these exact production-handler responses against identity, request, phase,
configuration-relation and setter-attempt invariants. Separate negative tests
reject mismatched UUIDs and contradictory or malformed fields.


## 2026-10-24 security contract regression

`softap-security-wpa2.txt` is the exact non-private SecurityType line from a PHY120 active 5 GHz/36/20 MHz controlled request with security=1. `softap-security-transition.txt` is the exact corresponding field from a historical configuration in the same device's pre-experiment dumpsys. It is used only to test numeric decoding, not current runtime or association. All SSIDs, credentials, addresses and other dump fields are omitted. On-device reflection and the bundled SDK independently confirm WPA2_PSK=1, WPA3_SAE_TRANSITION=2, WPA3_SAE=3.

## Device regression fixtures (`devices/`)

Sanitized snapshots for `tests/device_fixtures.rs` covering adapter detection, channel filtering, `dumpsys wifi` parsing, STA+AP width downgrade handling, and `ApplyRfProfileUseCase` runs:

- `devices/oppo_phy120_sdk35/`: OPPO Find X7 Ultra (`PHY120`, ColorOS, `pineapple`, `qca_cld3_kiwi_v2`).
- `devices/xiaomi_24129pn74c_sdk35/`: Xiaomi 15 (`24129PN74C`, HyperOS, `sun`), including 2.4 GHz STA + 5 GHz AP 80 MHz downgrade and 160 MHz recovery.
- `devices/xiaomi_2211133c_sdk36/`: Xiaomi 13 (`2211133C`, HyperOS Android 16, `kalama`, `kiwi_v2`), covering idle WPA2 state, 11be disable check, non-root 6 GHz rejection, and structured JSON bridge roundtrips.

MAC addresses use placeholder `02:00:00:00:00:xx`, SSIDs are dummy labels, and no passphrases or host paths are stored.
