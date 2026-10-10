//! 【第 3 层 · 编排层】与 `binderbridge.dex` 通信的强类型 JSON 协议载荷。
//!
//! 替代旧 Java 散落的字符串参数与反射调用；
//! 所有参数由 Rust 侧根据类型系统计算并序列化为单一 JSON 载荷，
//! 经命令行安全转义后单次传递给 Java 进程。

use serde::{Deserialize, Serialize};

use crate::domain::RadioProfile;

/// 传递给 `binderbridge.dex` 的强类型操作请求。
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(tag = "op", rename_all = "snake_case")]
pub enum BridgeRequest {
    /// 应用射频配置并拉起全局网络共享热点
    Apply(ApplyPayload),
    /// 停止热点服务并释放射频资源
    Stop,
}

/// 热点启动参数负载。
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ApplyPayload {
    /// 频段代号（AOSP `SoftApConfiguration.BAND_*` 常量，如 2.4G=1, 5G=2, 6G=4）
    pub band: u8,
    /// 频宽代号（AOSP `SoftApInfo.CHANNEL_BANDWIDTH_*` 常量，如 160M=6, 80M=4）
    pub bandwidth: u8,
    /// ACS 允许信道集合（空切片表示不调用 `setAllowedAcsChannels`）
    pub allowed_acs_channels: Vec<u8>,
    /// 手动指定信道（`0` 表示 ACS 自动，非 0 则调用 `setChannel`）
    pub channel: u8,
    /// 安全加密类型代号（AOSP `SoftApConfiguration.SECURITY_TYPE_*` 常量）
    pub security: u8,
    /// 是否开启 802.11be（Wi-Fi 7）
    pub wifi7: bool,
    /// 热点密码；`None` 表示由 Java 侧沿用系统现有密码或默认密码
    pub passphrase: Option<String>,
}

impl ApplyPayload {
    /// 由经过规划与厂商细化的射频配置档案构建负载。
    #[must_use]
    pub fn from_profile(
        profile: &RadioProfile,
        refined_channels: &'static [u8],
        passphrase: Option<String>,
    ) -> Self {
        let strategy = profile.channel_strategy();
        let (channel, allowed) = if strategy.uses_acs() {
            (0, refined_channels.to_vec())
        } else {
            (profile.channel.unwrap_or(0), Vec::new())
        };

        Self {
            band: profile.band.aosp_id(),
            bandwidth: profile.bandwidth.aosp_id(),
            allowed_acs_channels: allowed,
            channel,
            security: profile.security.aosp_id(),
            wifi7: profile.wifi7,
            passphrase,
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::domain::{Band, Bandwidth, Security};

    #[test]
    fn serialize_apply_payload_matches_schema() {
        let profile = RadioProfile {
            band: Band::B5G,
            bandwidth: Bandwidth::W160,
            channel: None,
            security: Security::Wpa3Sae,
            wifi7: true,
        };
        let payload = ApplyPayload::from_profile(&profile, &[36, 40, 44, 48], Some("12345678".to_string()));
        let req = BridgeRequest::Apply(payload);

        let json = serde_json::to_string(&req).expect("serialize json");
        assert!(json.contains(r#""op":"apply""#));
        assert!(json.contains(r#""band":2"#));
        assert!(json.contains(r#""bandwidth":6"#));
        assert!(json.contains(r#""allowed_acs_channels":[36,40,44,48]"#));
        assert!(json.contains(r#""wifi7":true"#));
    }

    #[test]
    fn serialize_stop_request() {
        let req = BridgeRequest::Stop;
        let json = serde_json::to_string(&req).expect("serialize stop");
        assert_eq!(json, r#"{"op":"stop"}"#);
    }
}
