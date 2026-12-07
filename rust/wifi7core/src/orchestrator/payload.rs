//! Strongly typed JSON protocol payloads exchanged with `binderbridge.dex` (Layer 3).
//! 中文：【第 3 层 · 编排层】与 `binderbridge.dex` 通信的强类型 JSON 协议载荷。
//!
//! 替代旧 Java 散落的字符串参数与反射调用；
//! 所有参数由 Rust 侧根据类型系统计算并序列化为单一 JSON 载荷，
//! 经命令行安全转义后单次传递给 Java 进程。

use serde::{Deserialize, Serialize};

use super::OrchestratorError;
use crate::domain::{ChannelStrategy, RadioProfile};

/// Strongly typed operation request dispatched to `binderbridge.dex`.
/// 中文：传递给 `binderbridge.dex` 的强类型操作请求。
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(tag = "op", rename_all = "snake_case")]
pub enum BridgeRequest {
    /// Applies a radio profile and starts tethered hotspot sharing.
    /// 中文：应用射频配置并拉起全局网络共享热点。
    Apply(ApplyPayload),
    /// Stops the hotspot service and releases RF resources.
    /// 中文：停止热点服务并释放射频资源。
    Stop,
    /// Probes available SoftAP/Tethering reflection methods and fields without mutating settings.
    /// 中文：只读探测当前系统框架可用的 SoftAP/Tethering 反射方法与字段，不修改任何设置。
    ProbeApi,
    /// Read the saved auto-shutdown flag without changing configuration.
    /// 中文：只读查询已保存的热点自动关闭开关，不修改配置。
    IdleTimeoutStatus,
    /// Change the saved flag and optional duration, then independently read both back.
    /// 中文：修改已保存的自动关闭开关及可选超时时长，并独立回读核验。
    IdleTimeoutSet {
        /// Whether a hotspot with no clients may shut down automatically.
        /// 中文：无客户端连接时是否允许热点自动关闭。
        enabled: bool,
        /// Optional validated duration; omission preserves the stored value.
        /// 中文：可选的已校验超时时长（毫秒）；省略时保留原有保存值。
        #[serde(skip_serializing_if = "Option::is_none")]
        timeout_ms: Option<i64>,
    },
    /// Read only one fixed standard HAL stable interface version.
    /// 中文：仅读取单个固定标准 HAL 稳定接口版本号。
    MloHalStatus {
        /// Fixed Wi-Fi or `hostapd` target; no arbitrary service or transaction.
        /// 中文：固定的 Wi-Fi 或 `hostapd` HAL 查询目标，不接受任意服务名。
        target: crate::domain::mlo_diagnostics::HalTarget,
    },
    /// Guarded transaction for only the saved idle auto-shutdown flag.
    /// 中文：仅针对已保存空闲自动关闭开关的受控配置事务。
    ConfigTransaction {
        /// Validated operation.
        /// 中文：已校验的事务操作类型。
        operation: crate::domain::config_transaction::TransactionOperation,
        /// Present only during preparation.
        /// 中文：仅在 `prepare` 准备阶段携带的目标自动关闭策略。
        #[serde(skip_serializing_if = "Option::is_none")]
        auto_shutdown: Option<crate::domain::config_transaction::AutoShutdown>,
        /// Present only for apply, restore and discard.
        /// 中文：仅在 `apply`、`restore` 与 `discard` 阶段携带的事务 ID。
        #[serde(skip_serializing_if = "Option::is_none")]
        transaction_id: Option<crate::domain::config_transaction::TransactionId>,
    },
    /// Save, inspect, compare or discard a private configuration checkpoint.
    /// 中文：保存、查看、比对或丢弃私有配置检查点。
    MloCheckpoint {
        /// Fixed operation; no file path or configuration is accepted.
        /// 中文：固定检查点操作类型，不接受外部文件路径或配置内容。
        operation: crate::domain::mlo_checkpoint::CheckpointOperation,
    },
    /// Query usable SAP frequencies with the caller identity. The bridge returns
    /// a frequency array, or `{"unsupported":true}` only for an unavailable API.
    /// 中文：以调用方身份查询可用 SAP 频点；返回频点数组，仅接口不可用时返回 `{"unsupported":true}`。
    Channels {
        /// `WifiScanner` band mask, including DFS when applicable.
        /// 中文：`WifiScanner` 频段掩码（适用时包含 DFS 信道）。
        scanner_band: u8,
    },
}

const fn default_true() -> bool {
    true
}

/// Serialized hotspot startup configuration payload.
/// 中文：热点启动参数负载。
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ApplyPayload {
    /// Band identifier (AOSP `SoftApConfiguration.BAND_*`: 2.4G=1, 5G=2, 6G=4).
    /// 中文：频段代号（AOSP `SoftApConfiguration.BAND_*` 常量，如 2.4G=1, 5G=2, 6G=4）。
    pub band: u8,
    /// Bandwidth identifier (AOSP `SoftApInfo.CHANNEL_BANDWIDTH_*`: 160M=6, 80M=4).
    /// 中文：频宽代号（AOSP `SoftApInfo.CHANNEL_BANDWIDTH_*` 常量，如 160M=6, 80M=4）。
    pub bandwidth: u8,
    /// Allowed ACS channel list (empty clears residual ACS limits in copied configs).
    /// 中文：ACS 允许信道集合（空切片表示清除复制配置中残留的 ACS 限制）。
    pub allowed_acs_channels: Vec<u8>,
    /// Explicit primary channel (`0` enables ACS; non-zero calls `setChannel`).
    /// 中文：手动指定信道（`0` 表示 ACS 自动，非 0 则调用 `setChannel`）。
    pub channel: u8,
    /// Security mode identifier (AOSP `SoftApConfiguration.SECURITY_TYPE_*`).
    /// 中文：安全加密类型代号（AOSP `SoftApConfiguration.SECURITY_TYPE_*` 常量）。
    pub security: u8,
    /// Whether IEEE 802.11ax (Wi-Fi 6) is enabled.
    /// 中文：是否开启 802.11ax（Wi-Fi 6）。
    #[serde(default = "default_true")]
    pub wifi6: bool,
    /// Whether IEEE 802.11be (Wi-Fi 7) is enabled.
    /// 中文：是否开启 802.11be（Wi-Fi 7）。
    pub wifi7: bool,
    /// Whether SSID broadcast is hidden.
    /// 中文：是否隐藏广播 SSID。
    #[serde(default)]
    pub hidden_ssid: bool,
    /// Hotspot passphrase; `None` keeps the existing system passphrase or default.
    /// 中文：热点密码；`None` 表示由 Java 侧沿用系统现有密码或默认密码。
    pub passphrase: Option<String>,
}

impl ApplyPayload {
    /// Builds a bridge payload from a validated radio profile and refined channel list.
    /// 中文：由经过规划与厂商细化的射频配置档案构建负载。
    ///
    /// # Errors
    /// 明确主信道被厂商过滤掉时拒绝请求，不能重新扩展为自动选择。
    pub fn from_profile(
        profile: &RadioProfile,
        refined_channels: &[u8],
        passphrase: Option<String>,
    ) -> Result<Self, OrchestratorError> {
        if profile
            .channel
            .is_some_and(|channel| !refined_channels.contains(&channel))
        {
            return Err(OrchestratorError::RadioVerification(
                "Requested primary is unavailable for SAP at this width / 当前带宽下指定热点信道不可用，未修改热点".into(),
            ));
        }
        let strategy = profile.channel_strategy();
        let (channel, allowed) = if let ChannelStrategy::Acs160MPrimary(primary)
        | ChannelStrategy::Acs80MPrimary(primary) = strategy
        {
            if !refined_channels.contains(&primary) {
                return Err(OrchestratorError::RadioVerification(format!(
                    "primary channel {primary} excluded by channel planning / 主信道不在可用候选集中，未修改热点"
                )));
            }
            (0, vec![primary])
        } else if strategy.uses_acs()
            || (profile.band == crate::domain::Band::B6G && profile.channel.is_none())
        {
            (0, refined_channels.to_vec())
        } else {
            (profile.channel.unwrap_or(0), Vec::new())
        };

        Ok(Self {
            band: profile.band.aosp_id(),
            bandwidth: profile.bandwidth.aosp_id(),
            allowed_acs_channels: allowed,
            channel,
            security: profile.security.aosp_id(),
            wifi6: profile.wifi6 || profile.wifi7,
            wifi7: profile.wifi7,
            hidden_ssid: profile.hidden_ssid,
            passphrase,
        })
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::domain::{Band, Bandwidth, Security};

    #[test]
    fn secured_modes_keep_distinct_android_ids_and_passphrases() {
        for (security, expected_id) in [
            (Security::Wpa2Psk, 1),
            (Security::Wpa2Wpa3Transition, 2),
            (Security::Wpa3Sae, 3),
        ] {
            let profile = RadioProfile {
                security,
                ..RadioProfile::default()
            };
            // Android accepts UTF-8; do not turn the legacy ASCII helper into a transport gate.
            for passphrase in [
                None,
                Some("sample-password".to_owned()),
                Some("密码八个字符长度".to_owned()),
            ] {
                let payload = ApplyPayload::from_profile(&profile, &[36, 40, 44, 48], passphrase.clone())
                    .expect("valid secured profile");
                let value = serde_json::to_value(BridgeRequest::Apply(payload)).expect("apply JSON");
                assert_eq!(value["security"], expected_id);
                assert_eq!(
                    value["passphrase"],
                    serde_json::to_value(passphrase).expect("passphrase JSON")
                );
            }
        }
    }

    #[test]
    fn normalized_six_ghz_transition_request_sends_sae_only() {
        let profile = RadioProfile {
            band: Band::B6G,
            security: Security::Wpa2Wpa3Transition,
            ..RadioProfile::default()
        }
        .normalized();
        let payload = ApplyPayload::from_profile(&profile, &[1, 5, 9, 13, 17, 21, 25, 29], None)
            .expect("normalized six GHz");
        assert_eq!(payload.security, 3);
    }

    #[test]
    fn serialize_apply_payload_matches_schema() {
        let profile = RadioProfile {
            band: Band::B5G,
            bandwidth: Bandwidth::W160,
            channel: None,
            security: Security::Wpa3Sae,
            wifi6: true,
            wifi7: true,
            hidden_ssid: true,
        };
        let payload = ApplyPayload::from_profile(&profile, &[36, 40, 44, 48], Some("12345678".to_string()))
            .expect("valid payload");
        let req = BridgeRequest::Apply(payload);

        let json = serde_json::to_string(&req).expect("serialize json");
        assert!(json.contains(r#""op":"apply""#));
        assert!(json.contains(r#""band":2"#));
        assert!(json.contains(r#""bandwidth":6"#));
        assert!(json.contains(r#""allowed_acs_channels":[36,40,44,48]"#));
        assert!(json.contains(r#""wifi6":true"#));
        assert!(json.contains(r#""wifi7":true"#));
        assert!(json.contains(r#""hidden_ssid":true"#));
        assert!(!json.contains(r#""bands""#));

        let wifi5_profile = RadioProfile {
            band: Band::B5G,
            bandwidth: Bandwidth::W80,
            channel: None,
            security: Security::Wpa2Psk,
            wifi6: false,
            wifi7: false,
            hidden_ssid: false,
        };
        let wifi5_payload =
            ApplyPayload::from_profile(&wifi5_profile, &[36, 40, 44, 48], None).expect("wifi5 payload");
        let wifi5_json =
            serde_json::to_string(&BridgeRequest::Apply(wifi5_payload)).expect("serialize wifi5");
        assert!(wifi5_json.contains(r#""wifi6":false"#));
        assert!(wifi5_json.contains(r#""wifi7":false"#));
        assert!(wifi5_json.contains(r#""hidden_ssid":false"#));
    }

    #[test]
    fn explicit_160_primary_survives_payload_and_filtering() {
        for primary in [36, 40, 44, 48] {
            let profile = RadioProfile {
                channel: Some(primary),
                ..RadioProfile::default()
            };
            let payload =
                ApplyPayload::from_profile(&profile, &[36, 40, 44, 48], None).expect("supported primary");
            assert_eq!(payload.allowed_acs_channels, vec![primary]);
            assert_eq!(payload.channel, 0); // Preserve ACS for wide-channel center selection.
            assert!(ApplyPayload::from_profile(&profile, &[149, 153], None).is_err());
        }
    }

    #[test]
    fn serialize_stop_request() {
        let req = BridgeRequest::Stop;
        let json = serde_json::to_string(&req).expect("serialize stop");
        assert_eq!(json, r#"{"op":"stop"}"#);
    }

    #[test]
    fn six_ghz_auto_and_manual_keep_device_channel_restrictions() {
        let mut profile = RadioProfile {
            band: Band::B6G,
            bandwidth: Bandwidth::W80,
            ..Default::default()
        };
        let payload = ApplyPayload::from_profile(&profile, &[1, 5, 9, 13], None).expect("auto");
        assert_eq!(payload.allowed_acs_channels, [1, 5, 9, 13]);
        assert_eq!(payload.channel, 0);
        profile.channel = Some(1);
        let payload = ApplyPayload::from_profile(&profile, &[1, 5, 9, 13], None).expect("manual non-PSC");
        assert_eq!(payload.channel, 1);
        assert_eq!(payload.allowed_acs_channels, [] as [u8; 0]);
        profile.channel = Some(17);
        assert!(ApplyPayload::from_profile(&profile, &[1, 5, 9, 13], None).is_err());
    }
}
