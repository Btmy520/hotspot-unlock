//! 【第 2 层 · 领域模型】热点安全认证模式。
//!
//! 取代旧 `HotspotEngine` 中 `"wpa2".equalsIgnoreCase(security) ...` 匹配链
//! 与 Android `SoftApConfiguration.SECURITY_TYPE_*` 常量保持一致。

/// 热点安全认证模式。
///
/// 映射 AOSP `SoftApConfiguration.SECURITY_TYPE_*`；
/// 口令合规规则收敛于 [`Security::passphrase_valid`] 唯一入口。
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, serde::Serialize, serde::Deserialize)]
pub enum Security {
    /// 开放网络（免密，仅调试用）
    #[serde(rename = "open")]
    Open,
    /// WPA2-PSK (AES-CCMP)
    #[serde(rename = "wpa2")]
    Wpa2Psk,
    /// WPA3-SAE（6GHz 频段强制；Wi-Fi 7 推荐）
    #[serde(rename = "wpa3")]
    Wpa3Sae,
}

impl Security {
    /// 映射 AOSP 常量：`OPEN=0`、`WPA2_PSK=1`、`WPA3_SAE=3`。
    /// 值 2 是 `WPA3_SAE_TRANSITION`，不能用于请求纯 WPA2。
    #[must_use]
    pub const fn aosp_id(self) -> u8 {
        match self {
            Self::Open => 0,
            Self::Wpa2Psk => 1,
            Self::Wpa3Sae => 3,
        }
    }

    /// 从 AOSP `SecurityType` 常量值反解支持的安全模式。
    /// 混合模式等未建模类型返回 `None`，不能误报为纯 WPA2。
    #[must_use]
    pub const fn from_aosp_id(id: u8) -> Option<Self> {
        match id {
            0 => Some(Self::Open),
            1 => Some(Self::Wpa2Psk),
            3 => Some(Self::Wpa3Sae),
            _ => None,
        }
    }

    /// CLI / JSON 协议中的规范键名。
    #[must_use]
    pub const fn key(self) -> &'static str {
        match self {
            Self::Open => "open",
            Self::Wpa2Psk => "wpa2",
            Self::Wpa3Sae => "wpa3",
        }
    }

    /// 从 CLI 键名解析（对齐旧代码别名：`open/none`、`wpa2`、`wpa3`）。
    ///
    /// ```
    /// use wifi7core::domain::Security;
    /// assert_eq!(Security::from_key("WPA3"), Some(Security::Wpa3Sae));
    /// assert_eq!(Security::from_key("none"), Some(Security::Open));
    /// assert_eq!(Security::from_key("wep"), None); // WEP 已淘汰，显式拒绝
    /// ```
    #[must_use]
    pub fn from_key(key: &str) -> Option<Self> {
        match key.to_ascii_lowercase().as_str() {
            "open" | "none" => Some(Self::Open),
            "wpa2" | "wpa2-psk" => Some(Self::Wpa2Psk),
            "wpa3" | "sae" | "wpa3-sae" => Some(Self::Wpa3Sae),
            _ => None,
        }
    }

    /// 本模式是否需要口令。
    #[must_use]
    pub const fn requires_passphrase(self) -> bool {
        !matches!(self, Self::Open)
    }

    /// 校验口令在本模式下是否合规。
    ///
    /// 规则（IEEE 802.11i）：WPA2/WPA3 口令须为 **8..=63 个 ASCII 字符**；
    /// 开放网络恒合法。取代旧代码 `pass == null || pass.length() < 8`
    /// 的三段式兜底（旧逻辑还会静默回退到当前系统配置密码，见编排层处理）。
    #[must_use]
    pub fn passphrase_valid(self, passphrase: &str) -> bool {
        match self {
            Self::Open => true,
            Self::Wpa2Psk | Self::Wpa3Sae => (8..=63).contains(&passphrase.len()) && passphrase.is_ascii(),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn aosp_id_matches_android_security_contract() {
        assert_eq!(Security::Open.aosp_id(), 0);
        assert_eq!(Security::Wpa2Psk.aosp_id(), 1);
        assert_eq!(Security::Wpa3Sae.aosp_id(), 3);
    }

    #[test]
    fn platform_readback_does_not_mislabel_transition_mode() {
        assert_eq!(Security::from_aosp_id(0), Some(Security::Open));
        assert_eq!(Security::from_aosp_id(1), Some(Security::Wpa2Psk));
        assert_eq!(Security::from_aosp_id(2), None);
        assert_eq!(Security::from_aosp_id(3), Some(Security::Wpa3Sae));
        assert_eq!(Security::from_aosp_id(255), None);
    }

    #[test]
    fn from_key_accepts_legacy_aliases() {
        assert_eq!(Security::from_key("open"), Some(Security::Open));
        assert_eq!(Security::from_key("NONE"), Some(Security::Open));
        assert_eq!(Security::from_key("wpa2"), Some(Security::Wpa2Psk));
        assert_eq!(Security::from_key("Wpa3"), Some(Security::Wpa3Sae));
        assert_eq!(Security::from_key("sae"), Some(Security::Wpa3Sae));
        assert_eq!(Security::from_key("wpa"), None);
    }

    #[test]
    fn passphrase_rules() {
        assert!(Security::Open.passphrase_valid(""));
        assert!(Security::Open.passphrase_valid("whatever"));
        assert!(!Security::Wpa3Sae.passphrase_valid("1234567")); // 7 位，过短
        assert!(Security::Wpa3Sae.passphrase_valid("12345678")); // 8 位，下限
        assert!(Security::Wpa2Psk.passphrase_valid(&"a".repeat(63))); // 上限
        assert!(!Security::Wpa2Psk.passphrase_valid(&"a".repeat(64))); // 超长
        assert!(!Security::Wpa3Sae.passphrase_valid("密码八个字符长度")); // 非 ASCII
    }

    #[test]
    fn key_roundtrip() {
        for sec in [Security::Open, Security::Wpa2Psk, Security::Wpa3Sae] {
            assert_eq!(Security::from_key(sec.key()), Some(sec));
        }
    }
}
