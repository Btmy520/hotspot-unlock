//! 【第 4 层扩展点】OPPO / `OnePlus` / realme（`ColorOS`）专属射频适配器。
//!
//! 负责接管 `ColorOS` 底层 `wifi_cap_center` 的 160MHz 射频功率放大器放行例程
//! 与热点防休眠超时锁定逻辑（现网业务逻辑平移与解耦封装）。

use crate::domain::{Band, Bandwidth, RadioProfile};
use crate::exec::PrivilegeExecutor;
use crate::vendor::{DeviceInfo, VendorAdapter, VendorError};

/// `ColorOS` 160MHz 射频功率放大器开启例程代码。
pub const ROUTINE_ENABLE_160M: u32 = 101;

/// `ColorOS` 160MHz 射频功率放大器关闭例程代码。
pub const ROUTINE_DISABLE_160M: u32 = 102;

/// OPPO / `OnePlus` / realme 体系（`ColorOS`）适配器。
#[derive(Debug, Clone, Copy, Default)]
pub struct OplusAdapter;

impl OplusAdapter {
    /// 判断品牌或制造商字符串是否属于欧加体系。
    fn is_oplus_brand(val: &str) -> bool {
        let lower = val.to_ascii_lowercase();
        lower.contains("oppo") || lower.contains("oneplus") || lower.contains("realme")
    }
}

impl VendorAdapter for OplusAdapter {
    fn name(&self) -> &'static str {
        "oplus(coloros)"
    }

    fn detect(&self, dev: &DeviceInfo) -> bool {
        Self::is_oplus_brand(&dev.brand) || Self::is_oplus_brand(&dev.manufacturer)
    }

    fn query_clients(&self) -> Result<(bool, Vec<crate::domain::client::ClientLink>), VendorError> {
        super::qca_station::query().map_err(|error| VendorError::Telemetry(error.to_string()))
    }

    fn pre_configure(&self, p: &RadioProfile, e: &dyn PrivilegeExecutor) -> Result<(), VendorError> {
        // 仅在 5GHz 频段下调度 ColorOS 射频功率放大器例程
        if p.band == Band::B5G {
            let routine_cmd = if p.bandwidth >= Bandwidth::W160 {
                ROUTINE_ENABLE_160M
            } else {
                ROUTINE_DISABLE_160M
            };
            let cmd = format!("settings put secure wifi_cap_center_debug_routine {routine_cmd}");
            // 对齐旧实现：采用 best-effort 模式（静默执行，不阻断主流程）
            e.exec_quiet(&cmd);
        }

        Ok(())
    }

    fn refine_channels(&self, base: &'static [u8], _p: &RadioProfile) -> &'static [u8] {
        // ColorOS 完美支持 UNII-1/2A 连续 160MHz 信道簇，直接透传基础规划集
        base
    }

    fn settle_radio(
        &self,
        profile: &RadioProfile,
        executor: &dyn PrivilegeExecutor,
    ) -> Result<(), VendorError> {
        super::oplus_channel::settle(*profile, executor)
    }

    fn post_configure(&self, e: &dyn PrivilegeExecutor) -> Result<(), VendorError> {
        // 热点启动后执行 ColorOS 防休眠锁闭（锁死 24.8 天防自动关闭热点），
        // 命令组统一维护于 vendor::ANTI_SLEEP_LOCK_COMMANDS 单一事实来源。
        for cmd in crate::vendor::ANTI_SLEEP_LOCK_COMMANDS {
            e.exec_quiet(cmd);
        }
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::domain::{Band, Bandwidth, Security};
    use crate::exec::mock::MockExecutor;

    #[test]
    fn detects_oppo_oneplus_and_realme() {
        let adapter = OplusAdapter;

        let oppo = DeviceInfo {
            brand: "OPPO".to_string(),
            model: "PHY120".to_string(),
            manufacturer: "OPPO".to_string(),
            soc_manufacturer: "QTI".to_string(),
            board_platform: "pineapple".to_string(),
        };
        assert!(adapter.detect(&oppo));

        let oneplus = DeviceInfo {
            brand: "OnePlus".to_string(),
            model: "PJD110".to_string(),
            manufacturer: "OnePlus".to_string(),
            soc_manufacturer: "QTI".to_string(),
            board_platform: "pineapple".to_string(),
        };
        assert!(adapter.detect(&oneplus));

        let realme = DeviceInfo {
            brand: "realme".to_string(),
            model: "RMX3850".to_string(),
            manufacturer: "realme".to_string(),
            soc_manufacturer: "QTI".to_string(),
            board_platform: "pineapple".to_string(),
        };
        assert!(adapter.detect(&realme));

        let xiaomi = DeviceInfo {
            brand: "Xiaomi".to_string(),
            model: "23127PN0CC".to_string(),
            manufacturer: "Xiaomi".to_string(),
            soc_manufacturer: "Qualcomm".to_string(),
            board_platform: "pineapple".to_string(),
        };
        assert!(!adapter.detect(&xiaomi));
    }

    #[test]
    fn pre_configure_emits_routine_101_for_160m() {
        let adapter = OplusAdapter;
        let profile = RadioProfile {
            band: Band::B5G,
            bandwidth: Bandwidth::W160,
            channel: None,
            security: Security::Wpa3Sae,
            wifi7: true,
        };

        let exec = MockExecutor::new();
        assert!(adapter.pre_configure(&profile, &exec).is_ok());

        let cmds = exec.commands();
        assert_eq!(cmds.len(), 1);
        assert_eq!(cmds[0], "settings put secure wifi_cap_center_debug_routine 101");
    }

    #[test]
    fn pre_configure_emits_routine_102_for_80m() {
        let adapter = OplusAdapter;
        let profile = RadioProfile {
            band: Band::B5G,
            bandwidth: Bandwidth::W80,
            channel: None,
            security: Security::Wpa3Sae,
            wifi7: true,
        };

        let exec = MockExecutor::new();
        assert!(adapter.pre_configure(&profile, &exec).is_ok());

        let cmds = exec.commands();
        assert_eq!(cmds.len(), 1);
        assert_eq!(cmds[0], "settings put secure wifi_cap_center_debug_routine 102");
    }

    #[test]
    fn post_configure_executes_anti_sleep_suite() {
        let adapter = OplusAdapter;
        let exec = MockExecutor::new();

        assert!(adapter.post_configure(&exec).is_ok());
        let cmds = exec.commands();
        assert_eq!(cmds.len(), 4);
        assert!(cmds
            .iter()
            .any(|c| c.contains("config_wifiFrameworkSoftApShutDownTimeoutMilliseconds")));
        assert!(cmds.iter().any(|c| c.contains("oplus_wifi_ap_auto_disable 0")));
    }
}
