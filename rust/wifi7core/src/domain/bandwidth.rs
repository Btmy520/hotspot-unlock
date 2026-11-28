//! Channel bandwidth tiers and lookup tables for the domain layer.
//!
//! Centralizes AOSP `SoftApInfo.CHANNEL_BANDWIDTH_*` IDs and theoretical 2x2 MIMO PHY
//! rates into a single enum lookup table, eliminating parallel `if-else` rate chains.
//!
//! 中文：【第 2 层 · 领域模型】信道频宽档位（枚举查表法核心）。内联 AOSP
//! `SoftApInfo.CHANNEL_BANDWIDTH_*` ID 与 2x2 MIMO 理论 PHY 速率，消灭旧代码中
//! Engine 与 UI 两处平行维护的速率推导链。

/// IEEE 802.11 channel bandwidth tiers.
/// 中文：IEEE 802.11 信道频宽档位。
///
/// # Reference Table / 对照表 (Single Source of Truth)
///
/// | Variant / 变体 | MHz | AOSP ID | Wi-Fi 6 Mbps | Wi-Fi 7 Mbps |
/// |---|---|---|---|---|
/// | [`W20`](Self::W20) | 20 | 2 | 287 | 344 |
/// | [`W40`](Self::W40) | 40 | 3 | 574 | 688 |
/// | [`W80`](Self::W80) | 80 | 4 | 1201 | 1441 |
/// | [`W160`](Self::W160) | 160 | 6 | 2402 | 2882 |
/// | [`W320`](Self::W320) | 320 | 11 | —(2402) | 5764 |
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Hash)]
pub enum Bandwidth {
    /// 20 MHz single channel.
    /// 中文：20 MHz 单信道。
    W20,
    /// 40 MHz two-channel bonded width.
    /// 中文：40 MHz 双信道捆绑。
    W40,
    /// 80 MHz four-channel bonded width.
    /// 中文：80 MHz 四信道捆绑。
    W80,
    /// 160 MHz eight-channel bonded width (DFS, primary target tier).
    /// 中文：160 MHz 八信道捆绑（DFS，本项目主力档位）。
    W160,
    /// 320 MHz bonded width (6 GHz / 802.11be only).
    /// 中文：320 MHz（仅 6 GHz / 802.11be）。
    W320,
}

impl Bandwidth {
    /// All bandwidth tiers in ascending order (matching UI display order).
    /// 中文：全部档位（升序，即 UI 展示顺序）。
    pub const ALL: [Self; 5] = [Self::W20, Self::W40, Self::W80, Self::W160, Self::W320];

    /// Bandwidth width in MHz.
    /// 中文：频宽数值 (MHz)。
    #[must_use]
    pub const fn mhz(self) -> u16 {
        match self {
            Self::W20 => 20,
            Self::W40 => 40,
            Self::W80 => 80,
            Self::W160 => 160,
            Self::W320 => 320,
        }
    }

    /// Maps this tier to its AOSP `SoftApInfo.CHANNEL_BANDWIDTH_*` constant.
    /// 中文：映射 AOSP `SoftApInfo.CHANNEL_BANDWIDTH_*` 常量（`20M=2, 40M=3, 80M=4, 160M=6, 320M=11`）。
    #[must_use]
    pub const fn aosp_id(self) -> u8 {
        match self {
            Self::W20 => 2,
            Self::W40 => 3,
            Self::W80 => 4,
            Self::W160 => 6,
            Self::W320 => 11,
        }
    }

    /// Decodes a bandwidth tier from an AOSP ID, returning `None` for unknown IDs.
    /// 中文：从 AOSP ID 反解频宽，未知 ID 返回 `None`（修正旧代码静默回退到 80M 的缺陷）。
    #[must_use]
    pub const fn from_aosp_id(id: u8) -> Option<Self> {
        match id {
            2 => Some(Self::W20),
            3 => Some(Self::W40),
            4 => Some(Self::W80),
            6 => Some(Self::W160),
            11 => Some(Self::W320),
            _ => None,
        }
    }

    /// Parses a MHz value by rounding up to the nearest supported tier (e.g. `100` -> `W160`).
    /// 中文：从 MHz 数值解析并向上取档（对齐旧 CLI `--width` 语义，如 `--width 100` -> 160M）。
    #[must_use]
    pub const fn from_mhz_ceiling(mhz: u16) -> Self {
        match mhz {
            0..=20 => Self::W20,
            21..=40 => Self::W40,
            41..=80 => Self::W80,
            81..=160 => Self::W160,
            _ => Self::W320,
        }
    }

    /// Theoretical 2x2 MIMO PHY link rate in Mbps.
    ///
    /// Wi-Fi 7 (4096-QAM, 12 bits/symbol) gains +20% over Wi-Fi 6 (1024-QAM, 10 bits/symbol).
    /// Because Wi-Fi 6 caps at 160 MHz, `(W320, false)` returns the 160 MHz rate (2402 Mbps).
    ///
    /// 中文：2x2 MIMO 理论 PHY 协商速率 (Mbps)。Wi-Fi 7 (4096-QAM) 较 Wi-Fi 6 (1024-QAM)
    /// 提升 20%；Wi-Fi 6 上限 160 MHz，故 `(W320, false)` 按 160M 速率 2402 返回。
    ///
    /// ```
    /// use wifi7core::domain::Bandwidth;
    /// // README 宣称的 2882 Mbps 满血握手速率即出自此表：
    /// assert_eq!(Bandwidth::W160.phy_rate_mbps(true), 2882);
    /// assert_eq!(Bandwidth::W160.phy_rate_mbps(false), 2402);
    /// assert_eq!(Bandwidth::W80.phy_rate_mbps(true), 1441);
    /// ```
    #[must_use]
    pub const fn phy_rate_mbps(self, wifi7: bool) -> u16 {
        match (self, wifi7) {
            (Self::W20, false) => 287,
            (Self::W20, true) => 344,
            (Self::W40, false) => 574,
            (Self::W40, true) => 688,
            (Self::W80, false) => 1201,
            (Self::W80, true) => 1441,
            (Self::W160 | Self::W320, false) => 2402, // Wi-Fi 6 上限 160M，320M 回落
            (Self::W160, true) => 2882,
            (Self::W320, true) => 5764,
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn aosp_id_roundtrip_for_all_variants() {
        for bw in Bandwidth::ALL {
            assert_eq!(Bandwidth::from_aosp_id(bw.aosp_id()), Some(bw));
        }
    }

    #[test]
    fn from_aosp_id_rejects_unknown() {
        // 修正其他 agent Java 方案"静默回退 BW_80"的缺陷。
        assert_eq!(Bandwidth::from_aosp_id(0), None);
        assert_eq!(Bandwidth::from_aosp_id(5), None);
        assert_eq!(Bandwidth::from_aosp_id(255), None);
    }

    #[test]
    fn ceiling_parsing_matches_legacy_cli() {
        assert_eq!(Bandwidth::from_mhz_ceiling(20), Bandwidth::W20);
        assert_eq!(Bandwidth::from_mhz_ceiling(21), Bandwidth::W40);
        assert_eq!(Bandwidth::from_mhz_ceiling(100), Bandwidth::W160);
        assert_eq!(Bandwidth::from_mhz_ceiling(320), Bandwidth::W320);
        assert_eq!(Bandwidth::from_mhz_ceiling(u16::MAX), Bandwidth::W320);
    }

    #[test]
    fn phy_rate_table_is_single_source_of_truth() {
        // 与旧 MainActivity.parseAndUpdateStatus 的 if-else 速率链逐行对齐。
        assert_eq!(Bandwidth::W320.phy_rate_mbps(true), 5764);
        assert_eq!(Bandwidth::W160.phy_rate_mbps(true), 2882);
        assert_eq!(Bandwidth::W80.phy_rate_mbps(false), 1201);
        assert_eq!(Bandwidth::W40.phy_rate_mbps(true), 688);
        assert_eq!(Bandwidth::W20.phy_rate_mbps(false), 287);
    }

    #[test]
    fn ordering_is_by_mhz() {
        assert!(Bandwidth::W20 < Bandwidth::W160);
        assert!(Bandwidth::W320 > Bandwidth::W80);
    }
}
