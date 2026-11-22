//! # 【蓝图第 1/2 层交互】零 ART 状态查询与强类型解析器（status）
//!
//! 替代旧 Java 端的裸正则匹配与四条并行 if-else 链（消灭硬伤）；
//! 直接经由特权执行器查询 `dumpsys wifi` 输出，在原生空间以纯文本扫描完成解析，
//! 交付零 ART 启动开销（< 5ms）、强类型的 [`HotspotState`]。

use serde::{Deserialize, Serialize};

use crate::domain::{Band, Bandwidth, Security};
use crate::exec::{ExecError, PrivilegeExecutor};

/// `dumpsys wifi` 中热点状态查询的组合 shell 命令。
pub const DUMPSYS_STATUS_CMD: &str = r"set -o pipefail; dumpsys wifi | awk '
/mCurrentSoftApConfiguration/ && !config_seen { config_seen=1; config=1 }
config && /mCurrentSoftApCapability/ { config=0 }
config { print }
/mCurrentSoftApInfoMap/ && !map_seen { print; map_seen=1 }
'";

/// 当前热点运行状态强类型数据载体。
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
// Preserve existing JSON boolean fields while separating request intent and report evidence.
#[allow(clippy::struct_excessive_bools)]
pub struct HotspotState {
    /// 热点是否处于运行中
    pub is_running: bool,
    /// 热点广播 SSID
    pub ssid: String,
    /// 是否隐藏广播 SSID (Hidden SSID)
    #[serde(default)]
    pub is_hidden: bool,
    /// 当前工作频段（`"2.4g" / "5g" / "6g"`）
    pub band: Option<Band>,
    /// 信道频宽档位 (MHz，如 160, 80, 40, 20)
    pub bandwidth_mhz: Option<u16>,
    /// AOSP 内部频宽常量 ID（如 160M=6, 80M=4）
    pub bandwidth_id: Option<u8>,
    /// 射频工作频率 (MHz)
    pub frequency: u32,
    /// 当前主信道号
    pub channel: u8,
    /// 安全加密模式
    pub security: Option<Security>,
    /// Framework `SoftApInfo` protocol report; not client negotiation or air capture.
    pub reported_standard: Option<u8>,
    /// Configuration intent for 802.11ax, kept separate from the runtime protocol report.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub wifi6_requested: Option<bool>,
    /// Configuration intent, kept separate from the runtime protocol report.
    pub wifi7_requested: bool,
    /// Number of AP instances observed in the current runtime snapshot.
    pub ap_instance_count: usize,
    /// Whether `phy_rate_mbps` is a theoretical 2x2 estimate (never measured throughput).
    pub phy_rate_is_estimate: bool,
    /// 是否由 `SoftApInfo` 报告 Wi-Fi 7 (802.11be)
    pub wifi7: bool,
    /// 是否开启 Wi-Fi 6 (802.11ax)
    pub wifi6: bool,
    /// 理论最大物理层协商速率 (Mbps)
    pub phy_rate_mbps: u16,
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

impl HotspotState {
    /// 经由特权执行器执行 `dumpsys wifi` 并解析出强类型热点状态。
    ///
    /// # Errors
    /// 进程无法启动或 IO 异常时抛出 [`ExecError`]。
    pub fn query(executor: &dyn PrivilegeExecutor) -> Result<Self, ExecError> {
        let out = executor.exec_checked(DUMPSYS_STATUS_CMD)?;
        Ok(Self::parse(&out.stdout))
    }

    /// 纯函数：扫描 `dumpsys wifi` 文本构建状态对象。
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
        let mut reported_standard = None;
        let ap_instance_count = raw.matches("SoftApInfo{").count();

        for line in raw.lines() {
            let trimmed = line.trim();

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
            if let Some(idx) = trimmed.find("ssid") {
                let rest = &trimmed[idx + 4..];
                if let Some(start_quote) = rest.find('"') {
                    if let Some(end_quote) = rest[start_quote + 1..].find('"') {
                        let extracted = &rest[start_quote + 1..start_quote + 1 + end_quote];
                        if !extracted.is_empty() {
                            ssid = extracted.to_string();
                        }
                    }
                }
            }
            if let Some(val) = parse_u32_field(trimmed, "SecurityType") {
                security = u8::try_from(val).ok().and_then(Security::from_aosp_id);
            }
            if let Some(hidden) = parse_bool_flag(trimmed, "HiddenSsid") {
                is_hidden = hidden;
            }
            if parse_bool_flag(trimmed, "Ieee80211beEnabled") == Some(true) {
                wifi7_requested = true;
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
        }
    }

    /// 转换为格式化 JSON 字符串。
    ///
    /// # Errors
    /// 当 JSON 序列化失败时返回 [`serde_json::Error`]。
    pub fn to_json(&self) -> Result<String, serde_json::Error> {
        serde_json::to_string_pretty(self)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::exec::mock::MockExecutor;
    use crate::exec::Output;

    #[test]
    fn device_security_fields_distinguish_psk_transition_and_sae() {
        let psk = HotspotState::parse(include_str!("../tests/fixtures/softap-security-wpa2.txt"));
        assert_eq!(psk.security, Some(Security::Wpa2Psk));
        let transition =
            HotspotState::parse(include_str!("../tests/fixtures/softap-security-transition.txt"));
        assert_eq!(transition.security, Some(Security::Wpa2Wpa3Transition));
        assert!(transition
            .to_json()
            .expect("status JSON")
            .contains("\"security\": \"wpa2_wpa3\""));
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
        let state = HotspotState::parse("mCurrentSoftApInfoMap {wlan2=SoftApInfo{frequency=5220, bandwidth=6, wifiStandard=6}}\nIeee80211beEnabled = true");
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
    }
}
