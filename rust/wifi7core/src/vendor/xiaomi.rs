//! Xiaomi / Redmi / POCO (`HyperOS` / `MIUI`) RF adapter (Layer 4 extension point).
//! 中文：【第 4 层扩展点】小米 / Redmi / POCO（`HyperOS` / `MIUI`）专属射频适配器。
//!
//! 针对国行 `HyperOS` 在 `country CN: DFS-UNSET` 下 `getUsableChannels` 仍上报 DFS 信道（52~64）的问题，
//! 在自动信道（ACS）模式下将 5 GHz 候选主信道收窄至非 DFS 信道，避免 ACS 误选 DFS 主信道导致
//! 60 秒 CAC 静默超时或底层拒播；用户显式手动指定信道时仍原样放行。

use crate::domain::{Band, Bandwidth, RadioProfile, channel};
use crate::vendor::{DeviceInfo, VendorAdapter, VendorError};

/// Non-DFS 5 GHz 40/80 MHz primaries (UNII-1 + UNII-3 excluding standalone ch 165).
/// 中文：5 GHz 40/80 MHz 非 DFS 主信道集（UNII-1 + UNII-3，不含独立 20 MHz 信道 165）。
const NON_DFS_5G_WIDE: &[u8] = &[36, 40, 44, 48, 149, 153, 157, 161];

/// Non-DFS 5 GHz 20 MHz primaries (UNII-1 + UNII-3).
/// 中文：5 GHz 20 MHz 非 DFS 主信道集（UNII-1 + UNII-3）。
const NON_DFS_5G_ALL: &[u8] = &[36, 40, 44, 48, 149, 153, 157, 161, 165];

/// Vendor adapter for Xiaomi, Redmi, and POCO (`HyperOS` / `MIUI`) devices.
/// 中文：小米 / Redmi / POCO 体系（`HyperOS` / `MIUI`）射频适配器。
#[derive(Debug, Clone, Copy, Default)]
pub struct XiaomiAdapter;

impl XiaomiAdapter {
    fn is_xiaomi_brand(val: &str) -> bool {
        val.eq_ignore_ascii_case("xiaomi")
            || val.eq_ignore_ascii_case("redmi")
            || val.eq_ignore_ascii_case("poco")
    }
}

impl VendorAdapter for XiaomiAdapter {
    fn name(&self) -> &'static str {
        "xiaomi(hyperos)"
    }

    fn detect(&self, dev: &DeviceInfo) -> bool {
        Self::is_xiaomi_brand(&dev.brand) || Self::is_xiaomi_brand(&dev.manufacturer)
    }

    fn query_clients(&self) -> Result<(bool, Vec<crate::domain::client::ClientLink>), VendorError> {
        super::query_qca_clients()
    }

    fn refine_channels(&self, base: &'static [u8], p: &RadioProfile) -> &'static [u8] {
        // Only filter DFS primaries during Auto ACS so explicit manual DFS selection stays possible.
        if p.band == Band::B5G && p.channel.is_none() {
            return match p.bandwidth {
                Bandwidth::W160 | Bandwidth::W320 => channel::UNII_1_80M,
                Bandwidth::W80 | Bandwidth::W40 => NON_DFS_5G_WIDE,
                Bandwidth::W20 => NON_DFS_5G_ALL,
            };
        }
        base
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::domain::Security;

    #[test]
    fn detects_xiaomi_redmi_and_poco() {
        let adapter = XiaomiAdapter;
        for (brand, mfr) in [("Xiaomi", "Xiaomi"), ("Redmi", "Xiaomi"), ("POCO", "Xiaomi")] {
            let dev = DeviceInfo {
                brand: brand.to_string(),
                model: "2211133C".to_string(),
                manufacturer: mfr.to_string(),
                soc_manufacturer: "QTI".to_string(),
                board_platform: "kalama".to_string(),
            };
            assert!(adapter.detect(&dev));
        }

        let oppo = DeviceInfo {
            brand: "OPPO".to_string(),
            model: "PHY120".to_string(),
            manufacturer: "OPPO".to_string(),
            soc_manufacturer: "QTI".to_string(),
            board_platform: "pineapple".to_string(),
        };
        assert!(!adapter.detect(&oppo));
    }

    #[test]
    fn auto_acs_5g_avoids_dfs_primaries_while_manual_preserves_base() {
        let adapter = XiaomiAdapter;
        let auto_160 = RadioProfile {
            band: Band::B5G,
            bandwidth: Bandwidth::W160,
            channel: None,
            security: Security::Wpa3Sae,
            ..RadioProfile::default()
        };
        assert_eq!(
            adapter.refine_channels(channel::BAND5_160M, &auto_160),
            &[36, 40, 44, 48]
        );

        let auto_80 = RadioProfile {
            bandwidth: Bandwidth::W80,
            ..auto_160
        };
        assert_eq!(
            adapter.refine_channels(channel::BAND5_WIDE, &auto_80),
            &[36, 40, 44, 48, 149, 153, 157, 161]
        );

        let manual_dfs = RadioProfile {
            channel: Some(64),
            ..auto_160
        };
        assert_eq!(
            adapter.refine_channels(channel::BAND5_160M, &manual_dfs),
            channel::BAND5_160M
        );
    }
}
