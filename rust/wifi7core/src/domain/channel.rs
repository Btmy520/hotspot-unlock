//! 【第 2 层 · 领域模型】信道常量数据表（ChannelPlanner 的数据源）。
//!
//! 全部为零堆分配的 `&'static [u8]` 静态切片，取代旧 `RadioConfig`
//! 中随调用反复 `new int[]{...}` 的硬编码数组。
//!
//! # 术语速查（PR 评审用）
//!
//! - **UNII-1**：5150-5250MHz，信道 36~48（室内低功率，无需 DFS）
//! - **UNII-2A**：5250-5350MHz，信道 52~64（DFS 雷达检测）
//! - **UNII-3**：5725-5850MHz，信道 149~165（室外高功率，穿透弱）
//! - **PSC**：6GHz 首选扫描信道（Preferred Scanning Channel）

/// UNII-1 + UNII-2A **连续 160MHz** 信道集（锚定 36~64）。
///
/// 突破 hostapd 手动锁信道回落 40/20MHz 的关键：Android AIDL 缺失
/// `vht_oper_centr_freq_seg0_idx` 参数，直接 `setChannel(36)` 必然回落；
/// 保持 ACS 开启并以下表约束，hostapd 即可自动推导中心频率 5250MHz（信道 50），
/// 实测满血握手 **2882 Mbps**。
pub const UNII_1_2A_160M: &[u8] = &[36, 40, 44, 48, 52, 56, 60, 64];

/// UNII-1 80MHz 信道集（偏好信道 < 149 时使用）。
pub const UNII_1_80M: &[u8] = &[36, 40, 44, 48];

/// UNII-3 80MHz 高信道集（偏好信道 ≥ 149 或未指定时使用，对齐旧代码默认）。
pub const UNII_3_80M: &[u8] = &[149, 153, 157, 161, 165];

/// 5GHz 本工具支持的全部合法信道（UNII-1/2A/3，手动锁定模式候选）。
pub const BAND5_ALL: &[u8] = &[36, 40, 44, 48, 52, 56, 60, 64, 149, 153, 157, 161, 165];

/// 2.4GHz 合法信道（1~13；信道 14 为日本专有，本工具不支持）。
pub const BAND2G4_ALL: &[u8] = &[1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13];

/// 6GHz PSC 首选扫描信道（客户端扫描 6GHz AP 时优先探测的信道）。
pub const BAND6G_PSC: &[u8] = &[5, 21, 37, 53, 69, 85, 101, 117, 133, 149, 165, 181, 197, 213, 229];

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
        assert_eq!(BAND5_ALL.len(), 13);
    }

    #[test]
    fn psc_channels_follow_6g_grid() {
        // PSC 信道号满足 ch ≡ 5 (mod 16)。
        for &ch in BAND6G_PSC {
            assert_eq!(ch % 16, 5);
        }
    }
}
