//! Pure ACS channel strategy derivation for the domain layer.
//!
//! Replaces the legacy 40-line branching chain in `HotspotEngine.applyAndStartHotspot` with
//! an exhaustive, deterministic truth table.
//!
//! 中文：【第 2 层 · 领域模型】ACS 信道策略纯函数推导（规划器模式），取代旧
//! `HotspotEngine.applyAndStartHotspot` 中约 40 行策略分支链，使真值表可完整单测穷举。
//!
//! ```java
//! // 旧代码（已消灭）:
//! if (bandConst == BAND_5GHZ && bandwidth >= 160) { ... }
//! else if (bandConst == BAND_5GHZ && bandwidth >= 80) { ... }
//! else if (channel > 0) { ... }
//! else { ... }
//! ```

use crate::domain::{Band, Bandwidth, channel};

/// ACS channel-constraint strategy dispatched by the orchestration layer.
/// 中文：ACS 信道约束策略；每个变体显式命名射频行为语义，供编排层按变体分发执行。
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ChannelStrategy {
    /// ACS across complete standard 160 MHz blocks.
    /// 中文：在完整标准 160 MHz 信道块内执行自动选频 (ACS)。
    Acs160M,
    /// Keep ACS and 160 MHz with an explicit primary validated against candidates before apply.
    /// 中文：保持 ACS 与 160 MHz，要求一个明确主信道；下发前需经过候选集校验。
    Acs160MPrimary(u8),
    /// An explicit primary in an 80 MHz block.
    /// 中文：在 80 MHz 信道块内指定明确主信道。
    Acs80MPrimary(u8),
    /// Automatic selection across all supported 80 MHz blocks.
    /// 中文：在所有受支持的 80 MHz 信道块内自动选频。
    Acs80M,
    /// Manual channel lock; verify actual bandwidth after startup as some firmware narrows it.
    /// 中文：手动锁定信道（部分固件在手动路径可能降低频宽，启动后须核对实际结果）。
    Manual(u8),
    /// Unconstrained automatic channel selection by hostapd.
    /// 中文：不施加任何约束，由 hostapd 全自适应选频。
    Auto,
}

impl ChannelStrategy {
    /// Deterministically derives a strategy from `(band, bw, preferred)`.
    ///
    /// Invalid combinations (such as 2.4 GHz + 160 MHz) are rejected upstream by
    /// [`RadioProfile::validate`](crate::domain::RadioProfile::validate).
    ///
    /// 中文：由 `(频段, 频宽, 偏好信道)` 唯一推导策略，显式区分指定主信道与自动选择；
    /// 非法组合由 [`RadioProfile::validate`](crate::domain::RadioProfile::validate) 拦截。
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

    /// Returns the static base ACS candidate list from [`channel`] (empty for `Manual` / `Auto`).
    ///
    /// Explicit primary strategies narrow to a single channel after vendor filtering; `Manual`
    /// and `Auto` return `&[]` so the bridge clears prior constraints.
    ///
    /// 中文：返回该策略的基础 ACS 候选集（零堆分配，引用 [`channel`] 静态表）；
    /// 明确主信道在厂商过滤后收窄为单元素，`Manual` / `Auto` 返回空切片。
    #[must_use]
    pub const fn acs_channels(self) -> &'static [u8] {
        match self {
            Self::Acs160M | Self::Acs160MPrimary(_) => channel::BAND5_160M,
            Self::Acs80M | Self::Acs80MPrimary(_) => channel::BAND5_WIDE,
            Self::Manual(_) | Self::Auto => &[],
        }
    }

    /// Reports whether ACS must remain enabled (`enableAcs = true`), guiding `setBand` vs `setChannel`.
    /// 中文：是否需要保持 ACS 开启（`enableAcs = true`），编排层据此决定 `setBand` 或 `setChannel`。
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
