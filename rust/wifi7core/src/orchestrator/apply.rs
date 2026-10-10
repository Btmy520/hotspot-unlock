//! 【第 3 层 · 编排层】应用射频配置并拉起热点用例（ApplyRfProfileUseCase）。
//!
//! 完整贯穿 8 步类型安全编排流水线：
//! 1. `detect` 设备识别与适配器选择
//! 2. `normalize` 强制规则（如 6G 强制 WPA3）与合规校验
//! 3. `pre_configure` 厂商射频功率放大器解锁例程注入
//! 4. `plan` 基础连续信道集规划（纯函数）
//! 5. `refine` 厂商特性信道过滤
//! 6. `stop` 释放旧热点与射频占用
//! 7. `commit` 组装强类型 JSON 载荷并调用 Binder 桥接执行
//! 8. `post_configure` 厂商后置防休眠配置锁定

use crate::domain::{Band, ChannelPlanner, RadioProfile};
use crate::exec::PrivilegeExecutor;
use crate::orchestrator::bridge::{bridge_command, check_bridge_output};
use crate::orchestrator::error::OrchestratorError;
use crate::orchestrator::payload::{ApplyPayload, BridgeRequest};
use crate::vendor::{detect_adapter, DeviceInfo};

/// 默认 `binderbridge.dex` 在 Android 终端上的部署路径。
pub const DEFAULT_BRIDGE_PATH: &str = "/data/local/tmp/binderbridge.dex";

/// 执行成功后的总结摘要（强类型，供 CLI 控制台展示与 `status --json` 消费）。
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ApplySummary {
    /// 设备型号
    pub device_model: String,
    /// 匹配的厂商适配器标识
    pub adapter_name: &'static str,
    /// 最终下发给 hostapd 的信道集合
    pub planned_channels: Vec<u8>,
    /// 是否保持 ACS 开启
    pub uses_acs: bool,
    /// 手动锁定信道（若有）
    pub single_channel: Option<u8>,
    /// 信道频宽 (MHz)
    pub bandwidth_mhz: u16,
    /// 理论最大 PHY 协商速率 (Mbps)
    pub phy_rate_mbps: u16,
}

/// 应用射频档案并拉起 Wi-Fi 7 热点用例。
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
    /// 构造用例。`bridge_path` 为目标设备上 `binderbridge.dex` 的绝对路径。
    #[must_use]
    pub fn new(bridge_path: impl Into<String>) -> Self {
        Self {
            bridge_path: bridge_path.into(),
        }
    }

    /// 执行完整编排流水线。
    ///
    /// # Errors
    /// 任何一步校验、厂商解锁或特权执行失败时返回精准的 [`OrchestratorError`]。
    pub fn execute(
        &self,
        profile: &RadioProfile,
        passphrase: Option<String>,
        executor: &dyn PrivilegeExecutor,
    ) -> Result<ApplySummary, OrchestratorError> {
        // Step 1: 设备特征识别与适配器决策
        let dev = DeviceInfo::from_executor(executor)?;
        let adapter = detect_adapter(&dev);

        // Step 2: 规范化强制规则并严格合规校验
        let normalized = profile.normalized();
        normalized.validate()?;

        // Step 3: 厂商前置解锁（如 ColorOS routine 101）
        adapter.pre_configure(&normalized, executor)?;

        // Step 4: 基础信道规划（纯函数）
        let base_channels = ChannelPlanner::plan(&normalized);

        // Step 5: 厂商合规/硬件过滤细化
        let refined_channels = adapter.refine_channels(base_channels, &normalized);

        // 系统框架级覆盖配置注入（开启 Wi-Fi 7、DFS 信道支持及 6GHz 频段）
        executor.exec_quiet(
            "cmd wifi force-overlay-config-value bool config_wifiSoftapIeee80211beSupported enabled true",
        );
        executor.exec_quiet(
            "cmd wifi force-overlay-config-value bool config_wifiSoftapAcsIncludeDfs enabled true",
        );
        if normalized.band == Band::B6G {
            executor.exec_quiet(
                "cmd wifi force-overlay-config-value bool config_wifiSoftap6ghzSupported enabled true",
            );
        }

        // Step 6: 关停旧热点与释放旧射频绑定（best-effort，幂等；
        // 桥内 handleApply 启动前亦会再 stop 一次并休眠 600ms 等待射频释放）
        let stop_cmd = bridge_command(&self.bridge_path, &BridgeRequest::Stop)?;
        executor.exec_quiet(&stop_cmd);

        // Step 7: 组装强类型 JSON 协议载荷并经由 Binder 桥接下发
        let payload = ApplyPayload::from_profile(&normalized, refined_channels, passphrase);
        let start_cmd = bridge_command(&self.bridge_path, &BridgeRequest::Apply(payload))?;

        let out = executor.exec_checked(&start_cmd)?;
        check_bridge_output(&out)?;

        // Step 8: 厂商后置补偿逻辑（如防休眠锁定）
        adapter.post_configure(executor)?;

        Ok(ApplySummary {
            device_model: dev.model,
            adapter_name: adapter.name(),
            planned_channels: refined_channels.to_vec(),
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
    use crate::exec::mock::MockExecutor;
    use crate::exec::Output;

    #[test]
    fn pipeline_executes_all_steps_in_sequence() {
        let exec = MockExecutor::new()
            // Step 1: DeviceInfo
            .on("getprop ro.product.brand", Output { status: 0, stdout: "OPPO\n".into(), stderr: String::new() })
            .on("getprop ro.product.model", Output { status: 0, stdout: "PHY120\n".into(), stderr: String::new() })
            .on("getprop ro.product.manufacturer", Output { status: 0, stdout: "OPPO\n".into(), stderr: String::new() })
            .on("getprop ro.soc.manufacturer", Output { status: 0, stdout: "QTI\n".into(), stderr: String::new() })
            .on("getprop ro.board.platform", Output { status: 0, stdout: "pineapple\n".into(), stderr: String::new() })
            // Step 3: Oplus pre_configure
            .on("settings put secure wifi_cap_center_debug_routine 101", Output::default())
            // Step 6: Stop old hotspot
            .on("app_process -Djava.class.path=/data/local/tmp/binderbridge.dex /data/local/tmp com.btmy.wifi7hotspot.binderbridge.Main '{\"op\":\"stop\"}'", Output::default())
            // Step 7: Start hotspot via binder bridge
            .on("app_process -Djava.class.path=/data/local/tmp/binderbridge.dex /data/local/tmp com.btmy.wifi7hotspot.binderbridge.Main '{\"op\":\"apply\"", Output { status: 0, stdout: "[OK] Hotspot started\n".into(), stderr: String::new() })
            // Step 8: Oplus post_configure (anti-sleep)
            .on("cmd wifi force-overlay-config-value", Output::default())
            .on("settings put global soft_ap_timeout_enabled 0", Output::default())
            .on("settings put system oplus_wifi_ap_auto_disable 0", Output::default())
            .on("settings put global wifi_hotspot_auto_shutdown 0", Output::default());

        let use_case = ApplyRfProfileUseCase::default();
        let profile = RadioProfile {
            band: Band::B5G,
            bandwidth: Bandwidth::W160,
            channel: None,
            security: Security::Wpa3Sae,
            wifi7: true,
        };

        let summary = use_case
            .execute(&profile, Some("12345678".to_string()), &exec)
            .expect("pipeline execution");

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
            wifi7: false,
        };

        let err = use_case
            .execute(&invalid, None, &exec)
            .expect_err("must fail validation");

        assert!(matches!(err, OrchestratorError::ValidationMulti(_)));
    }
}
