//! RF band abstraction for the domain layer.
//!
//! Replaces scattered `BAND_2GHZ` / `BAND_5GHZ` / `BAND_6GHZ` constants and legacy
//! string-matching chains in `HotspotEngine`.
//!
//! 中文：【第 2 层 · 领域模型】射频频段抽象。取代旧 Java 实现中散落的
//! `BAND_2GHZ / BAND_5GHZ / BAND_6GHZ` 裸常量及 `HotspotEngine` 中的字符串匹配链。

use crate::domain::channel;

/// Wi-Fi RF operating band.
///
/// Each variant maps uniquely to an AOSP `WifiAnnotations.BAND_*` constant. CLI parsing
/// goes exclusively through [`Band::from_key`], returning `None` on invalid input instead
/// of silently falling back to 5 GHz.
///
/// 中文：Wi-Fi 射频频段，每个变体唯一对应 AOSP `WifiAnnotations.BAND_*` 常量；
/// CLI 解析集中于 [`Band::from_key`]，非法输入返回 `None`，拒绝静默回退到 5 GHz。
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, serde::Serialize, serde::Deserialize)]
pub enum Band {
    /// 2.4 GHz ISM band (wall penetration priority, up to 40 MHz).
    /// 中文：2.4 GHz ISM 频段（穿墙优先，最高 40MHz）。
    #[serde(rename = "2.4g")]
    B2G4,
    /// 5 GHz primary band (supports 160 MHz DFS bandwidth, core target scenario).
    /// 中文：5 GHz 主力频段（支持 160MHz DFS 满血频宽，本项目核心场景）。
    #[serde(rename = "5g")]
    B5G,
    /// 6 GHz band (Wi-Fi 6E/7, up to 320 MHz; tested via Root on device-allowed channels).
    /// 中文：6 GHz 频段（Wi-Fi 6E/7，最高 320MHz；仅在设备允许的信道上通过 Root 测试）。
    #[serde(rename = "6g")]
    B6G,
}

impl Band {
    /// All supported bands in UI display order.
    /// 中文：全部频段（顺序即 UI 展示顺序）。
    pub const ALL: [Self; 3] = [Self::B2G4, Self::B5G, Self::B6G];

    /// Maps this band to its AOSP `WifiAnnotations.BAND_*` constant (`1`, `2`, or `4`).
    /// 中文：映射 AOSP `WifiAnnotations.BAND_*` 常量（`1 / 2 / 4`），以查表替代旧赋值链。
    #[must_use]
    pub const fn aosp_id(self) -> u8 {
        match self {
            Self::B2G4 => 1,
            Self::B5G => 2,
            Self::B6G => 4,
        }
    }

    /// Canonical key used in the CLI and JSON wire protocols.
    /// 中文：CLI / JSON 协议中的规范键名。
    #[must_use]
    pub const fn key(self) -> &'static str {
        match self {
            Self::B2G4 => "2.4g",
            Self::B5G => "5g",
            Self::B6G => "6g",
        }
    }

    /// Human-readable band label for user-facing logs.
    /// 中文：面向用户日志的人类可读频段名。
    #[must_use]
    pub const fn display_name(self) -> &'static str {
        match self {
            Self::B2G4 => "2.4 GHz",
            Self::B5G => "5 GHz",
            Self::B6G => "6 GHz",
        }
    }

    /// Parses a band from a CLI key (case-insensitive, supporting legacy script aliases).
    ///
    /// Accepted aliases: `2.4g` / `2g` / `2.4ghz`, `5g` / `5ghz`, `6g` / `6ghz`.
    ///
    /// 中文：从 CLI 键名解析频段（大小写不敏感，兼容 `2.4g / 2g / 2.4ghz`、
    /// `5g / 5ghz`、`6g / 6ghz` 全部旧别名），未知输入返回 `None`。
    ///
    /// ```
    /// use wifi7core::domain::Band;
    /// assert_eq!(Band::from_key("5G"), Some(Band::B5G));
    /// assert_eq!(Band::from_key("2.4GHz"), Some(Band::B2G4));
    /// assert_eq!(Band::from_key("wifi"), None); // 未知输入显式拒绝
    /// ```
    #[must_use]
    pub fn from_key(key: &str) -> Option<Self> {
        match key.to_ascii_lowercase().as_str() {
            "2.4g" | "2g" | "2.4ghz" => Some(Self::B2G4),
            "5g" | "5ghz" => Some(Self::B5G),
            "6g" | "6ghz" => Some(Self::B6G),
            _ => None,
        }
    }

    /// 频段基准频率（信道号换算零点，MHz）。
    const fn base_freq(self) -> u32 {
        match self {
            Self::B2G4 => 2407,
            Self::B5G => 5000,
            Self::B6G => 5950,
        }
    }

    /// Converts a channel number to its center frequency in MHz.
    ///
    /// Note: 2.4 GHz channel 14 (Japan 2484 MHz) is outside this formula and unsupported.
    ///
    /// 中文：信道号到中心频率 (MHz) 的换算（2.4 GHz 信道 14 不在本公式与工具支持范围内）。
    ///
    /// ```
    /// use wifi7core::domain::Band;
    /// assert_eq!(Band::B5G.frequency_of(36), 5180);
    /// assert_eq!(Band::B2G4.frequency_of(1), 2412);
    /// ```
    #[must_use]
    pub const fn frequency_of(self, channel_no: u8) -> u32 {
        if matches!(self, Self::B6G) && channel_no == 2 {
            5935
        } else {
            self.base_freq() + 5 * (channel_no as u32)
        }
    }

    /// Converts a center frequency in MHz back to its channel number (strict inverse of
    /// [`frequency_of`](Self::frequency_of)).
    ///
    /// Returns `None` if `freq` is below the band base, off the 5 MHz grid, or overflows `u8`.
    ///
    /// 中文：中心频率 (MHz) 到信道号的换算（[`frequency_of`](Self::frequency_of) 的严格互逆）；
    /// `freq` 低于本频段基准或超出 `u8` 范围时返回 `None`。
    ///
    /// ```
    /// use wifi7core::domain::Band;
    /// assert_eq!(Band::B5G.channel_of(5180), Some(36));
    /// assert_eq!(Band::B6G.channel_of(5975), Some(5));
    /// assert_eq!(Band::B5G.channel_of(2412), None);
    /// ```
    #[must_use]
    // SAFETY(类型): cast 前有 `ch > u8::MAX` 上界检查，不会截断
    #[allow(clippy::cast_possible_truncation)]
    pub const fn channel_of(self, freq: u32) -> Option<u8> {
        if matches!(self, Self::B6G) && freq == 5935 {
            return Some(2);
        }
        if freq < self.base_freq() || (freq - self.base_freq()) % 5 != 0 {
            return None;
        }
        let ch = (freq - self.base_freq()) / 5;
        if ch > u8::MAX as u32 { None } else { Some(ch as u8) }
    }

    /// Infers the band from an operating RF frequency in MHz.
    /// 中文：根据射频工作频率 (MHz) 判定所属频段。
    #[must_use]
    pub const fn from_frequency(freq: u32) -> Option<Self> {
        match freq {
            5935 | 5950.. => Some(Self::B6G),
            5000..=5949 => Some(Self::B5G),
            2400..=4999 => Some(Self::B2G4),
            _ => None,
        }
    }

    /// Coarsely infers the band from a channel number when frequency is unavailable.
    ///
    /// Because 6 GHz channels (`1..=233`) overlap with 5 GHz, channels `15..` map to 5 GHz;
    /// prefer [`from_frequency`](Self::from_frequency) whenever frequency is known.
    ///
    /// 中文：根据工作信道号粗略推导频段。6 GHz 信道号 (1~233) 与 5 GHz 重叠，无频率信息时
    /// 统一归入 5 GHz（频率可用时优先走 [`from_frequency`](Self::from_frequency)）。
    #[must_use]
    pub const fn from_channel(channel_no: u8) -> Option<Self> {
        match channel_no {
            15.. => Some(Self::B5G),
            1..=14 => Some(Self::B2G4),
            _ => None,
        }
    }

    /// Reports whether `channel_no` is within this tool's supported range for the band.
    ///
    /// Represents the tool's supported channel plan (see [`channel::BAND5_ALL`]), not a
    /// regulatory transmit authorization.
    ///
    /// 中文：判断信道号是否属于本频段的本工具支持范围（非法规授权全集；5 GHz 收录
    /// UNII-1/2A/2C/3 标准主信道，见 [`channel::BAND5_ALL`]）。
    #[must_use]
    pub fn is_valid_channel(self, channel_no: u8) -> bool {
        match self {
            Self::B2G4 => (1..=13).contains(&channel_no),
            Self::B5G => channel::BAND5_ALL.contains(&channel_no),
            Self::B6G => channel::BAND6G_ALL.contains(&channel_no),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn aosp_id_matches_legacy_java_constants() {
        // 对齐旧 HotspotEngine: BAND_2GHZ=1, BAND_5GHZ=2, BAND_6GHZ=4
        assert_eq!(Band::B2G4.aosp_id(), 1);
        assert_eq!(Band::B5G.aosp_id(), 2);
        assert_eq!(Band::B6G.aosp_id(), 4);
    }

    #[test]
    fn from_key_accepts_all_legacy_aliases() {
        assert_eq!(Band::from_key("2.4g"), Some(Band::B2G4));
        assert_eq!(Band::from_key("2g"), Some(Band::B2G4));
        assert_eq!(Band::from_key("2.4GHZ"), Some(Band::B2G4));
        assert_eq!(Band::from_key("5g"), Some(Band::B5G));
        assert_eq!(Band::from_key("5Ghz"), Some(Band::B5G));
        assert_eq!(Band::from_key("6g"), Some(Band::B6G));
        assert_eq!(Band::from_key("6GHZ"), Some(Band::B6G));
    }

    #[test]
    fn from_key_rejects_unknown_input() {
        // 旧 Java 代码对未知频段静默回退 5GHz；此处显式 None，由 CLI 层报错。
        assert_eq!(Band::from_key(""), None);
        assert_eq!(Band::from_key("7g"), None);
        assert_eq!(Band::from_key("5"), None);
    }

    #[test]
    fn frequency_conversion_matches_legacy_display() {
        // 样本逐条取自旧 RadioConfig.getChannelOptions 的展示频率。
        assert_eq!(Band::B2G4.frequency_of(6), 2437);
        assert_eq!(Band::B2G4.frequency_of(13), 2472);
        assert_eq!(Band::B5G.frequency_of(36), 5180);
        assert_eq!(Band::B5G.frequency_of(149), 5745);
        assert_eq!(Band::B6G.frequency_of(5), 5975);
    }

    #[test]
    fn channel_validity_per_band() {
        assert!(Band::B2G4.is_valid_channel(1));
        assert!(!Band::B2G4.is_valid_channel(14));
        assert!(Band::B5G.is_valid_channel(36));
        assert!(Band::B5G.is_valid_channel(100)); // 中段 DFS 未收录
        assert!(Band::B6G.is_valid_channel(233));
        assert!(!Band::B6G.is_valid_channel(234));
    }

    #[test]
    fn frequency_channel_conversion_is_strictly_inverse() {
        // frequency_of 与 channel_of 必须严格互逆（修复旧 UI 6GHz +1 偏移 quirk）。
        for band in Band::ALL {
            for ch in [1u8, 5, 36, 149, 229] {
                let freq = band.frequency_of(ch);
                assert_eq!(band.channel_of(freq), Some(ch), "band={band:?} ch={ch}");
            }
        }
        // 低于基准频率返回 None
        assert_eq!(Band::B5G.channel_of(2412), None);
    }

    #[test]
    fn key_roundtrip() {
        for band in Band::ALL {
            assert_eq!(Band::from_key(band.key()), Some(band));
        }
    }

    #[test]
    fn six_ghz_frequency_grid_and_special_channel_roundtrip() {
        assert_eq!(Band::B6G.frequency_of(2), 5935);
        assert_eq!(Band::B6G.channel_of(5935), Some(2));
        assert_eq!(Band::from_frequency(5935), Some(Band::B6G));
        assert_eq!(Band::B6G.channel_of(5976), None);
        for primary in channel::BAND6G_ALL {
            assert!(Band::B6G.is_valid_channel(*primary));
            assert_eq!(
                Band::B6G.channel_of(Band::B6G.frequency_of(*primary)),
                Some(*primary)
            );
        }
        for invalid in [0, 3, 4, 6, 232, 234, 255] {
            assert!(!Band::B6G.is_valid_channel(invalid));
        }
    }
}
