//! Pure base channel planner (`ChannelPlanner`) for the domain layer.
//!
//! Computes standard candidate channel tables from a [`RadioProfile`], leaving vendor-specific
//! compliance and hardware filtering to
//! [`VendorAdapter::refine_channels`](crate::vendor::VendorAdapter::refine_channels).
//!
//! 中文：【第 2 层 · 领域模型】信道基础规划器（`ChannelPlanner` 纯函数）。
//! 依据 [`RadioProfile`] 输出零平台依赖的标准基础信道集；厂商适配器通过
//! [`VendorAdapter::refine_channels`](crate::vendor::VendorAdapter::refine_channels)
//! 做装饰器式过滤，无需重写规划逻辑。

use crate::domain::{Band, RadioProfile, channel};

/// Pure base channel planner.
/// 中文：基础信道规划器。
#[derive(Debug, Clone, Copy, Default)]
pub struct ChannelPlanner;

impl ChannelPlanner {
    /// Computes the standard candidate channel table for the given profile.
    ///
    /// Tables depend on band and width, independently of auto/exact selection.
    /// Platform SAP capabilities narrow this standard plan in the orchestration layer.
    ///
    /// 中文：根据配置档案计算基础推荐/合法信道集（按频段与频宽查表，编排层再按设备 SAP 能力收窄）。
    #[must_use]
    pub const fn plan(profile: &RadioProfile) -> &'static [u8] {
        match profile.band {
            Band::B2G4 => channel::BAND2G4_ALL,
            Band::B5G => match profile.bandwidth {
                crate::domain::Bandwidth::W20 => channel::BAND5_ALL,
                crate::domain::Bandwidth::W40 | crate::domain::Bandwidth::W80 => channel::BAND5_WIDE,
                crate::domain::Bandwidth::W160 | crate::domain::Bandwidth::W320 => channel::BAND5_160M,
            },
            Band::B6G => match profile.bandwidth {
                crate::domain::Bandwidth::W20 => channel::BAND6G_ALL,
                crate::domain::Bandwidth::W40 => channel::BAND6G_40M,
                crate::domain::Bandwidth::W80
                | crate::domain::Bandwidth::W160
                | crate::domain::Bandwidth::W320 => channel::BAND6G_WIDE,
            },
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::domain::{Bandwidth, Security};

    #[test]
    fn plan_160m_returns_contiguous_set() {
        let profile = RadioProfile {
            band: Band::B5G,
            bandwidth: Bandwidth::W160,
            channel: None,
            security: Security::Wpa3Sae,
            ..RadioProfile::default()
        };
        assert_eq!(ChannelPlanner::plan(&profile), channel::BAND5_160M);
    }

    #[test]
    fn plan_2g4_manual_returns_band2g4_all() {
        let profile = RadioProfile {
            band: Band::B2G4,
            bandwidth: Bandwidth::W20,
            channel: Some(6),
            security: Security::Wpa2Psk,
            wifi7: false,
            ..RadioProfile::default()
        };
        assert_eq!(ChannelPlanner::plan(&profile), channel::BAND2G4_ALL);
    }

    #[test]
    fn plan_6g_includes_non_psc_primaries() {
        let profile = RadioProfile {
            band: Band::B6G,
            bandwidth: Bandwidth::W320,
            channel: None,
            security: Security::Wpa3Sae,
            ..RadioProfile::default()
        };
        assert_eq!(ChannelPlanner::plan(&profile), channel::BAND6G_WIDE);
    }
}
