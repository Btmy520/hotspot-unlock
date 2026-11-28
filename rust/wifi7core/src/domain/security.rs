//! Hotspot security authentication modes for the domain layer.
//!
//! Replaces legacy string-matching chains in `HotspotEngine` and aligns with Android
//! `SoftApConfiguration.SECURITY_TYPE_*` constants.
//!
//! 中文：【第 2 层 · 领域模型】热点安全认证模式。取代旧 `HotspotEngine` 字符串匹配链，
//! 与 Android `SoftApConfiguration.SECURITY_TYPE_*` 常量保持一致。

/// Hotspot security authentication mode.
///
/// Maps to AOSP `SoftApConfiguration.SECURITY_TYPE_*`. [`Security::passphrase_valid`] only
/// retains the project's legacy ASCII check and does not replace Android passphrase validation.
///
/// 中文：热点安全认证模式，映射 AOSP `SoftApConfiguration.SECURITY_TYPE_*`；
/// [`Security::passphrase_valid`] 仅保留项目旧 ASCII 兼容规则，不代替 Android 的口令校验。
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, serde::Serialize, serde::Deserialize)]
pub enum Security {
    /// Open network (no passphrase; debugging only).
    /// 中文：开放网络（免密，仅调试用）。
    #[serde(rename = "open")]
    Open,
    /// WPA2-PSK (AES-CCMP).
    /// 中文：WPA2-PSK (AES-CCMP) 加密。
    #[serde(rename = "wpa2")]
    Wpa2Psk,
    /// WPA2-PSK / WPA3-SAE transition mode accepting both client generations.
    /// 中文：WPA2-PSK / WPA3-SAE 混合模式，允许两类客户端连接。
    #[serde(rename = "wpa2_wpa3", alias = "wpa3_transition")]
    Wpa2Wpa3Transition,
    /// WPA3-SAE (mandatory on 6 GHz; recommended for Wi-Fi 7).
    /// 中文：WPA3-SAE（6 GHz 频段强制；Wi-Fi 7 推荐）。
    #[serde(rename = "wpa3")]
    Wpa3Sae,
}

impl Security {
    /// Maps to AOSP constants: `OPEN=0`, `WPA2_PSK=1`, `WPA3_SAE_TRANSITION=2`, `WPA3_SAE=3`.
    /// 中文：映射 AOSP 常量：`OPEN=0`、`WPA2_PSK=1`、`WPA3_SAE_TRANSITION=2`、`WPA3_SAE=3`。
    #[must_use]
    pub const fn aosp_id(self) -> u8 {
        match self {
            Self::Open => 0,
            Self::Wpa2Psk => 1,
            Self::Wpa2Wpa3Transition => 2,
            Self::Wpa3Sae => 3,
        }
    }

    /// Decodes a supported security mode from an AOSP `SecurityType` constant.
    ///
    /// Unmodeled values return `None` rather than mislabeling them as WPA2 or transition mode.
    ///
    /// 中文：从 AOSP `SecurityType` 常量值反解支持的安全模式；未建模类型返回 `None`。
    #[must_use]
    pub const fn from_aosp_id(id: u8) -> Option<Self> {
        match id {
            0 => Some(Self::Open),
            1 => Some(Self::Wpa2Psk),
            2 => Some(Self::Wpa2Wpa3Transition),
            3 => Some(Self::Wpa3Sae),
            _ => None,
        }
    }

    /// Canonical key used in the CLI and JSON protocols.
    /// 中文：CLI / JSON 协议中的规范键名。
    #[must_use]
    pub const fn key(self) -> &'static str {
        match self {
            Self::Open => "open",
            Self::Wpa2Psk => "wpa2",
            Self::Wpa2Wpa3Transition => "wpa2_wpa3",
            Self::Wpa3Sae => "wpa3",
        }
    }

    /// Parses a security mode from a CLI key (`wpa2_wpa3` and `wpa3_transition` both map to transition).
    /// 中文：从 CLI 键名解析，混合模式同时接受 `wpa2_wpa3` 和 `wpa3_transition`。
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
            "wpa2_wpa3" | "wpa3_transition" => Some(Self::Wpa2Wpa3Transition),
            "wpa3" | "sae" | "wpa3-sae" => Some(Self::Wpa3Sae),
            _ => None,
        }
    }

    /// Reports whether this security mode requires a passphrase.
    /// 中文：本模式是否需要口令。
    #[must_use]
    pub const fn requires_passphrase(self) -> bool {
        !matches!(self, Self::Open)
    }

    /// Checks whether `passphrase` satisfies the legacy ASCII compatibility rule (`8..=63` ASCII).
    ///
    /// Always returns `true` for [`Self::Open`]. Android supports UTF-8 passphrases, so callers
    /// sending configurations do not use this helper to reject valid platform passphrases.
    ///
    /// 中文：检查口令是否符合项目旧 ASCII 兼容规则（`8..=63` 个 ASCII 字符，开放网络恒返回
    /// `true`）；并非平台合法性校验，发送配置时不用于拒绝合法 UTF-8 口令。
    #[must_use]
    pub fn passphrase_valid(self, passphrase: &str) -> bool {
        match self {
            Self::Open => true,
            Self::Wpa2Psk | Self::Wpa2Wpa3Transition | Self::Wpa3Sae => {
                (8..=63).contains(&passphrase.len()) && passphrase.is_ascii()
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn aosp_id_matches_android_security_contract() {
        // Paired with app/.../SecurityPlatformContractTest.java's bundled SDK constants.
        assert_eq!(Security::Open.aosp_id(), 0);
        assert_eq!(Security::Wpa2Psk.aosp_id(), 1);
        assert_eq!(Security::Wpa2Wpa3Transition.aosp_id(), 2);
        assert_eq!(Security::Wpa3Sae.aosp_id(), 3);
    }

    #[test]
    fn platform_readback_does_not_mislabel_transition_mode() {
        assert_eq!(Security::from_aosp_id(0), Some(Security::Open));
        assert_eq!(Security::from_aosp_id(1), Some(Security::Wpa2Psk));
        assert_eq!(Security::from_aosp_id(2), Some(Security::Wpa2Wpa3Transition));
        assert_eq!(Security::from_aosp_id(3), Some(Security::Wpa3Sae));
        assert_eq!(Security::from_aosp_id(4), None);
        assert_eq!(Security::from_aosp_id(5), None);
        assert_eq!(Security::from_aosp_id(255), None);
    }

    #[test]
    fn from_key_accepts_legacy_aliases() {
        assert_eq!(Security::from_key("open"), Some(Security::Open));
        assert_eq!(Security::from_key("NONE"), Some(Security::Open));
        assert_eq!(Security::from_key("wpa2"), Some(Security::Wpa2Psk));
        assert_eq!(
            Security::from_key("WPA2_WPA3"),
            Some(Security::Wpa2Wpa3Transition)
        );
        assert_eq!(
            Security::from_key("wpa3_transition"),
            Some(Security::Wpa2Wpa3Transition)
        );
        assert_eq!(Security::from_key("Wpa3"), Some(Security::Wpa3Sae));
        assert_eq!(Security::from_key("sae"), Some(Security::Wpa3Sae));
        assert_eq!(Security::from_key("wpa"), None);
    }

    #[test]
    fn legacy_ascii_passphrase_compatibility() {
        assert!(Security::Open.passphrase_valid(""));
        assert!(Security::Open.passphrase_valid("whatever"));
        for security in [Security::Wpa2Psk, Security::Wpa2Wpa3Transition, Security::Wpa3Sae] {
            assert!(security.requires_passphrase());
            for invalid in ["", "1234567", &"a".repeat(64), "密码八个字符长度"] {
                assert!(!security.passphrase_valid(invalid));
            }
            for valid in ["12345678", &"a".repeat(63)] {
                assert!(security.passphrase_valid(valid));
            }
        }
    }

    #[test]
    fn key_roundtrip() {
        for sec in [
            Security::Open,
            Security::Wpa2Psk,
            Security::Wpa2Wpa3Transition,
            Security::Wpa3Sae,
        ] {
            assert_eq!(Security::from_key(sec.key()), Some(sec));
            let json = serde_json::to_string(&sec).expect("security JSON");
            assert_eq!(json, format!("\"{}\"", sec.key()));
            assert_eq!(
                serde_json::from_str::<Security>(&json).expect("security decode"),
                sec
            );
        }
        assert_eq!(
            serde_json::from_str::<Security>("\"wpa3_transition\"").expect("alias"),
            Security::Wpa2Wpa3Transition
        );
        assert!(serde_json::from_str::<Security>("\"unknown\"").is_err());
    }
}
