//! 【第 2 层 · 领域模型】信道基础规划器（ChannelPlanner 纯函数）。
//!
//! 负责根据 [`RadioProfile`] 计算出基础候选信道集合。
//!
//! # 架构边界（消灭硬伤 3）
//!
//! - **规划器职责**：根据物理频段与频宽规范产出**标准基础信道集**（纯函数，零平台依赖）；
//! - **厂商适配器职责**：调用 [`VendorAdapter::refine_channels`](crate::vendor::VendorAdapter::refine_channels)
//!   对基础集做合规/硬件过滤（装饰器语义）；
//! - 厂商 PR 只需关注本厂特定差异，无需重写规划逻辑。

use crate::domain::{Band, RadioProfile, channel};

/// 基础信道规划器。
#[derive(Debug, Clone, Copy, Default)]
pub struct ChannelPlanner;

impl ChannelPlanner {
    /// 根据配置档案计算基础推荐/合法信道集。
    ///
    /// Tables depend on band and width, independently of auto/exact selection.
    /// Platform SAP capabilities narrow this standard plan in the orchestration layer.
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
