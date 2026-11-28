//! Zero-ART hotspot status query and strongly typed `dumpsys wifi` parser.
//!
//! Queries `dumpsys wifi` through a privileged executor and parses it via pure text scanning
//! into a typed [`HotspotState`] with minimal startup overhead (< 5 ms).
//!
//! 中文：【蓝图第 1/2 层交互】零 ART 状态查询与强类型解析器（status）。
//! 替代旧 Java 端的裸正则匹配与四条并行 if-else 链，直接经由特权执行器查询 `dumpsys wifi`，
//! 在原生空间以纯文本扫描完成解析，交付零 ART 启动开销（< 5ms）的强类型 [`HotspotState`]。

use serde::{Deserialize, Serialize};

use crate::domain::{Band, Bandwidth, Security};
use crate::exec::{ExecError, PrivilegeExecutor};

/// Combined shell command that queries `dumpsys wifi` for hotspot and concurrent STA state.
///
/// Exits as soon as `SoftAP` configuration, instance map, and primary STA state (or the
/// `HalDeviceManager`/`WifiMetrics` boundary) are collected, tolerating `SIGPIPE` (141).
///
/// 中文：`dumpsys wifi` 中热点状态与客户端 STA 并发状态查询的组合 shell 命令。
/// 抓齐 `SoftAP` 配置、实例映射与主 STA 状态（或到达 `HalDeviceManager`/`WifiMetrics` 边界）
/// 后立即提前退出，避免遍历后续上万行历史日志（实测约 750ms -> 40ms），并安全兼容 `SIGPIPE` (141)。
pub const DUMPSYS_STATUS_CMD: &str = r#"set -o pipefail; { dumpsys wifi | awk '
/mCurrentSoftApConfiguration/ && !config_seen { config_seen=1; config=1 }
config && /mCurrentSoftApCapability/ { config=0; config_done=1 }
config { print }
/mCurrentSoftApInfoMap/ && !map_seen { print; map_seen=1 }
/mWifiInfo / && /Supplicant state: COMPLETED/ && !sta_seen { print; sta_seen=1 }
config_done && map_seen && sta_seen { exit }
map_seen && /^(Dump of HalDeviceManager:|WifiMetrics:)/ { exit }
'; rc=$?; [ "$rc" -eq 0 ] || [ "$rc" -eq 141 ]; }"#;

/// Strongly typed runtime snapshot of the current hotspot state.
/// 中文：当前热点运行状态强类型数据载体。
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
// Preserve existing JSON boolean fields while separating request intent and report evidence.
#[allow(clippy::struct_excessive_bools)]
pub struct HotspotState {
    /// Whether the hotspot is currently running.
    /// 中文：热点是否处于运行中。
    pub is_running: bool,
    /// Broadcast hotspot SSID.
    /// 中文：热点广播 SSID。
    pub ssid: String,
    /// Whether SSID broadcast is hidden.
    /// 中文：是否隐藏广播 SSID (Hidden SSID)。
    #[serde(default)]
    pub is_hidden: bool,
    /// Active operating band (`"2.4g"`, `"5g"`, or `"6g"`).
    /// 中文：当前工作频段（`"2.4g" / "5g" / "6g"`）。
    pub band: Option<Band>,
    /// Channel bandwidth in MHz (for example 160, 80, 40, or 20).
    /// 中文：信道频宽档位 (MHz，如 160、80、40、20)。
    pub bandwidth_mhz: Option<u16>,
    /// AOSP internal bandwidth constant ID (for example 160 MHz = 6, 80 MHz = 4).
    /// 中文：AOSP 内部频宽常量 ID（如 160M=6, 80M=4）。
    pub bandwidth_id: Option<u8>,
    /// Operating RF frequency in MHz.
    /// 中文：射频工作频率 (MHz)。
    pub frequency: u32,
    /// Active primary channel number.
    /// 中文：当前主信道号。
    pub channel: u8,
    /// Security authentication mode.
    /// 中文：安全加密模式。
    pub security: Option<Security>,
    /// Framework `SoftApInfo` protocol report; not client negotiation or air capture.
    /// 中文：框架 `SoftApInfo` 上报的协议标准，非客户端实际协商或空口抓包结果。
    pub reported_standard: Option<u8>,
    /// Configuration intent for 802.11ax, kept separate from the runtime protocol report.
    /// 中文：802.11ax 配置请求意图，与运行时协议报告分离保存。
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub wifi6_requested: Option<bool>,
    /// Configuration intent for 802.11be, kept separate from the runtime protocol report.
    /// 中文：802.11be 配置请求意图，与运行时协议报告分离保存。
    pub wifi7_requested: bool,
    /// Number of AP instances observed in the current runtime snapshot.
    /// 中文：当前运行时快照中观测到的 AP 实例数量。
    pub ap_instance_count: usize,
    /// Whether `phy_rate_mbps` is a theoretical 2x2 estimate (never measured throughput).
    /// 中文：标识 `phy_rate_mbps` 为理论 2x2 估算值（而非实测吞吐量）。
    pub phy_rate_is_estimate: bool,
    /// Whether `SoftApInfo` reports Wi-Fi 7 (802.11be).
    /// 中文：是否由 `SoftApInfo` 报告 Wi-Fi 7 (802.11be)。
    pub wifi7: bool,
    /// Whether `SoftApInfo` reports Wi-Fi 6 (802.11ax) or newer.
    /// 中文：是否开启 Wi-Fi 6 (802.11ax)。
    pub wifi6: bool,
    /// Theoretical maximum 2x2 PHY rate estimate in Mbps.
    /// 中文：理论最大物理层协商速率 (Mbps)。
    pub phy_rate_mbps: u16,
    /// Whether the phone Wi-Fi client (`wlan0` STA) is connected to an upstream router.
    /// 中文：手机 Wi-Fi 客户端（`wlan0` STA）是否已连接路由器（用于识别 STA+AP 并发限宽）。
    #[serde(default)]
    pub sta_connected: bool,
    /// Connected STA operating frequency in MHz, omitted when disconnected (never exposes STA SSID).
    /// 中文：已连接 STA 的工作频率 (MHz)，未连接时省略（不采集/暴露 STA SSID）。
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub sta_frequency: Option<u32>,
    /// `ieee80211be` flag read from active `hostapd_<iface>.conf` under Root (omitted if unreadable).
    /// 中文：Root 下从活跃 `hostapd_<iface>.conf` 读回的 `ieee80211be` 开关（不可读时省略）。
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub hostapd_11be_enabled: Option<bool>,
    /// Marker set when `mCurrentSoftApConfiguration` explicitly prints `Ieee80211beEnabled = false`.
    /// 中文：内部标记：`mCurrentSoftApConfiguration` 明确打印了 `Ieee80211beEnabled = false`。
    #[serde(skip)]
    pub wifi7_explicitly_disabled: bool,
}

impl Default for HotspotState {
    fn default() -> Self {
        Self {
            is_running: false,
            ssid: "--".to_string(),
            is_hidden: false,
            band: None,
            bandwidth_mhz: None,
            bandwidth_id: None,
            frequency: 0,
            channel: 0,
            security: None,
            reported_standard: None,
            wifi6_requested: None,
            wifi7_requested: false,
            ap_instance_count: 0,
            phy_rate_is_estimate: true,
            wifi7: false,
            wifi6: false,
            phy_rate_mbps: 0,
            sta_connected: false,
            sta_frequency: None,
            hostapd_11be_enabled: None,
            wifi7_explicitly_disabled: false,
        }
    }
}

fn parse_u32_field(line: &str, key: &str) -> Option<u32> {
    let rest = line.split_once(key)?.1.trim_start();
    let rest = rest.strip_prefix('=').unwrap_or(rest).trim_start();
    let digits: String = rest.chars().take_while(char::is_ascii_digit).collect();
    digits.parse().ok()
}

fn parse_bool_flag(line: &str, key: &str) -> Option<bool> {
    let rest = line.split_once(key)?.1.trim_start();
    let value = rest.strip_prefix('=')?.trim_start();
    if value.starts_with("true") {
        Some(true)
    } else if value.starts_with("false") {
        Some(false)
    } else {
        None
    }
}

fn parse_sta_line(trimmed: &str, sta_connected: &mut bool, sta_frequency: &mut Option<u32>) -> bool {
    if !trimmed.contains("mWifiInfo") || trimmed.contains("SoftApInfo{") {
        return false;
    }
    if trimmed.contains("Supplicant state: COMPLETED") {
        *sta_connected = true;
        if let Some(val) = parse_u32_field(trimmed, "Frequency:") {
            if val > 0 {
                *sta_frequency = Some(val);
            }
        }
    }
    true
}

fn parse_quoted_ssid(trimmed: &str) -> Option<String> {
    let idx = trimmed.find("ssid")?;
    let rest = &trimmed[idx + 4..];
    let start_quote = rest.find('"')?;
    let end_quote = rest[start_quote + 1..].find('"')?;
    let extracted = &rest[start_quote + 1..start_quote + 1 + end_quote];
    (!extracted.is_empty()).then(|| extracted.to_string())
}

fn parse_active_ap_interface(raw: &str) -> Option<&str> {
    raw.lines()
        .find_map(|line| {
            let (_, map) = line.split_once("mCurrentSoftApInfoMap")?;
            let (_, body) = map.split_once('{')?;
            Some(body.split_once('=')?.0.trim())
        })
        .filter(|name| {
            !name.is_empty()
                && name.len() <= 15
                && name
                    .bytes()
                    .all(|byte| byte.is_ascii_alphanumeric() || byte == b'_')
        })
}

fn probe_hostapd_11be(iface: &str, executor: &dyn PrivilegeExecutor) -> Option<bool> {
    let cmd = format!(
        "awk -F= '/^ieee80211be=/{{print $2; exit}}' /data/vendor/wifi/hostapd/hostapd_{iface}.conf 2>/dev/null || true"
    );
    let out = executor.exec(&cmd).ok()?;
    match out.stdout.trim() {
        "1" => Some(true),
        "0" => Some(false),
        _ => None,
    }
}

impl HotspotState {
    /// Executes `dumpsys wifi` via the privileged executor and parses a typed hotspot state.
    /// 中文：经由特权执行器执行 `dumpsys wifi` 并解析出强类型热点状态。
    ///
    /// # Errors
    /// Returns [`ExecError`] if the command fails to launch, exits non-zero, or encounters I/O errors.
    /// 中文：进程无法启动、返回非零状态或发生 I/O 异常时抛出 [`ExecError`]。
    pub fn query(executor: &dyn PrivilegeExecutor) -> Result<Self, ExecError> {
        let out = executor.exec_checked(DUMPSYS_STATUS_CMD)?;
        let mut state = Self::parse(&out.stdout);
        if state.is_running && state.ap_instance_count == 1 {
            if let Some(iface) = parse_active_ap_interface(&out.stdout) {
                state.hostapd_11be_enabled = probe_hostapd_11be(iface, executor);
            }
        }
        Ok(state)
    }

    /// Pure parser that scans `dumpsys wifi` output into a [`HotspotState`].
    /// 中文：纯函数：扫描 `dumpsys wifi` 文本构建状态对象。
    #[must_use]
    pub fn parse(raw: &str) -> Self {
        let is_running = raw.contains("SoftApInfo{") && (raw.contains("frequency=") || raw.contains("wlan"));

        let mut freq = 0u32;
        let mut bandwidth_id = None;
        let mut ssid = String::from("--");
        let mut is_hidden = false;
        let mut security = None;
        let mut wifi6_requested = None;
        let mut wifi7_requested = false;
        let mut wifi7_explicitly_disabled = false;
        let mut reported_standard = None;
        let mut sta_connected = false;
        let mut sta_frequency = None;
        let ap_instance_count = raw.matches("SoftApInfo{").count();

        for line in raw.lines() {
            let trimmed = line.trim();

            if parse_sta_line(trimmed, &mut sta_connected, &mut sta_frequency) {
                continue;
            }

            if trimmed.contains("SoftApInfo{") {
                if let Some(std_val) = parse_u32_field(trimmed, "wifiStandard") {
                    reported_standard = u8::try_from(std_val).ok();
                }
            }
            if let Some(val) = parse_u32_field(trimmed, "frequency=") {
                freq = val;
            }
            if let Some(val) = parse_u32_field(trimmed, "bandwidth=") {
                bandwidth_id = u8::try_from(val).ok();
            }
            if let Some(extracted) = parse_quoted_ssid(trimmed) {
                ssid = extracted;
            }
            if let Some(val) = parse_u32_field(trimmed, "SecurityType") {
                security = u8::try_from(val).ok().and_then(Security::from_aosp_id);
            }
            if let Some(hidden) = parse_bool_flag(trimmed, "HiddenSsid") {
                is_hidden = hidden;
            }
            if let Some(be) = parse_bool_flag(trimmed, "Ieee80211beEnabled") {
                wifi7_requested = be;
                wifi7_explicitly_disabled = !be;
            }
            if let Some(ax) = parse_bool_flag(trimmed, "Ieee80211axEnabled") {
                wifi6_requested = Some(ax);
            }
        }

        // Do not flatten multiple instances into a fabricated single radio/aggregate rate.
        if ap_instance_count != 1 {
            freq = 0;
            bandwidth_id = None;
            reported_standard = None;
        }
        let wifi7 = is_running && reported_standard == Some(8);
        let wifi6 = is_running && matches!(reported_standard, Some(6 | 8));

        // 统一频段推导
        let band = if freq > 0 {
            Band::from_frequency(freq)
        } else {
            None
        };

        // Derive the primary once from the validated single-instance frequency.
        let channel = band.and_then(|b| b.channel_of(freq)).unwrap_or(0);

        let bandwidth = bandwidth_id.and_then(Bandwidth::from_aosp_id);
        let bandwidth_mhz = bandwidth.map(Bandwidth::mhz);
        let phy_rate_mbps = if is_running && wifi6 {
            bandwidth.map_or(0, |bw| bw.phy_rate_mbps(wifi7))
        } else {
            0
        };

        Self {
            is_running,
            ssid,
            is_hidden,
            band,
            bandwidth_mhz,
            bandwidth_id,
            frequency: freq,
            channel,
            security,
            reported_standard,
            wifi6_requested,
            wifi7_requested,
            ap_instance_count,
            phy_rate_is_estimate: true,
            wifi7,
            wifi6,
            phy_rate_mbps,
            sta_connected,
            sta_frequency,
            hostapd_11be_enabled: None,
            wifi7_explicitly_disabled,
        }
    }

    /// Serializes this hotspot state as pretty-printed JSON.
    /// 中文：转换为格式化 JSON 字符串。
    ///
    /// # Errors
    /// Returns [`serde_json::Error`] if JSON serialization fails.
    /// 中文：当 JSON 序列化失败时返回 [`serde_json::Error`]。
    pub fn to_json(&self) -> Result<String, serde_json::Error> {
        serde_json::to_string_pretty(self)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::exec::Output;
    use crate::exec::mock::MockExecutor;

    #[test]
    fn device_security_fields_distinguish_psk_transition_and_sae() {
        let psk = HotspotState::parse(include_str!("../tests/fixtures/softap-security-wpa2.txt"));
        assert_eq!(psk.security, Some(Security::Wpa2Psk));
        let transition =
            HotspotState::parse(include_str!("../tests/fixtures/softap-security-transition.txt"));
        assert_eq!(transition.security, Some(Security::Wpa2Wpa3Transition));
        assert!(
            transition
                .to_json()
                .expect("status JSON")
                .contains("\"security\": \"wpa2_wpa3\"")
        );
        assert_eq!(
            HotspotState::parse("SecurityType = 3").security,
            Some(Security::Wpa3Sae)
        );
        assert_eq!(HotspotState::parse("SecurityType = 255").security, None);
    }

    #[test]
    fn parse_running_wifi7_hotspot_dumpsys() {
        let fixture = r#"
mCurrentSoftApInfoMap={wlan2=SoftApInfo{band=BAND_5_GHZ, frequency=5180, bandwidth=6, wifiStandard=8, autoShutdownTimeoutMillis=2147483647}}
mCurrentSoftApConfiguration:
  ssid = "OPPO Find X7 Ultra SatelliteEdit"
  SecurityType = 3
  Channels = {BAND_5_GHZ=36}
  Ieee80211axEnabled = true
  Ieee80211beEnabled = true
"#;

        let state = HotspotState::parse(fixture);
        assert!(state.is_running);
        assert_eq!(state.ssid, "OPPO Find X7 Ultra SatelliteEdit");
        assert_eq!(state.band, Some(Band::B5G));
        assert_eq!(state.frequency, 5180);
        assert_eq!(state.channel, 36);
        assert_eq!(state.bandwidth_id, Some(6));
        assert_eq!(state.bandwidth_mhz, Some(160));
        assert_eq!(state.security, Some(Security::Wpa3Sae));
        assert!(!state.is_hidden);
        assert_eq!(state.wifi6_requested, Some(true));
        assert!(state.wifi7_requested);
        assert!(state.wifi7);
        assert!(state.wifi6);
        assert_eq!(state.phy_rate_mbps, 2882);

        let json = state.to_json().expect("to json");
        assert!(json.contains(r#""is_running": true"#));
        assert!(json.contains(r#""phy_rate_mbps": 2882"#));
    }

    #[test]
    fn parse_hidden_ssid_and_wifi5_request_from_softap_configuration() {
        let fixture = r#"
mCurrentSoftApInfoMap={wlan2=SoftApInfo{band=BAND_5_GHZ, frequency=5745, bandwidth=4, wifiStandard=5}}
mCurrentSoftApConfiguration:
  ssid = "HiddenLabAP"
  HiddenSsid = true
  SecurityType = 1
  Ieee80211axEnabled = false
  Ieee80211beEnabled = false
"#;
        let state = HotspotState::parse(fixture);
        assert!(state.is_running);
        assert!(state.is_hidden);
        assert_eq!(state.wifi6_requested, Some(false));
        assert!(!state.wifi7_requested);
        assert_eq!(state.reported_standard, Some(5));
        let json = state.to_json().expect("to json");
        assert!(json.contains(r#""is_hidden": true"#));
        assert!(json.contains(r#""wifi6_requested": false"#));
    }

    #[test]
    fn parse_stopped_hotspot_dumpsys() {
        let fixture = r#"
mCurrentSoftApInfoMap={}
mCurrentSoftApConfiguration:
  ssid = "MyBackupHotspot"
  SecurityType = 2
  Channels = {BAND_2_GHZ=6}
  Ieee80211axEnabled = false
  Ieee80211beEnabled = false
"#;

        let state = HotspotState::parse(fixture);
        assert!(!state.is_running);
        assert_eq!(state.ssid, "MyBackupHotspot");
        assert_eq!(state.phy_rate_mbps, 0);
    }

    #[test]
    fn query_via_executor() {
        let fixture = "SoftApInfo{frequency=5180, bandwidth=6}\nssid = \"TestAp\"\n";
        let exec = MockExecutor::new().on(
            DUMPSYS_STATUS_CMD,
            Output {
                status: 0,
                stdout: fixture.to_string(),
                stderr: String::new(),
            },
        );

        let state = HotspotState::query(&exec).expect("query status");
        assert!(state.is_running);
        assert_eq!(state.ssid, "TestAp");
        assert_eq!(state.frequency, 5180);
        assert_eq!(state.channel, 36);
    }
    #[test]
    fn requested_eht_is_not_a_runtime_protocol_or_measured_rate() {
        let state = HotspotState::parse(
            "mCurrentSoftApInfoMap {wlan2=SoftApInfo{frequency=5220, bandwidth=6, wifiStandard=6}}\nIeee80211beEnabled = true",
        );
        assert!(state.is_running);
        assert!(state.wifi7_requested);
        assert!(!state.wifi7);
        assert!(state.wifi6);
        assert_eq!(state.reported_standard, Some(6));
        assert_eq!(state.phy_rate_mbps, 2402);
        assert!(state.phy_rate_is_estimate);
    }

    #[test]
    fn unknown_protocol_and_multiple_instances_have_no_invented_rate() {
        for raw in [
            "SoftApInfo{frequency=5180, bandwidth=6}\nIeee80211beEnabled = true",
            "mCurrentSoftApInfoMap {wlan2=SoftApInfo{frequency=2412, bandwidth=2, wifiStandard=8}, wlan3=SoftApInfo{frequency=5180, bandwidth=6, wifiStandard=8}}",
        ] {
            let state = HotspotState::parse(raw);
            assert!(state.is_running);
            assert!(!state.wifi7);
            assert_eq!(state.phy_rate_mbps, 0);
            assert_eq!(state.reported_standard, None);
        }
    }

    #[test]
    fn query_failure_is_not_stopped_hotspot() {
        let exec = MockExecutor::new().on(
            DUMPSYS_STATUS_CMD,
            Output {
                status: 1,
                stdout: String::new(),
                stderr: "permission denied".into(),
            },
        );
        assert!(HotspotState::query(&exec).is_err());
    }

    #[test]
    fn collector_streams_large_dump_and_ignores_historical_managers() {
        use std::io::Write;
        use std::process::{Command, Stdio};
        // Android mksh and bash support pipefail; use bash for this host regression.
        let command = DUMPSYS_STATUS_CMD.replace("dumpsys wifi", "cat");
        let mut child = Command::new("bash")
            .arg("-c")
            .arg(command)
            .stdin(Stdio::piped())
            .stdout(Stdio::piped())
            .spawn()
            .expect("collector");
        let mut input = "unrelated dump line\n".repeat(20000);
        input.push_str("mCurrentSoftApConfiguration: ssid = \"Current\"\nSecurityType = 3\nIeee80211beEnabled = true\nmCurrentSoftApCapability: features\nmCurrentSoftApInfoMap {wlan2=SoftApInfo{frequency=5220, bandwidth=6, wifiStandard=6}}\n");
        input.push_str("mCurrentSoftApConfiguration: ssid = \"Historical\"\nmCurrentSoftApCapability: features\nmCurrentSoftApInfoMap {wlan2=SoftApInfo{frequency=2412, bandwidth=2, wifiStandard=8}}\n");
        child
            .stdin
            .take()
            .expect("stdin")
            .write_all(input.as_bytes())
            .expect("fixture");
        let out = child.wait_with_output().expect("capture");
        assert!(out.status.success());
        let state = HotspotState::parse(&String::from_utf8(out.stdout).expect("UTF8"));
        assert_eq!(state.ap_instance_count, 1);
        assert_eq!(state.ssid, "Current");
        assert_eq!(state.frequency, 5220);
        assert_eq!(state.reported_standard, Some(6));
        assert!(!state.sta_connected);
        assert_eq!(state.sta_frequency, None);
    }

    #[test]
    fn parse_connected_sta_without_leaking_ssid_or_corrupting_softap_fields() {
        let fixture = r#"
mCurrentSoftApConfiguration:
  ssid = "MyHotspot"
  SecurityType = 3
  Ieee80211beEnabled = true
mCurrentSoftApInfoMap {wlan2=SoftApInfo{bandwidth= 4, frequency= 5180, wifiStandard= 6}}
mWifiInfo SSID: "ssid=\"Evil\" frequency=2412", BSSID: f4:0a:2e:e2:ee:99, Supplicant state: COMPLETED, Frequency: 2412MHz, Net ID: 4
"#;
        let state = HotspotState::parse(fixture);
        assert!(state.is_running);
        assert_eq!(state.ssid, "MyHotspot");
        assert_eq!(state.frequency, 5180);
        assert_eq!(state.bandwidth_mhz, Some(80));
        assert!(state.sta_connected);
        assert_eq!(state.sta_frequency, Some(2412));
        let json = state.to_json().expect("json");
        assert!(json.contains(r#""sta_connected": true"#));
        assert!(json.contains(r#""sta_frequency": 2412"#));
        assert!(!json.contains("Evil"));

        let disconnected = HotspotState::parse(
            "mWifiInfo SSID: <unknown ssid>, Supplicant state: DISCONNECTED, Frequency: -1MHz\n",
        );
        assert!(!disconnected.sta_connected);
        assert_eq!(disconnected.sta_frequency, None);
    }

    #[test]
    fn query_reads_hostapd_11be_when_readable_and_omits_under_nonroot() {
        let fixture = "mCurrentSoftApConfiguration:\n  Ieee80211beEnabled = true\nmCurrentSoftApInfoMap {wlan2=SoftApInfo{bandwidth= 6, frequency= 5220, wifiStandard= 6}}\n";
        let root_exec = MockExecutor::new()
            .on_ok(DUMPSYS_STATUS_CMD, fixture)
            .on_ok("awk -F= '/^ieee80211be=/", "1\n");
        let root_state = HotspotState::query(&root_exec).expect("root status");
        assert_eq!(root_state.hostapd_11be_enabled, Some(true));
        assert!(root_state.wifi7_requested);
        assert!(!root_state.wifi7_explicitly_disabled);
        assert!(
            root_state
                .to_json()
                .expect("json")
                .contains(r#""hostapd_11be_enabled": true"#)
        );

        let adb_exec = MockExecutor::new().on_ok(DUMPSYS_STATUS_CMD, fixture);
        let adb_state = HotspotState::query(&adb_exec).expect("adb status");
        assert_eq!(adb_state.hostapd_11be_enabled, None);
        assert!(
            !adb_state
                .to_json()
                .expect("json")
                .contains("hostapd_11be_enabled")
        );

        let stripped = HotspotState::parse(
            "mCurrentSoftApConfiguration:\n  Ieee80211beEnabled = false\nmCurrentSoftApInfoMap {wlan2=SoftApInfo{bandwidth= 6, frequency= 5220, wifiStandard= 6}}\n",
        );
        assert!(!stripped.wifi7_requested);
        assert!(stripped.wifi7_explicitly_disabled);
    }
}
