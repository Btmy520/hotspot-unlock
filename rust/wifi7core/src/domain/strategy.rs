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
    /// ACS across complete standard 160 MHz blocks.
    Acs160M,
    /// 保持 ACS 与 160 MHz，要求一个明确主信道；下发前需经过候选集校验。
    Acs160MPrimary(u8),
    /// An explicit primary in an 80 MHz block.
    Acs80MPrimary(u8),
    /// Automatic selection across all supported 80 MHz blocks.
    Acs80M,
    /// 手动锁定信道。
    ///
    /// 某些固件会在手动路径降低频宽，因此启动后必须核对实际结果。
    Manual(u8),
    /// 不施加任何约束，hostapd 全自适应选频。
    Auto,
}

impl ChannelStrategy {
    /// 由 `(频段, 频宽, 偏好信道)` 唯一推导策略。
    ///
    /// 明确主信道与自动选择分开表示，防止后续组装时丢弃用户选择；
    /// 非法组合（如 2.4G + 160M）由
    /// [`RadioProfile::validate`](crate::domain::RadioProfile::validate)
    /// 在上游拦截，不会到达本函数。
    #[must_use]
    pub const fn resolve(band: Band, bw: Bandwidth, preferred: Option<u8>) -> Self {
        match (band, bw) {
            // Explicit primary selection must survive planning; auto keeps the full block.
            (Band::B5G, Bandwidth::W160 | Bandwidth::W320) => match preferred {
                Some(channel) => Self::Acs160MPrimary(channel),
                None => Self::Acs160M,
            },
            // An explicit primary stays explicit; auto may use either low or high blocks.
            (Band::B5G, Bandwidth::W80) => match preferred {
                Some(ch) => Self::Acs80MPrimary(ch),
                None => Self::Acs80M,
            },
            // 旧代码: else if (channel > 0)
            _ => match preferred {
                Some(ch) => Self::Manual(ch),
                None => Self::Auto,
            },
        }
    }

    /// 该策略的基础 ACS 候选集；明确主信道在厂商过滤后收窄为单元素。
    ///
    /// `Manual` / `Auto` 返回空切片（不添加候选限制；桥接层会清除旧限制）。
    /// 返回值零堆分配，直接引用 [`channel`] 模块的静态表。
    #[must_use]
    pub const fn acs_channels(self) -> &'static [u8] {
        match self {
            Self::Acs160M | Self::Acs160MPrimary(_) => channel::BAND5_160M,
            Self::Acs80M | Self::Acs80MPrimary(_) => channel::BAND5_WIDE,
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

    /// Explicit wide primaries are never converted into low/high group preferences.
    #[test]
    fn truth_table_preserves_explicit_wide_primaries() {
        // 5G 160 MHz: keep explicit primary separate from automatic ACS.
        assert_eq!(
            ChannelStrategy::resolve(Band::B5G, Bandwidth::W160, Some(36)),
            ChannelStrategy::Acs160MPrimary(36)
        );
        assert_eq!(
            ChannelStrategy::resolve(Band::B5G, Bandwidth::W160, None),
            ChannelStrategy::Acs160M
        );
        assert_eq!(
            ChannelStrategy::resolve(Band::B5G, Bandwidth::W320, Some(36)),
            ChannelStrategy::Acs160MPrimary(36)
        );

        // 分支 2: 5G && bw == 80 → 按偏好信道分选 UNII-1 / UNII-3
        assert_eq!(
            ChannelStrategy::resolve(Band::B5G, Bandwidth::W80, Some(36)),
            ChannelStrategy::Acs80MPrimary(36)
        );
        assert_eq!(
            ChannelStrategy::resolve(Band::B5G, Bandwidth::W80, Some(149)),
            ChannelStrategy::Acs80MPrimary(149)
        );
        // Automatic selection includes both low and high blocks.
        assert_eq!(
            ChannelStrategy::resolve(Band::B5G, Bandwidth::W80, None),
            ChannelStrategy::Acs80M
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
        assert_eq!(ChannelStrategy::Acs160M.acs_channels(), channel::BAND5_160M);
        assert_eq!(ChannelStrategy::Acs80M.acs_channels(), channel::BAND5_WIDE);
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
