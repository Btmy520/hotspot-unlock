//! 【第 2 层 · 领域模型】射频配置档案聚合与合规校验。
//!
//! 将旧代码散落三处的规则收拢为单一事实来源：
//! - 频段 × 频宽支持矩阵：旧 `RadioConfig.getAvailableBandwidths` 的 if-else 拼接
//! - 6GHz 强制 WPA3：旧 Engine 内静默改写 `secType` 的内联分支
//! - 信道合法性：旧 UI 层 Spinner 与 Engine 各自为政的判定

use crate::domain::{Band, Bandwidth, ChannelStrategy, Security, channel};

/// 频段 × 频宽 合规矩阵。
///
/// 数据来源（逐行对齐旧 `RadioConfig.getAvailableBandwidths`）：
/// - 2.4G：仅 20/40（硬件 PHY 限制）
/// - 5G：20/40/80/160（UI 对 320M 置灰）
/// - 6G：全档位含 320（须经 Root 身份及设备热点信道能力校验）
const WIDTH_MATRIX: &[(Band, &[Bandwidth])] = &[
    (Band::B2G4, &[Bandwidth::W20, Bandwidth::W40]),
    (
        Band::B5G,
        &[Bandwidth::W20, Bandwidth::W40, Bandwidth::W80, Bandwidth::W160],
    ),
    (
        Band::B6G,
        &[
            Bandwidth::W20,
            Bandwidth::W40,
            Bandwidth::W80,
            Bandwidth::W160,
            Bandwidth::W320,
        ],
    ),
];

/// 一次热点调优的完整射频配置档案（不可变值对象）。
///
/// 贯穿编排层流水线的唯一数据载体；构造后先经
/// [`normalized`](Self::normalized) 应用强制规则、再经
/// [`validate`](Self::validate) 校验硬约束，方可进入执行阶段。
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct RadioProfile {
    /// 频段
    pub band: Band,
    /// 频宽档位
    pub bandwidth: Bandwidth,
    /// 偏好信道；`None` 表示 ACS 自动（等价于旧 CLI `--channel 0`）
    pub channel: Option<u8>,
    /// 安全认证模式
    pub security: Security,
    /// 是否启用 802.11ax（Wi-Fi 6）；启用 Wi-Fi 7 或 6 GHz 时自动为 true
    pub wifi6: bool,
    /// 是否启用 802.11be（Wi-Fi 7）
    pub wifi7: bool,
    /// 是否隐藏广播 SSID (Hidden SSID)
    pub hidden_ssid: bool,
}

/// 配置校验错误（类型化，替代旧代码的静默修正与散落 Toast）。
#[derive(Debug, Clone, Copy, PartialEq, Eq, thiserror::Error)]
pub enum ValidationError {
    /// 频段不支持所请求的频宽档位
    #[error("band {band:?} does not support bandwidth {width:?}")]
    UnsupportedWidth {
        /// 请求频段
        band: Band,
        /// 请求频宽
        width: Bandwidth,
    },
    /// 主信道不在本工具支持的连续 160 MHz 信道块内。
    #[error(
        "channel {channel} is outside the supported 5 GHz / 160 MHz block (36–64, 100–128) / 主信道不在支持的 160 MHz 块内"
    )]
    Unsupported160Channel {
        /// 请求主信道。
        channel: u8,
    },
    /// The primary is valid in the band but has no complete block at this width.
    #[error("channel {channel} cannot use {width:?} / 指定信道没有对应的完整捆绑频宽")]
    UnsupportedChannelWidth {
        /// Requested primary channel.
        channel: u8,
        /// Requested bonded width.
        width: Bandwidth,
    },
    /// 信道不属于当前频段的支持范围
    #[error("channel {channel} is not valid for band {band:?}")]
    InvalidChannel {
        /// 请求频段
        band: Band,
        /// 请求信道
        channel: u8,
    },
}

impl Default for RadioProfile {
    /// 默认档案 = CLI 旧默认值：`--band 5g --width 160 --channel 0 --sec wpa3 --ax true --be true`。
    /// （UI 同样默认自动；明确选择会显式传参。）
    fn default() -> Self {
        Self {
            band: Band::B5G,
            bandwidth: Bandwidth::W160,
            channel: None,
            security: Security::Wpa3Sae,
            wifi6: true,
            wifi7: true,
            hidden_ssid: false,
        }
    }
}

impl RadioProfile {
    /// 查询频段支持的频宽档位（查矩阵，替代旧 if-else 拼接列表）。
    ///
    /// ```
    /// use wifi7core::domain::{Bandwidth, RadioProfile};
    /// use wifi7core::domain::Band;
    /// assert_eq!(
    ///     RadioProfile::supported_widths(Band::B5G),
    ///     &[Bandwidth::W20, Bandwidth::W40, Bandwidth::W80, Bandwidth::W160]
    /// );
    /// ```
    #[must_use]
    pub fn supported_widths(band: Band) -> &'static [Bandwidth] {
        WIDTH_MATRIX
            .iter()
            .find(|(b, _)| *b == band)
            .map_or(&[], |(_, widths)| *widths)
    }

    /// 应用**强制合规规则**，返回修正后的新档案（原档案不变）。
    ///
    /// 当前规则（逐条对齐旧实现，新增规则请同步更新本表）：
    ///
    /// | # | 规则 | 旧代码出处 |
    /// |---|---|---|
    /// | 1 | 6GHz 强制 WPA3-SAE（Wi-Fi Alliance 认证要求） | Engine `if (bandConst == BAND_6GHZ) secType = WPA3` |
    #[must_use]
    pub fn normalized(self) -> Self {
        let security = match self.band {
            Band::B6G => Security::Wpa3Sae,
            _ => self.security,
        };
        let wifi6 = self.wifi6 || self.wifi7 || self.band == Band::B6G;
        Self {
            security,
            wifi6,
            ..self
        }
    }

    /// 校验档案硬约束。
    ///
    /// **一次性收集全部违规项**（优于旧代码逐条 Toast / 静默修正），
    /// CLI 可完整列出后退出，UI 可整体渲染。
    ///
    /// # Errors
    /// 档案存在任一违规项时返回 `Err(Vec<ValidationError>)`。
    pub fn validate(&self) -> Result<(), Vec<ValidationError>> {
        let mut errors = Vec::new();

        if !Self::supported_widths(self.band).contains(&self.bandwidth) {
            errors.push(ValidationError::UnsupportedWidth {
                band: self.band,
                width: self.bandwidth,
            });
        }
        if let Some(ch) = self.channel {
            if !self.band.is_valid_channel(ch) {
                errors.push(ValidationError::InvalidChannel {
                    band: self.band,
                    channel: ch,
                });
            } else if self.band == Band::B5G
                && self.bandwidth == Bandwidth::W160
                && !channel::BAND5_160M.contains(&ch)
            {
                errors.push(ValidationError::Unsupported160Channel { channel: ch });
            } else if !crate::domain::ChannelPlanner::plan(self).contains(&ch) {
                errors.push(ValidationError::UnsupportedChannelWidth {
                    channel: ch,
                    width: self.bandwidth,
                });
            }
        }

        match errors.as_slice() {
            [] => Ok(()),
            _ => Err(errors),
        }
    }

    /// 推导本档案的 ACS 信道策略（便捷转发，保持调用点语义化）。
    #[must_use]
    pub const fn channel_strategy(&self) -> ChannelStrategy {
        ChannelStrategy::resolve(self.band, self.bandwidth, self.channel)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn width_matrix_matches_legacy_ui_rules() {
        assert_eq!(
            RadioProfile::supported_widths(Band::B2G4),
            &[Bandwidth::W20, Bandwidth::W40]
        );
        assert_eq!(
            RadioProfile::supported_widths(Band::B5G),
            &[Bandwidth::W20, Bandwidth::W40, Bandwidth::W80, Bandwidth::W160]
        );
        assert!(RadioProfile::supported_widths(Band::B6G).contains(&Bandwidth::W320));
    }

    #[test]
    fn default_profile_matches_legacy_cli_defaults() {
        let p = RadioProfile::default();
        assert_eq!(p.band, Band::B5G);
        assert_eq!(p.bandwidth, Bandwidth::W160);
        assert_eq!(p.channel, None);
        assert_eq!(p.security, Security::Wpa3Sae);
        assert!(p.wifi6);
        assert!(p.wifi7);
        assert!(!p.hidden_ssid);
        assert!(p.validate().is_ok());
    }

    #[test]
    fn normalize_enforces_wifi6_for_wifi7_and_6g_while_allowing_wifi5() {
        let wifi5 = RadioProfile {
            band: Band::B5G,
            wifi6: false,
            wifi7: false,
            ..RadioProfile::default()
        }
        .normalized();
        assert!(!wifi5.wifi6);
        assert!(!wifi5.wifi7);

        let wifi7 = RadioProfile {
            band: Band::B5G,
            wifi6: false,
            wifi7: true,
            ..RadioProfile::default()
        }
        .normalized();
        assert!(wifi7.wifi6);
        assert!(wifi7.wifi7);

        let six_g = RadioProfile {
            band: Band::B6G,
            wifi6: false,
            wifi7: false,
            ..RadioProfile::default()
        }
        .normalized();
        assert!(six_g.wifi6);
    }

    #[test]
    fn normalize_forces_wpa3_on_6g() {
        for security in [
            Security::Open,
            Security::Wpa2Psk,
            Security::Wpa2Wpa3Transition,
            Security::Wpa3Sae,
        ] {
            for band in [Band::B2G4, Band::B5G, Band::B6G] {
                let profile = RadioProfile {
                    band,
                    security,
                    ..RadioProfile::default()
                };
                let expected = if band == Band::B6G {
                    Security::Wpa3Sae
                } else {
                    security
                };
                assert_eq!(profile.normalized().security, expected);
            }
        }
    }

    #[test]
    fn validate_rejects_unsupported_width() {
        let p = RadioProfile {
            band: Band::B2G4,
            bandwidth: Bandwidth::W160,
            ..RadioProfile::default()
        };
        assert_eq!(
            p.validate(),
            Err(vec![ValidationError::UnsupportedWidth {
                band: Band::B2G4,
                width: Bandwidth::W160,
            }])
        );

        // 5G + 320M：UI 置灰项，CLI 同样拒绝
        let q = RadioProfile {
            bandwidth: Bandwidth::W320,
            ..RadioProfile::default()
        };
        match q.validate() {
            Err(errors) => assert!(
                matches!(errors.as_slice(), [ValidationError::UnsupportedWidth { .. }]),
                "expected UnsupportedWidth, got: {errors:?}"
            ),
            Ok(()) => panic!("5G+320M must be rejected"),
        }
    }

    #[test]
    fn validate_collects_all_violations_at_once() {
        let p = RadioProfile {
            band: Band::B2G4,
            bandwidth: Bandwidth::W320,
            channel: Some(200),
            ..RadioProfile::default()
        };
        assert_eq!(
            p.validate().err().map(|v| v.len()),
            Some(2) // 频宽非法 + 信道非法，一次报全
        );
    }

    #[test]
    fn rejects_primary_outside_supported_160_block() {
        let profile = RadioProfile {
            channel: Some(149),
            ..RadioProfile::default()
        };
        assert_eq!(
            profile.validate(),
            Err(vec![ValidationError::Unsupported160Channel { channel: 149 }])
        );
        for channel in channel::UNII_1_2A_160M {
            assert!(
                RadioProfile {
                    channel: Some(*channel),
                    ..profile
                }
                .validate()
                .is_ok()
            );
        }
    }

    #[test]
    fn strategy_forwarding() {
        assert_eq!(
            RadioProfile::default().channel_strategy(),
            ChannelStrategy::Acs160M
        );
    }

    #[test]
    fn six_ghz_validates_full_width_blocks_and_non_psc_primaries() {
        for (width, last, count) in [
            (Bandwidth::W20, 233, 60),
            (Bandwidth::W40, 229, 58),
            (Bandwidth::W80, 221, 56),
            (Bandwidth::W160, 221, 56),
            (Bandwidth::W320, 221, 56),
        ] {
            let mut profile = RadioProfile {
                band: Band::B6G,
                bandwidth: width,
                ..Default::default()
            };
            assert_eq!(crate::domain::ChannelPlanner::plan(&profile).len(), count);
            for primary in crate::domain::ChannelPlanner::plan(&profile) {
                profile.channel = Some(*primary);
                assert!(profile.validate().is_ok(), "{width:?} primary {primary}");
            }
            assert_eq!(crate::domain::ChannelPlanner::plan(&profile).last(), Some(&last));
            profile.channel = Some(3);
            assert!(profile.validate().is_err());
        }
        for (primary, width) in [(2, Bandwidth::W40), (233, Bandwidth::W40), (225, Bandwidth::W80)] {
            assert!(
                RadioProfile {
                    band: Band::B6G,
                    bandwidth: width,
                    channel: Some(primary),
                    ..Default::default()
                }
                .validate()
                .is_err()
            );
        }
    }
}
