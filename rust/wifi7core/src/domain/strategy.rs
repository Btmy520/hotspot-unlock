//! 【第 2 层 · 领域模型】ACS 信道策略纯函数推导（规划器模式）。
//!
//! 取代旧 `HotspotEngine.applyAndStartHotspot` 中约 40 行的策略选择分支链：
//!
//! ```java
//! // 旧代码（已消灭）:
//! if (bandConst == BAND_5GHZ && bandwidth >= 160) { ... }
//! else if (bandConst == BAND_5GHZ && bandwidth >= 80) { ... }
//! else if (channel > 0) { ... }
//! else { ... }
//! ```
//!
//! 推导为**纯函数**：相同输入永远得到相同策略，真值表可完整单测穷举。

use crate::domain::{channel, Band, Bandwidth};

/// ACS 信道约束策略。
///
/// 每个变体显式命名一种射频行为语义，调用方（编排层）按变体分发执行，
/// 不再散落隐式分支。
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ChannelStrategy {
    /// ACS 约束连续 160MHz 集（UNII-1+2A，满血主力路径）
    Acs160M,
    /// ACS 约束 UNII-1 80MHz 集（偏好信道 < 149）
    Acs80MLow,
    /// ACS 约束 UNII-3 80MHz 集（偏好信道 ≥ 149 或未指定，对齐旧默认）
    Acs80MHigh,
    /// 手动锁定信道。
    ///
    /// **已知风险**：Android AIDL 缺失中心频率参数，hostapd 会回落频宽
    /// （详见 README「手动锁定信道 36 跌落至 40M/20M 的 Bug 根因」），
    /// 仅应在窄频宽（≤40M）或调试场景使用。
    Manual(u8),
    /// 不施加任何约束，hostapd 全自适应选频。
    Auto,
}

impl ChannelStrategy {
    /// 由 `(频段, 频宽, 偏好信道)` 唯一推导策略。
    ///
    /// 各 match 臂注释逐行对齐旧 Java 策略链，保证行为零回归；
    /// 非法组合（如 2.4G + 160M）由
    /// [`RadioProfile::validate`](crate::domain::RadioProfile::validate)
    /// 在上游拦截，不会到达本函数。
    #[must_use]
    pub const fn resolve(band: Band, bw: Bandwidth, preferred: Option<u8>) -> Self {
        match (band, bw) {
            // 旧代码: if (band == BAND_5GHZ && bandwidth >= 160)
            (Band::B5G, Bandwidth::W160 | Bandwidth::W320) => Self::Acs160M,
            // 旧代码: else if (band == BAND_5GHZ && bandwidth >= 80)
            //   内层三元: (channel >= 149 || channel == 0) ? UNII_3 : UNII_1
            (Band::B5G, Bandwidth::W80) => match preferred {
                Some(ch) if ch < 149 => Self::Acs80MLow,
                _ => Self::Acs80MHigh,
            },
            // 旧代码: else if (channel > 0)
            _ => match preferred {
                Some(ch) => Self::Manual(ch),
                None => Self::Auto,
            },
        }
    }

    /// 该策略需下发给 hostapd 的 ACS 约束信道集。
    ///
    /// `Manual` / `Auto` 返回空切片（此时不应调用 `setAllowedAcsChannels`）。
    /// 返回值零堆分配，直接引用 [`channel`] 模块的静态表。
    #[must_use]
    pub const fn acs_channels(self) -> &'static [u8] {
        match self {
            Self::Acs160M => channel::UNII_1_2A_160M,
            Self::Acs80MLow => channel::UNII_1_80M,
            Self::Acs80MHigh => channel::UNII_3_80M,
            Self::Manual(_) | Self::Auto => &[],
        }
    }

    /// 是否需要保持 ACS 开启（`enableAcs = true`）。
    ///
    /// 编排层据此决定调用 `setBand` 还是 `setChannel`。
    #[must_use]
    pub const fn uses_acs(self) -> bool {
        !matches!(self, Self::Manual(_) | Self::Auto)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// 真值表：逐行覆盖旧 Java 策略链的全部可达路径。
    #[test]
    fn truth_table_covers_every_legacy_branch() {
        // 分支 1: 5G && bw >= 160 → ACS 160M（无论是否给偏好信道）
        assert_eq!(
            ChannelStrategy::resolve(Band::B5G, Bandwidth::W160, Some(36)),
            ChannelStrategy::Acs160M
        );
        assert_eq!(
            ChannelStrategy::resolve(Band::B5G, Bandwidth::W160, None),
            ChannelStrategy::Acs160M
        );
        assert_eq!(
            ChannelStrategy::resolve(Band::B5G, Bandwidth::W320, Some(36)),
            ChannelStrategy::Acs160M
        );

        // 分支 2: 5G && bw == 80 → 按偏好信道分选 UNII-1 / UNII-3
        assert_eq!(
            ChannelStrategy::resolve(Band::B5G, Bandwidth::W80, Some(36)),
            ChannelStrategy::Acs80MLow
        );
        assert_eq!(
            ChannelStrategy::resolve(Band::B5G, Bandwidth::W80, Some(149)),
            ChannelStrategy::Acs80MHigh
        );
        // 旧代码 channel==0（未指定）落入 UNII_3 分支
        assert_eq!(
            ChannelStrategy::resolve(Band::B5G, Bandwidth::W80, None),
            ChannelStrategy::Acs80MHigh
        );

        // 分支 3: 其余情况给了信道 → Manual
        assert_eq!(
            ChannelStrategy::resolve(Band::B5G, Bandwidth::W40, Some(36)),
            ChannelStrategy::Manual(36)
        );
        assert_eq!(
            ChannelStrategy::resolve(Band::B2G4, Bandwidth::W40, Some(6)),
            ChannelStrategy::Manual(6)
        );

        // 分支 4: 其余情况未给信道 → Auto（含旧 wifi7.sh 的 6G 路径）
        assert_eq!(
            ChannelStrategy::resolve(Band::B5G, Bandwidth::W40, None),
            ChannelStrategy::Auto
        );
        assert_eq!(
            ChannelStrategy::resolve(Band::B6G, Bandwidth::W320, None),
            ChannelStrategy::Auto
        );
    }

    #[test]
    fn acs_channels_reference_static_tables() {
        assert_eq!(ChannelStrategy::Acs160M.acs_channels(), channel::UNII_1_2A_160M);
        assert_eq!(ChannelStrategy::Acs80MLow.acs_channels(), channel::UNII_1_80M);
        assert_eq!(ChannelStrategy::Acs80MHigh.acs_channels(), channel::UNII_3_80M);
        assert_eq!(ChannelStrategy::Manual(36).acs_channels(), &[] as &[u8]);
        assert_eq!(ChannelStrategy::Auto.acs_channels(), &[] as &[u8]);
    }

    #[test]
    fn acs_flag_matches_strategy_semantics() {
        assert!(ChannelStrategy::Acs160M.uses_acs());
        assert!(!ChannelStrategy::Manual(36).uses_acs());
        assert!(!ChannelStrategy::Auto.uses_acs());
    }
}
