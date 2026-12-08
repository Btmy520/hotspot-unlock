//! Static channel constant tables backing [`ChannelPlanner`](super::ChannelPlanner).
//!
//! Zero-allocation `&'static [u8]` slices replacing hardcoded arrays in legacy `RadioConfig`.
//!
//! 中文：【第 2 层 · 领域模型】信道常量数据表（`ChannelPlanner` 的数据源），全部为零堆分配的
//! `&'static [u8]` 静态切片，取代旧 `RadioConfig` 中反复分配的硬编码数组。
//!
//! # Terminology / 术语速查
//!
//! - **UNII-1**: 5150–5250 MHz, channels 36–48 (indoor low power, non-DFS) / 室内低功率，无需 DFS
//! - **UNII-2A**: 5250–5350 MHz, channels 52–64 (DFS radar detection) / DFS 雷达检测频段
//! - **UNII-3**: 5725–5850 MHz, channels 149–165 (outdoor high power) / 室外高功率频段
//! - **PSC**: 6 GHz Preferred Scanning Channel / 6 GHz 首选扫描信道

/// Contiguous UNII-1 + UNII-2A 160 MHz candidate primaries (channels 36–64, center 5250 MHz).
///
/// An ACS candidate list does not guarantee runtime adoption; verify actual channel and width
/// after startup.
///
/// 中文：UNII-1 + UNII-2A 连续 160 MHz 候选主信道集（36~64，中心 5250 MHz / 信道 50）；
/// ACS 候选集不代表已经实际生效，启动后须核对系统报告的主信道与频宽。
pub const UNII_1_2A_160M: &[u8] = &[36, 40, 44, 48, 52, 56, 60, 64];

/// UNII-1 80 MHz channel block (used when the preferred channel is below 149).
/// 中文：UNII-1 80 MHz 信道集（偏好信道 < 149 时使用）。
pub const UNII_1_80M: &[u8] = &[36, 40, 44, 48];

/// UNII-3 complete 80 MHz block; channel 165 is excluded.
/// 中文：UNII-3 完整 80 MHz 信道块（不含独立 20 MHz 信道 165）。
pub const UNII_3_80M: &[u8] = &[149, 153, 157, 161];

/// Standard 5 GHz primaries in UNII-1/2A/2C/3; device SAP availability is queried separately.
/// 中文：UNII-1/2A/2C/3 标准 5 GHz 主信道全集；设备实际 SAP 可用性需另行查询。
pub const BAND5_ALL: &[u8] = &[
    36, 40, 44, 48, 52, 56, 60, 64, 100, 104, 108, 112, 116, 120, 124, 128, 132, 136, 140, 144, 149, 153,
    157, 161, 165,
];

/// Standard 5 GHz primaries that belong to complete 40/80 MHz blocks.
///
/// Channel 165 is a standalone 20 MHz channel in this channel plan.
/// 中文：属于完整 40/80 MHz 信道块的 5 GHz 标准主信道（不含独立 20 MHz 信道 165）。
pub const BAND5_WIDE: &[u8] = &[
    36, 40, 44, 48, 52, 56, 60, 64, 100, 104, 108, 112, 116, 120, 124, 128, 132, 136, 140, 144, 149, 153,
    157, 161,
];

/// Primaries in the two complete 160 MHz blocks supported by this plan.
///
/// Availability still depends on the country's current SAP channel list.
/// 中文：本规划支持的两组完整 160 MHz 信道块主信道；实际可用性取决于地区当前 SAP 列表。
pub const BAND5_160M: &[u8] = &[
    36, 40, 44, 48, 52, 56, 60, 64, 100, 104, 108, 112, 116, 120, 124, 128,
];

/// Supported 2.4 GHz channels (1–13; Japan-only channel 14 is unsupported).
/// 中文：2.4 GHz 合法信道（1~13；信道 14 为日本专有，本工具不支持）。
pub const BAND2G4_ALL: &[u8] = &[1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13];

/// 6 GHz 20 MHz primaries: 59 regular channels plus the special 5935 MHz channel 2.
///
/// This is a standard plan, not permission to transmit on every channel.
/// 中文：6 GHz 20 MHz 主信道全集（59 个常规信道及特殊 5935 MHz 信道 2；非发射许可）。
pub const BAND6G_ALL: &[u8] = &[
    1, 2, 5, 9, 13, 17, 21, 25, 29, 33, 37, 41, 45, 49, 53, 57, 61, 65, 69, 73, 77, 81, 85, 89, 93, 97, 101,
    105, 109, 113, 117, 121, 125, 129, 133, 137, 141, 145, 149, 153, 157, 161, 165, 169, 173, 177, 181, 185,
    189, 193, 197, 201, 205, 209, 213, 217, 221, 225, 229, 233,
];

/// 6 GHz primaries in complete 40 MHz blocks; channel 233 has no partner.
/// 中文：属于完整 40 MHz 信道块的 6 GHz 主信道（信道 233 无配对信道）。
pub const BAND6G_40M: &[u8] = &[
    1, 5, 9, 13, 17, 21, 25, 29, 33, 37, 41, 45, 49, 53, 57, 61, 65, 69, 73, 77, 81, 85, 89, 93, 97, 101,
    105, 109, 113, 117, 121, 125, 129, 133, 137, 141, 145, 149, 153, 157, 161, 165, 169, 173, 177, 181, 185,
    189, 193, 197, 201, 205, 209, 213, 217, 221, 225, 229,
];

/// 6 GHz primaries in complete 80/160/320 MHz blocks.
///
/// 320 MHz supports both overlapping channelizations, offset by 160 MHz.
/// 中文：属于完整 80/160/320 MHz 信道块的 6 GHz 主信道（320 MHz 支持两套交错偏移划分）。
pub const BAND6G_WIDE: &[u8] = &[
    1, 5, 9, 13, 17, 21, 25, 29, 33, 37, 41, 45, 49, 53, 57, 61, 65, 69, 73, 77, 81, 85, 89, 93, 97, 101,
    105, 109, 113, 117, 121, 125, 129, 133, 137, 141, 145, 149, 153, 157, 161, 165, 169, 173, 177, 181, 185,
    189, 193, 197, 201, 205, 209, 213, 217, 221,
];

/// 6 GHz Preferred Scanning Channels (PSC) prioritized by scanning clients.
/// 中文：6 GHz PSC 首选扫描信道（客户端扫描 6 GHz AP 时优先探测的信道）。
pub const BAND6G_PSC: &[u8] = &[5, 21, 37, 53, 69, 85, 101, 117, 133, 149, 165, 181, 197, 213, 229];

/// Checks whether current device primaries contain a complete 6 GHz block for `primary`.
///
/// The special 5935 MHz channel is standalone at 20 MHz; 320 MHz blocks overlap.
/// 中文：判断设备当前可用主信道集合是否包含 `primary` 在指定频宽下的完整 6 GHz 信道块。
#[must_use]
pub fn has_complete_6g_block(primary: u8, width: crate::domain::Bandwidth, available: &[u8]) -> bool {
    use crate::domain::Bandwidth;
    if !available.contains(&primary) {
        return false;
    }
    let block_size = match width {
        Bandwidth::W20 => return BAND6G_ALL.contains(&primary),
        Bandwidth::W40 => 2,
        Bandwidth::W80 => 4,
        Bandwidth::W160 => 8,
        Bandwidth::W320 => 16,
    };
    let step = if width == Bandwidth::W320 { 8 } else { block_size };
    BAND6G_40M
        .windows(block_size)
        .step_by(step)
        .any(|block| block.contains(&primary) && block.iter().all(|channel| available.contains(channel)))
}

/// Computes the center frequency and HT secondary offset for a supported 5 GHz layout.
///
/// Values are suitable for hostapd CSA; no driver or country policy is changed.
/// 中文：计算受支持的 5 GHz 捆绑布局中心频率与 HT 辅信道偏移（供 hostapd CSA 使用，不改驱动策略）。
#[must_use]
pub fn bonded_layout_5g(primary: u8, width: crate::domain::Bandwidth) -> Option<(u32, i8)> {
    use crate::domain::{Band, Bandwidth};
    let block_size = match width {
        Bandwidth::W20 => {
            return BAND5_ALL
                .contains(&primary)
                .then_some((Band::B5G.frequency_of(primary), 0));
        }
        Bandwidth::W40 => 2,
        Bandwidth::W80 => 4,
        Bandwidth::W160 => 8,
        Bandwidth::W320 => return None,
    };
    let table = if width == Bandwidth::W160 {
        BAND5_160M
    } else {
        BAND5_WIDE
    };
    let block = table
        .chunks_exact(block_size)
        .find(|block| block.contains(&primary))?;
    let position = block.iter().position(|channel| *channel == primary)?;
    let offset = if position % 2 == 0 { 1 } else { -1 };
    let center = u32::midpoint(
        Band::B5G.frequency_of(block[0]),
        Band::B5G.frequency_of(*block.last()?),
    );
    Some((center, offset))
}

/// Computes the center frequency and HT secondary offset for a 2.4 GHz 40 MHz bonded pair.
///
/// Channels 1–7 bond upward (`HT40+`, secondary `ch + 4`, center `freq + 10 MHz`);
/// channels 8–13 bond downward (`HT40-`, secondary `ch - 4`, center `freq - 10 MHz`).
/// Returns `None` outside channels 1–13.
///
/// 中文：计算 2.4 GHz 40 MHz 捆绑布局的中心频率与 HT 辅信道偏移：
/// 信道 1–7 向上捆绑（`HT40+`，`freq + 10 MHz`），信道 8–13 向下捆绑（`HT40-`，`freq - 10 MHz`），
/// 越界信道返回 `None`。
#[must_use]
pub fn bonded_layout_2g4(primary: u8) -> Option<(u32, i8)> {
    use crate::domain::Band;
    match primary {
        1..=7 => Some((Band::B2G4.frequency_of(primary) + 10, 1)),
        8..=13 => Some((Band::B2G4.frequency_of(primary) - 10, -1)),
        _ => None,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn unii_160m_set_is_contiguous() {
        // 160MHz 捆绑的物理前提：8 个 20MHz 信道严格连续。
        for pair in UNII_1_2A_160M.windows(2) {
            assert_eq!(pair[1] - pair[0], 4);
        }
        assert_eq!(UNII_1_2A_160M.len(), 8);
    }

    #[test]
    fn band5_all_covers_unii_1_2a_3() {
        assert!(UNII_1_2A_160M.iter().all(|c| BAND5_ALL.contains(c)));
        assert!(UNII_3_80M.iter().all(|c| BAND5_ALL.contains(c)));
        assert_eq!(BAND5_ALL.len(), 25);
    }

    #[test]
    fn bonded_layout_includes_both_secondary_offsets() {
        use crate::domain::Bandwidth;
        assert_eq!(bonded_layout_5g(36, Bandwidth::W160), Some((5250, 1)));
        assert_eq!(bonded_layout_5g(40, Bandwidth::W160), Some((5250, -1)));
        assert_eq!(bonded_layout_5g(48, Bandwidth::W160), Some((5250, -1)));
        assert_eq!(bonded_layout_5g(161, Bandwidth::W80), Some((5775, -1)));
        assert_eq!(bonded_layout_5g(165, Bandwidth::W80), None);
    }

    #[test]
    fn bonded_layout_2g4_maps_ht40_plus_and_minus_without_out_of_range_channels() {
        assert_eq!(bonded_layout_2g4(0), None);
        assert_eq!(bonded_layout_2g4(1), Some((2422, 1)));
        assert_eq!(bonded_layout_2g4(6), Some((2447, 1)));
        assert_eq!(bonded_layout_2g4(7), Some((2452, 1)));
        assert_eq!(bonded_layout_2g4(8), Some((2437, -1)));
        assert_eq!(bonded_layout_2g4(11), Some((2452, -1)));
        assert_eq!(bonded_layout_2g4(13), Some((2462, -1)));
        assert_eq!(bonded_layout_2g4(14), None);
    }

    #[test]
    fn psc_channels_follow_6g_grid() {
        // PSC 信道号满足 ch ≡ 5 (mod 16)。
        for &ch in BAND6G_PSC {
            assert_eq!(ch % 16, 5);
        }
    }

    #[test]
    fn six_ghz_tables_include_every_regular_primary_and_special_channel() {
        assert_eq!(BAND6G_ALL.len(), 60);
        for primary in (1..=233).step_by(4) {
            assert!(BAND6G_ALL.contains(&primary));
        }
        assert!(BAND6G_ALL.contains(&2));
        assert_eq!(BAND6G_40M.len(), 58);
        assert_eq!(BAND6G_WIDE.len(), 56);
        assert!(!BAND6G_40M.contains(&233));
        assert!(!BAND6G_WIDE.contains(&225));
        assert!(BAND6G_PSC.iter().all(|primary| BAND6G_ALL.contains(primary)));
    }

    #[test]
    fn six_ghz_blocks_respect_device_gaps_and_both_320_channelizations() {
        use crate::domain::Bandwidth;
        assert!(has_complete_6g_block(2, Bandwidth::W20, &[2]));
        assert!(!has_complete_6g_block(2, Bandwidth::W40, BAND6G_ALL));
        assert!(has_complete_6g_block(229, Bandwidth::W40, &[225, 229]));
        assert!(!has_complete_6g_block(233, Bandwidth::W40, BAND6G_ALL));
        assert!(!has_complete_6g_block(5, Bandwidth::W80, &[1, 5, 13]));
        assert!(!has_complete_6g_block(221, Bandwidth::W160, &[221]));
        let offset_320: Vec<u8> = (33..=93).step_by(4).collect();
        assert!(has_complete_6g_block(33, Bandwidth::W320, &offset_320));
        assert!(has_complete_6g_block(93, Bandwidth::W320, &offset_320));
        assert!(!has_complete_6g_block(1, Bandwidth::W320, &offset_320));
        for width in [Bandwidth::W40, Bandwidth::W80, Bandwidth::W160, Bandwidth::W320] {
            for primary in BAND6G_WIDE {
                assert!(has_complete_6g_block(*primary, width, BAND6G_ALL));
            }
        }
    }
}
