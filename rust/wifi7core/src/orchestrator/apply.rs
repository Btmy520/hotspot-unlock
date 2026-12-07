//! Radio-profile application and hotspot startup use case (`ApplyRfProfileUseCase`, Layer 3).
//! 中文：【第 3 层 · 编排层】应用射频配置并拉起热点用例（`ApplyRfProfileUseCase`）。
//!
//! 流水线：设备识别 → 权限/配置校验 → 信道规划与厂商过滤 → 构建负载 →
//! 厂商前置配置 → 框架覆盖配置 → Binder 提交并重启 → 厂商后置配置 → 实测射频核对。
//! 纯配置校验在修改设备前完成；实际信道与频宽核对通过后才返回成功。

use crate::domain::{Band, ChannelPlanner, RadioProfile};
use crate::exec::PrivilegeExecutor;
use crate::orchestrator::bridge::{bridge_command, parse_control_response};
use crate::orchestrator::error::OrchestratorError;
use crate::orchestrator::payload::{ApplyPayload, BridgeRequest};
use crate::vendor::{DeviceInfo, detect_adapter};

/// Default on-device deployment path for `binderbridge.dex`.
/// 中文：默认 `binderbridge.dex` 在 Android 终端上的部署路径。
pub const DEFAULT_BRIDGE_PATH: &str = "/data/local/tmp/binderbridge.dex";

/// Strongly typed summary returned after applying a radio profile and verifying the radio.
/// 中文：执行成功后的总结摘要（强类型，供 CLI 控制台展示与 `status --json` 消费）。
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ApplySummary {
    /// Target device model identifier.
    /// 中文：设备型号。
    pub device_model: String,
    /// Identifier of the matched vendor adapter.
    /// 中文：匹配的厂商适配器标识。
    pub adapter_name: &'static str,
    /// Requested ACS candidates; firmware may override them before runtime correction.
    /// 中文：请求的 ACS 候选信道集；固件可能在运行时修正前将其覆盖。
    pub planned_channels: Vec<u8>,
    /// Whether Automatic Channel Selection (ACS) remains enabled.
    /// 中文：是否保持 ACS 自动信道选择开启。
    pub uses_acs: bool,
    /// Explicitly requested primary channel, if any.
    /// 中文：手动锁定信道（若有）。
    pub single_channel: Option<u8>,
    /// Applied channel bandwidth in MHz.
    /// 中文：信道频宽（MHz）。
    pub bandwidth_mhz: u16,
    /// Radio confirmed by consecutive samples after startup.
    /// 中文：启动后经连续采样确认的实测射频状态。
    pub verified_radio: crate::status::HotspotState,
    /// Theoretical peak PHY link rate in Mbps.
    /// 中文：理论最大 PHY 协商速率（Mbps）。
    pub phy_rate_mbps: u16,
}

/// Orchestration use case that applies a radio profile and starts the Wi-Fi 7 hotspot.
/// 中文：应用射频档案并拉起 Wi-Fi 7 热点用例。
#[derive(Debug, Clone)]
pub struct ApplyRfProfileUseCase {
    bridge_path: String,
}

impl Default for ApplyRfProfileUseCase {
    fn default() -> Self {
        Self::new(DEFAULT_BRIDGE_PATH)
    }
}

impl ApplyRfProfileUseCase {
    /// Constructs the use case with the absolute on-device path to `binderbridge.dex`.
    /// 中文：构造用例。`bridge_path` 为目标设备上 `binderbridge.dex` 的绝对路径。
    #[must_use]
    pub fn new(bridge_path: impl Into<String>) -> Self {
        Self {
            bridge_path: bridge_path.into(),
        }
    }

    /// Runs the full validation, vendor adaptation, bridge apply, and radio verification pipeline.
    /// 中文：执行完整编排流水线。
    ///
    /// # Errors
    /// 任何一步校验、厂商解锁或特权执行失败时返回精准的 [`OrchestratorError`]。
    pub fn execute(
        &self,
        profile: &RadioProfile,
        passphrase: Option<String>,
        executor: &dyn PrivilegeExecutor,
    ) -> Result<ApplySummary, OrchestratorError> {
        // Check the identity in the selected executor, never the desktop host UID.
        // A failed or unrecognized response must not reach any configuration write.
        if profile.band == Band::B6G {
            let identity = executor.exec("id -u")?;
            if !identity.success() || identity.stdout.trim() != "0" {
                return Err(OrchestratorError::RootRequired);
            }
        }

        // Step 1: 设备特征识别与适配器决策
        let dev = DeviceInfo::from_executor(executor)?;
        let adapter = detect_adapter(&dev);

        // Step 2: 规范化强制规则并严格合规校验
        let normalized = profile.normalized();
        normalized.validate()?;

        // Plan and validate the payload before touching the running radio.
        let base_channels = ChannelPlanner::plan(&normalized);
        let vendor_channels = adapter.refine_channels(base_channels, &normalized);
        let available = super::query_channels(&normalized, &self.bridge_path, executor)?;
        let refined_channels: Vec<u8> = available
            .into_iter()
            .filter(|channel| vendor_channels.contains(channel))
            .collect();
        if refined_channels.is_empty() {
            return Err(OrchestratorError::RadioVerification(
                "No usable SAP channels for this band/width / 当前频段和带宽没有可用热点信道，未修改热点"
                    .into(),
            ));
        }
        let payload = ApplyPayload::from_profile(&normalized, &refined_channels, passphrase)?;
        let planned_channels = if payload.allowed_acs_channels.is_empty() {
            normalized
                .channel
                .map_or_else(|| refined_channels.clone(), |ch| vec![ch])
        } else {
            payload.allowed_acs_channels.clone()
        };
        adapter.pre_configure(&normalized, executor)?;

        // 系统框架级覆盖配置注入（单次进程合并开启 Wi-Fi 7 与 DFS 信道支持）
        executor.exec_quiet(
            "cmd wifi force-overlay-config-value bool config_wifiSoftapIeee80211beSupported enabled true; \
             cmd wifi force-overlay-config-value bool config_wifiSoftapAcsIncludeDfs enabled true",
        );
        // The bridge validates/builds the new configuration before stopping the old AP.
        // Avoid a separate stop here: an unsupported setter must not tear down service.

        // 经由 Binder 桥接提交已校验的强类型 JSON 负载并解析结构化响应
        let start_cmd = bridge_command(&self.bridge_path, &BridgeRequest::Apply(payload))?;

        let out = executor.exec(&start_cmd)?;
        let _control = parse_control_response("apply", &out)?;

        // 厂商后置补偿不得覆写用户的自动关闭策略。
        adapter.post_configure(executor)?;

        adapter.settle_radio(&normalized, executor)?;
        let verified_radio = super::verify::verify_radio(normalized, executor)?;

        Ok(ApplySummary {
            verified_radio,
            device_model: dev.model,
            adapter_name: adapter.name(),
            planned_channels,
            uses_acs: normalized.channel_strategy().uses_acs(),
            single_channel: normalized.channel,
            bandwidth_mhz: normalized.bandwidth.mhz(),
            phy_rate_mbps: normalized.bandwidth.phy_rate_mbps(normalized.wifi7),
        })
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::domain::{Band, Bandwidth, Security};
    use crate::exec::Output;
    use crate::exec::mock::MockExecutor;

    #[test]
    fn pipeline_executes_all_steps_in_sequence() {
        let exec = MockExecutor::new()
            // Step 1: DeviceInfo
            .on_ok(crate::status::DUMPSYS_STATUS_CMD, "mCurrentSoftApInfoMap {wlan2=SoftApInfo{bandwidth= 6, frequency= 5220, wifiStandard= 6}}")
            .on(crate::vendor::DEVICE_PROPS_CMD, Output { status: 0, stdout: "OPPO\nPHY120\nOPPO\nQTI\npineapple\n".into(), stderr: String::new() })
            // Capability query must complete before any mutation.
            .on_ok("app_process -Djava.class.path='/data/local/tmp/binderbridge.dex' /data/local/tmp com.btmy.wifi7hotspot.binderbridge.Main '{\"op\":\"channels\"", "[5180,5200,5220,5240,5260,5280,5300,5320]")
            // Step 3: Oplus pre_configure
            .on("settings put secure wifi_cap_center_debug_routine 101", Output::default())
            // Step 7: Start hotspot via binder bridge
            .on("app_process -Djava.class.path='/data/local/tmp/binderbridge.dex' /data/local/tmp com.btmy.wifi7hotspot.binderbridge.Main '{\"op\":\"apply\"", Output { status: 0, stdout: "[OK] Hotspot started\n".into(), stderr: String::new() });

        let use_case = ApplyRfProfileUseCase::default();
        let profile = RadioProfile {
            band: Band::B5G,
            bandwidth: Bandwidth::W160,
            channel: None,
            security: Security::Wpa3Sae,
            wifi6: true,
            wifi7: true,
            hidden_ssid: false,
        };

        let summary = use_case
            .execute(&profile, Some("12345678".to_string()), &exec)
            .expect("pipeline execution");

        assert!(exec.commands().iter().all(|command| {
            !command.contains("ShutDownTimeout")
                && !command.contains("soft_ap_timeout_enabled")
                && !command.contains("oplus_wifi_ap_auto_disable")
                && !command.contains("wifi_hotspot_auto_shutdown")
        }));
        assert_eq!(summary.device_model, "PHY120");
        assert_eq!(summary.adapter_name, "oplus(coloros)");
        assert_eq!(summary.bandwidth_mhz, 160);
        assert_eq!(summary.phy_rate_mbps, 2882);
        assert!(summary.uses_acs);
        assert_eq!(summary.planned_channels, vec![36, 40, 44, 48, 52, 56, 60, 64]);
    }

    #[test]
    fn pipeline_aborts_early_on_invalid_profile() {
        let exec = MockExecutor::new();
        let use_case = ApplyRfProfileUseCase::default();

        // 2.4G 不支持 160M 频宽
        let invalid = RadioProfile {
            band: Band::B2G4,
            bandwidth: Bandwidth::W160,
            channel: None,
            security: Security::Wpa2Psk,
            wifi6: true,
            wifi7: false,
            hidden_ssid: false,
        };

        let err = use_case
            .execute(&invalid, None, &exec)
            .expect_err("must fail validation");

        assert!(matches!(err, OrchestratorError::ValidationMulti(_)));
    }
    #[test]
    fn unavailable_or_unknown_sap_channels_never_change_radio_configuration() {
        for response in ["[]", "[5260]", "Permission is required."] {
            let exec = MockExecutor::new().on_ok("app_process", response);
            let profile = RadioProfile {
                channel: Some(40),
                ..RadioProfile::default()
            };
            assert!(
                ApplyRfProfileUseCase::default()
                    .execute(&profile, None, &exec)
                    .is_err()
            );
            assert!(
                exec.commands()
                    .iter()
                    .all(|command| command.starts_with("getprop ") || command.contains(r#""op":"channels""#))
            );
        }
    }

    #[test]
    fn six_ghz_rejects_nonroot_failed_or_unknown_identity_before_any_other_command() {
        for (status, identity) in [
            (0, "2000\n"),
            (0, "1000\n"),
            (0, ""),
            (0, "uid=0(root)"),
            (1, "0\n"),
        ] {
            let exec = MockExecutor::new().on(
                "id -u",
                Output {
                    status,
                    stdout: identity.into(),
                    stderr: String::new(),
                },
            );
            let profile = RadioProfile {
                band: Band::B6G,
                ..RadioProfile::default()
            };
            let error = ApplyRfProfileUseCase::default()
                .execute(&profile, None, &exec)
                .expect_err("6 GHz requires a verified root executor");
            assert!(matches!(error, OrchestratorError::RootRequired));
            assert_eq!(exec.commands(), vec!["id -u"]);
        }
    }

    #[test]
    fn six_ghz_root_still_requires_usable_channels_before_any_write() {
        let exec = MockExecutor::new()
            .on_ok("id -u", "0\n")
            .on_ok("app_process", "[]");
        let profile = RadioProfile {
            band: Band::B6G,
            ..RadioProfile::default()
        };
        let error = ApplyRfProfileUseCase::default()
            .execute(&profile, None, &exec)
            .expect_err("root does not manufacture usable SAP channels");
        assert!(matches!(error, OrchestratorError::RadioVerification(_)));
        assert!(exec.commands().iter().all(|command| command == "id -u"
            || command.starts_with("getprop ")
            || command.contains(r#""op":"channels""#)));
    }

    #[test]
    fn six_ghz_root_uses_existing_usable_channels_without_country_override() {
        let exec = MockExecutor::new().on_ok("id -u", "0\n")
            .on_ok("app_process -Djava.class.path='/data/local/tmp/binderbridge.dex' /data/local/tmp com.btmy.wifi7hotspot.binderbridge.Main '{\"op\":\"channels\"", "[5955,5975,5995,6015]")
            .on_ok("app_process -Djava.class.path='/data/local/tmp/binderbridge.dex' /data/local/tmp com.btmy.wifi7hotspot.binderbridge.Main '{\"op\":\"apply\"", "[OK] Hotspot configuration accepted")
            .on_ok(crate::status::DUMPSYS_STATUS_CMD,
                "mCurrentSoftApInfoMap {wlan2=SoftApInfo{bandwidth= 4, frequency= 5975, wifiStandard= 6}}");
        let profile = RadioProfile {
            band: Band::B6G,
            bandwidth: Bandwidth::W80,
            ..RadioProfile::default()
        };
        let summary = ApplyRfProfileUseCase::default()
            .execute(&profile, None, &exec)
            .expect("supported root-only single-band path");
        assert_eq!(summary.verified_radio.frequency, 5975);
        assert_eq!(summary.planned_channels, vec![1, 5, 9, 13]);
        let commands = exec.commands();
        assert_eq!(commands.first().map(String::as_str), Some("id -u"));
        assert!(!commands.iter().any(|command| command.contains("country")
            || command.starts_with("setprop ")
            || command.starts_with("am broadcast ")));
    }

    #[test]
    fn unsupported_api_with_empty_current_6g_capability_stops_before_all_writes() {
        let exec = MockExecutor::new()
            .on_ok("id -u", "0\n")
            .on_ok("app_process", r#"{"unsupported":true}"#)
            .on_ok(
                "dumpsys wifi",
                include_str!("../../tests/fixtures/phy120-current-sap-cn.txt"),
            );
        let profile = RadioProfile {
            band: Band::B6G,
            bandwidth: Bandwidth::W20,
            ..Default::default()
        };
        let error = ApplyRfProfileUseCase::default()
            .execute(&profile, None, &exec)
            .expect_err("no device channels");
        assert!(matches!(error, OrchestratorError::RadioVerification(_)));
        assert!(exec.commands().iter().all(|command| command == "id -u"
            || command == "dumpsys wifi"
            || command.starts_with("getprop ")
            || command.contains(r#""op":"channels""#)));
    }
}
