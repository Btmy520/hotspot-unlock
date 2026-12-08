//! Generic Qualcomm fallback RF adapter (Layer 4 extension point).
//! 中文：【第 4 层扩展点】高通平台通用兜底适配器。
//!
//! 当设备未匹配到任何专有 OEM（如 OPPO / `OnePlus` / 小米）私有解锁逻辑时，
//! 由本适配器执行高通公版基础流程（兜底生效）。

use crate::domain::RadioProfile;
use crate::exec::PrivilegeExecutor;
use crate::vendor::{DeviceInfo, VendorAdapter, VendorError};

/// Generic Qualcomm chipset fallback adapter.
/// 中文：高通通用芯片组兜底适配器。
///
/// 恒定匹配（`detect() == true`），必须位于 [`REGISTRY`](crate::vendor::REGISTRY) 的最末尾。
#[derive(Debug, Clone, Copy, Default)]
pub struct GenericQualcommAdapter;

impl VendorAdapter for GenericQualcommAdapter {
    fn name(&self) -> &'static str {
        "generic(qualcomm)"
    }

    fn detect(&self, _dev: &DeviceInfo) -> bool {
        // 作为末尾兜底适配器，恒定命中
        true
    }

    fn query_clients(&self) -> Result<(bool, Vec<crate::domain::client::ClientLink>), VendorError> {
        super::qca_station::query().map_err(|error| VendorError::Telemetry(error.to_string()))
    }

    fn pre_configure(&self, _p: &RadioProfile, _e: &dyn PrivilegeExecutor) -> Result<(), VendorError> {
        // 高通公版无 ColorOS 私有 routine，直接放行
        Ok(())
    }

    fn refine_channels(&self, base: &'static [u8], _p: &RadioProfile) -> &'static [u8] {
        base
    }

    fn settle_radio(
        &self,
        profile: &RadioProfile,
        executor: &dyn PrivilegeExecutor,
    ) -> Result<(), VendorError> {
        super::oplus_channel::settle_2g4_40mhz(*profile, executor)
    }

    fn post_configure(&self, _e: &dyn PrivilegeExecutor) -> Result<(), VendorError> {
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::domain::{Band, Bandwidth, Security};
    use crate::exec::mock::MockExecutor;

    #[test]
    fn generic_always_matches_and_passes_through() {
        let adapter = GenericQualcommAdapter;
        let dev = DeviceInfo {
            brand: "Google".to_string(),
            model: "Pixel 8".to_string(),
            manufacturer: "Google".to_string(),
            soc_manufacturer: "Google".to_string(),
            board_platform: "zuma".to_string(),
        };
        assert!(adapter.detect(&dev));
        assert_eq!(adapter.name(), "generic(qualcomm)");

        let profile = RadioProfile {
            band: Band::B5G,
            bandwidth: Bandwidth::W160,
            channel: None,
            security: Security::Wpa3Sae,
            ..RadioProfile::default()
        };

        let exec = MockExecutor::new();
        assert!(adapter.pre_configure(&profile, &exec).is_ok());
        assert!(adapter.post_configure(&exec).is_ok());
        assert_eq!(adapter.refine_channels(&[36, 40], &profile), &[36, 40]);
    }

    #[test]
    fn generic_adapter_settle_radio_enables_2g4_40mhz_obss_widening() {
        let adapter = GenericQualcommAdapter;
        let profile = RadioProfile {
            band: Band::B2G4,
            bandwidth: Bandwidth::W40,
            channel: None,
            ..RadioProfile::default()
        };
        let exec = MockExecutor::new().on_ok(
            crate::status::DUMPSYS_STATUS_CMD,
            "mCurrentSoftApInfoMap {wlan2=SoftApInfo{bandwidth= 3, frequency= 2462, wifiStandard= 4}}",
        );
        assert!(adapter.settle_radio(&profile, &exec).is_ok());
    }
}
