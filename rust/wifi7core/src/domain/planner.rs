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

use crate::domain::{channel, Band, RadioProfile};

/// 基础信道规划器。
#[derive(Debug, Clone, Copy, Default)]
pub struct ChannelPlanner;

impl ChannelPlanner {
    /// 根据配置档案计算基础推荐/合法信道集。
    ///
    /// 若策略为 ACS 约束策略（如 160M / 80M 捆绑），优先返回 ACS 连续约束信道切片；
    /// 若策略为手动或自适应模式，返回当前频段的标准全量合法信道切片。
    #[must_use]
    pub const fn plan(profile: &RadioProfile) -> &'static [u8] {
        let strategy_channels = profile.channel_strategy().acs_channels();
        if !strategy_channels.is_empty() {
            return strategy_channels;
        }

        match profile.band {
            Band::B2G4 => channel::BAND2G4_ALL,
            Band::B5G => channel::BAND5_ALL,
            Band::B6G => channel::BAND6G_PSC,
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
            wifi7: true,
        };
        assert_eq!(ChannelPlanner::plan(&profile), channel::UNII_1_2A_160M);
    }

    #[test]
    fn plan_2g4_manual_returns_band2g4_all() {
        let profile = RadioProfile {
            band: Band::B2G4,
            bandwidth: Bandwidth::W20,
            channel: Some(6),
            security: Security::Wpa2Psk,
            wifi7: false,
        };
        assert_eq!(ChannelPlanner::plan(&profile), channel::BAND2G4_ALL);
    }

    #[test]
    fn plan_6g_returns_psc_channels() {
        let profile = RadioProfile {
            band: Band::B6G,
            bandwidth: Bandwidth::W320,
            channel: None,
            security: Security::Wpa3Sae,
            wifi7: true,
        };
        assert_eq!(ChannelPlanner::plan(&profile), channel::BAND6G_PSC);
    }
}
