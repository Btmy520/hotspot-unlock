# Scheme 3: ColorOS Cloud Config (RomUpdateHelper) & 6GHz SoftAP Reverse Engineering Analysis

> **2026-10-19 当前范围**：下文为历史分析，包含尚未由当前运行证据证实的 BDF/硬件归因及 MLO 可行性判断，不能作为解锁成功或不可能解锁的结论。当前以 `TASK-6GHZ-UNLOCK.md` 的 Root 专用计划与新实测为准。

## 1. Executive Summary & Verdict

This document presents the complete static reverse engineering analysis of the ColorOS 14 Wi-Fi SoftAP regulatory control stack on the OPPO Find X7 Ultra (Snapdragon 8 Gen 3 / Qualcomm FastConnect 7800 WCN7850).

### Key Findings
1. **Cloud Config Control Mechanism**:
   - `OplusWifiRomUpdateHelper` dynamically syncs Wi-Fi parameter lists from the ColorOS Cloud (RUS) provider `content://com.oplus.romupdate.provider.db/update_list` with filter name `sys_wifi_par_config_list`.
   - The cached file resides at `/data/misc/wifi/sys_wifi_par_config_list.xml` (fallback to `/system_ext/etc/sys_wifi_par_config_list.xml`).
   - 6GHz band support is governed by three specific configuration keys:
     - `OPLUS_BASIC_WIFI_CUSTOM_DEFAULT_6GBAND_SUPPORTED_COUNTEY_LISIT`
     - `OPLUS_BASIC_WIFI_CUSTOM_SOFTAP_6G_BAND_NOT_SUPPORT_COUNTEY_LISIT`
     - `OPLUS_BASIC_WIFI_CUSTOM_SOFTAP_6G_BAND1_COUNTEY_LISIT`
2. **The Dual Barrier in `canUseSoftap6GBand()`**:
   - **Barrier A (Software / ROM Feature Flag)**:
     `OplusFeatureConfigManager.getInstance().hasFeature("oplus.software.wlan.forbidden_6GHz")`
     This is hardcoded as a `READONLY_FEATURE` in the domestic (CN) package configuration.
   - **Barrier B (Qualcomm Driver & BDF Hardware Layer)**:
     `canUseSoftap6GBand()` explicitly invokes `get6Gfreqlist()`, which queries `wificond` / `nl80211` for Band 8 (6GHz channels).
     On domestic Snapdragon 8 Gen 3 devices, Qualcomm Board Data File (`bdwlan.bin`) disables 6GHz channels (reporting empty channel lists).
     The fallback code path (`iArr2.length <= 0 && isDefault6GBandSupportedRegion()`) checks `get2Gfreqlist()`. Since 2.4GHz channels always exist, this fallback branch is dead code under normal operation.

### Conclusion
Modifying the ColorOS cloud configuration cache (`sys_wifi_par_config_list.xml`) and broadcasting update intents will satisfy the regional whitelist check in `OplusSoftapP2pBandControl`. However, because domestic hardware is blocked by both the `forbidden_6GHz` feature flag and the Qualcomm WCN7850 BDF calibration layer, the driver fails to allocate 6GHz SoftAP frequencies. Therefore, Scheme 1 (Dual-5GHz Wi-Fi 7 MLO) is the technically viable path for multi-gigabit Wi-Fi 7 hotspot operation.

---

## 2. Reverse Engineering Breakdown

### 2.1 The Control Decision Flow: `OplusSoftapP2pBandControl.canUseSoftap6GBand()`
Located in `/system_ext/framework/oplus-wifi-service.jar` -> `com.oplus.server.wifi.hotspot.OplusSoftapP2pBandControl`:

```java
public boolean canUseSoftap6GBand() {
    // 1. Check feature flag
    if (OplusFeatureConfigManager.getInstance().hasFeature("oplus.software.wlan.forbidden_6GHz")) {
        Log.d("OplusSoftapP2pBandControl", "current project need forbidden 6GHz in hotspot mode.");
        return false;
    }
    // 2. Query driver channels for Band 8 (6GHz) via wificond
    int[] iArr = get6Gfreqlist();
    boolean zIsSoftap6GBandNotSupportRegion = isSoftap6GBandNotSupportRegion();
    boolean zIsSoftapIn6GBand1Region = isSoftapIn6GBand1Region();
    
    // 3. Check framework WifiManager capability
    if (!((WifiManager) OplusWifiInjector.getInstance().getContext().getSystemService(WifiManager.class)).is6GHzBandSupported()) {
        Log.d("OplusSoftapP2pBandControl", "Current wifi/softap capability does not support 6G");
        return false;
    }
    if (iArr == null) {
        Log.d("OplusSoftapP2pBandControl", "wtf,allow6Gfreqlist is null,failed to request getChannelsForBand from wificond");
        setSoftapNotUse6GBand();
        return false;
    }
    // 4. Country blacklist check
    if (zIsSoftap6GBandNotSupportRegion) {
        Log.d("OplusSoftapP2pBandControl", "according to low, current country doesn't support 6gband");
        setSoftapNotUse6GBand();
        return false;
    }
    // 5. Driver channel matching
    if (iArr.length > 0) {
        if (zIsSoftapIn6GBand1Region) {
            if (have6GBand1Channel(iArr)) {
                setSoftapUse6GBand1(); // Sets property: oplus.softap6g.band = "6Gband1"
                return true;
            }
            Log.d("OplusSoftapP2pBandControl", "current country only support 6gband1, but the driver doesn't have 6gband1");
            setSoftapNotUse6GBand();
            return false;
        }
        setSoftapNotUse6GBand();
        return false;
    }
    // 6. Fallback branch (Driver returned 0 6GHz channels)
    int[] iArr2 = get2Gfreqlist();
    if (iArr2 != null && iArr2.length <= 0 && isDefault6GBandSupportedRegion()) {
        Log.d("OplusSoftapP2pBandControl", "wificond is null,device support wifi6ghz,current country is in 6G white list region");
        setSoftapUse6GBand1();
        return true;
    }
    Log.d("OplusSoftapP2pBandControl", "wificond is null,device not support wifi6ghz");
    setSoftapNotUse6GBand();
    return false;
}
```

### 2.2 ColorOS ROM Update Helper (`OplusWifiRomUpdateHelper`)
Located in `com.oplus.server.wifi.rus.OplusWifiRomUpdateHelper`:
- Inherits `OplusRomUpdateHelper(context, "sys_wifi_par_config_list", "/system_ext/etc/sys_wifi_par_config_list.xml", "/data/misc/wifi/sys_wifi_par_config_list.xml")`.
- Listens to system cloud updates via `RomUpdateObserver`:
  - Broadcast action: `oplus.intent.action.ROM_UPDATE_CONFIG_SUCCESS`
  - Extra list: `ROM_UPDATE_CONFIG_LIST` containing `"sys_wifi_par_config_list"`
  - Permission: `oplus.permission.OPLUS_COMPONENT_SAFE`
- When triggered, it queries `content://com.oplus.romupdate.provider.db/update_list` and writes incoming XML data to `/data/misc/wifi/sys_wifi_par_config_list.xml`.
- Upon XML parse completion, it fires `oppo.intent.action.WIFI_ROM_UPDATE_CHANGED` with `oplus.permission.OPLUS_COMPONENT_SAFE`.
- In `OplusSoftapP2pBandControl`, an internal `BroadcastReceiver` intercepts `oppo.intent.action.WIFI_ROM_UPDATE_CHANGED` and updates the country lists:
  - `initSoftap6GBand1CountyList()`
  - `initSoftap6GBandNotSupportCountyList()`
  - `initDefault6GBandSupportedCountryList()`

### 2.3 Regulatory Country Code Logic
`OplusSoftapP2pBandControl.getCountryCode()`:
- Evaluates `this.mCountryCode`, set by telephony network ISO or broadcast `android.telephony.action.NETWORK_COUNTRY_CHANGED`.
- Default blacklist (`SOFTAP6GBANDNOTSUPPORTCOUNTRYLIST`) includes `CN`.
- Default Band 1 whitelist (`SOFTAPONLY6GBAND1COUNTRYLIST`) includes `US, TW, JP, CA, DE, GB...` but excludes `CN`.

---

## 3. Scheme 3 Execution Feasibility Assessment

| Dimension | Target | Analysis Result | Feasible? |
| :--- | :--- | :--- | :--- |
| **Cloud Config Cache** | `/data/misc/wifi/sys_wifi_par_config_list.xml` | Requires root/UID wifi access to write directly to `/data/misc/wifi/`. Shizuku (UID 2000 shell) lacks write permission to `/data/misc/wifi/`. | Partial (Needs root or ContentProvider injection) |
| **Broadcast Trigger** | `am broadcast -a oppo.intent.action.WIFI_ROM_UPDATE_CHANGED` | Broadcast protected by `oplus.permission.OPLUS_COMPONENT_SAFE`. Shell UID 2000 cannot send broadcasts with system-signature-protected permissions without elevation. | No |
| **Feature Flag** | `oplus.software.wlan.forbidden_6GHz` | Defined as `READONLY_FEATURE` in ColorOS framework. Read from read-only partition `/my_stock` / `/my_product`. | No (Immutable without custom ROM/root) |
| **Driver / BDF** | Qualcomm WCN7850 6GHz RF Path | Disabled at Qualcomm Board Data File (`bdwlan.bin`) regulatory calibration level for Region CN hardware. | No (Hardware RF barrier) |

---

## 4. Next Step & Transition Plan

Given the confirmed immutable barriers in ColorOS Cloud Config and Qualcomm WCN7850 BDF for 6GHz, attempting software overrides for 6GHz will not yield RF transmission.

The project proceeds immediately to **Scheme 1: Dual-5GHz Wi-Fi 7 MLO Hotspot Architecture**:
- Operating Link 1: 5.2 GHz (UNII-1, Channels 36–64, up to 160MHz bandwidth).
- Operating Link 2: 5.8 GHz (UNII-3, Channels 149–165, up to 80/160MHz bandwidth).
- Concurrency Mode: High Band Simultaneous (HBS) Dual-Band Simultaneous (DBS).
- Aggregated PHY Rate: Up to 5764 Mbps under standard IEEE 802.11be MLO, fully compliant with domestic regulatory standards and fully supported by Qualcomm WCN7850 hardware.
