//! # 【基础设施】编译期双语国际化表驱动模块（i18n）
//!
//! 替代旧 Java 端的 `msg(zh, en)` 散点动态调用；
//! 采用强类型枚举 + 编译期 const 双维映射表驱动，实现零堆分配的国际化信息渲染。

use std::str::FromStr;

/// 支持的界面与日志语言。
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum Lang {
    /// 简体中文（默认）
    #[default]
    Zh,
    /// 英文 (English)
    En,
}

impl Lang {
    /// 依据环境变量与系统属性尝试自动探测当前终端语言。
    #[must_use]
    pub fn detect() -> Self {
        if let Ok(lang_env) = std::env::var("LANG") {
            if let Ok(parsed) = Self::from_str(&lang_env) {
                return parsed;
            }
        }
        if let Ok(lc_env) = std::env::var("LC_ALL") {
            if let Ok(parsed) = Self::from_str(&lc_env) {
                return parsed;
            }
        }
        Self::Zh
    }

    /// 获取静态消息文本。
    #[must_use]
    pub const fn msg(self, key: MsgKey) -> &'static str {
        key.text(self)
    }

    /// 已核对的实际主信道与带宽，不代表客户端协议或握手速率。
    #[must_use]
    pub fn verified_radio_line(self, band: &str, channel: u8, mhz: u16) -> String {
        match self {
            Self::Zh => format!("[OK] 实测射频: {band} / 主信道 {channel} / {mhz} MHz"),
            Self::En => format!("[OK] Verified radio: {band} / primary {channel} / {mhz} MHz"),
        }
    }

    /// 射频配置参数回显行（含动态参数，模板封装于 i18n 层内部，调用方零分支）。
    #[must_use]
    pub fn rf_config_line(
        self,
        band: &str,
        mhz: u16,
        channel_display: &str,
        security: &str,
        wifi7: bool,
    ) -> String {
        match self {
            Self::Zh => format!(
                "[*] 配置参数: 频段={band}, 频宽={mhz}MHz, 信道={channel_display}, 安全={security}, Wi-Fi 7={wifi7}"
            ),
            Self::En => format!(
                "[*] RF Configuration: band={band}, bandwidth={mhz}MHz, channel={channel_display}, security={security}, Wi-Fi 7={wifi7}"
            ),
        }
    }
}

impl FromStr for Lang {
    type Err = ();

    fn from_str(s: &str) -> Result<Self, Self::Err> {
        let lower = s.to_ascii_lowercase();
        if lower.starts_with("zh") {
            Ok(Self::Zh)
        } else if lower.starts_with("en") {
            Ok(Self::En)
        } else {
            Err(())
        }
    }
}

/// 系统消息键强类型枚举。
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum MsgKey {
    /// 正在关闭热点并释放射频资源
    StoppingHotspot,
    /// 热点已成功停止
    StoppedSuccess,
    /// 正在启动全球网络共享服务
    StartingTethering,
    /// 热点已成功启动
    StartedSuccess,
    /// 射频参数已就绪
    RfConfigReady,
    /// `ColorOS` 射频控制器已就绪
    ColorOsRfReady,
    /// 锁定 160MHz 连续信道集
    Locked160MChannels,
    /// 锁定 80MHz 信道集
    Locked80MChannels,
    /// 6GHz 频段强制启用 WPA3-SAE
    Wpa3ForcedOn6G,
    /// 成功应用防休眠锁定
    AntiSleepLocked,
    /// 正在恢复默认休眠策略
    AntiSleepUnlocked,
    /// 守护进程运行中
    WatchdogRunning,
    /// 守护进程已退出
    WatchdogExited,
    /// 未知子命令
    UnknownCommand,
    /// 操作失败
    OperationFailed,
    /// 热点状态：运行中
    StatusRunning,
    /// 热点状态：已停止
    StatusStopped,
}

impl MsgKey {
    /// 获取指定语言对应的消息文本。
    ///
    /// 穷尽 match 实现：新增 `MsgKey` 变体时编译器强制补齐双语翻译，
    /// 杜绝旧实现 `as usize` 线性扫表的顺序错位风险（表序错乱会张冠李戴）。
    #[must_use]
    pub const fn text(self, lang: Lang) -> &'static str {
        match lang {
            Lang::Zh => self.zh(),
            Lang::En => self.en(),
        }
    }

    /// 中文文案表（穷尽 match，编译期保证无缺漏）。
    const fn zh(self) -> &'static str {
        match self {
            Self::StoppingHotspot => "[*] 正在关闭热点并释放射频资源...",
            Self::StoppedSuccess => "[OK] 热点已成功停止。",
            Self::StartingTethering => "[*] 正在校验能力并提交热点请求...",
            Self::StartedSuccess => "[OK] 热点射频参数已核对；广播可见性与联网需另行验证。",
            Self::RfConfigReady => "[OK] 射频参数配置已成功保存到系统底层。",
            Self::ColorOsRfReady => "    -> ColorOS 射频功率放大器与控制器已就绪",
            Self::Locked160MChannels => {
                "    -> 已通过 ACS 约束锁定 160MHz 连续信道集: [36, 40, 44, 48, 52, 56, 60, 64]"
            }
            Self::Locked80MChannels => "    -> 已通过 ACS 约束锁定 80MHz 信道集",
            Self::Wpa3ForcedOn6G => "    -> 6 GHz 频段强制启用 WPA3-SAE 安全认证",
            Self::AntiSleepLocked => "[OK] 已成功锁定防休眠常开与最大超时 (2147483647ms)。",
            Self::AntiSleepUnlocked => "[OK] 已恢复默认休眠与超时策略。",
            Self::WatchdogRunning => "[*] Wi-Fi 7 状态监控与防灭屏守护进程运行中...",
            Self::WatchdogExited => "[*] 守护进程已安全退出。",
            Self::UnknownCommand => "[!] 未知操作指令。",
            Self::OperationFailed => "[!] 操作执行失败: ",
            Self::StatusRunning => "运行中",
            Self::StatusStopped => "已停止",
        }
    }

    /// 英文文案表（穷尽 match，编译期保证无缺漏）。
    const fn en(self) -> &'static str {
        match self {
            Self::StoppingHotspot => "[*] Stopping hotspot and releasing RF resources...",
            Self::StoppedSuccess => "[OK] Hotspot stopped successfully.",
            Self::StartingTethering => "[*] Checking capabilities and submitting hotspot request...",
            Self::StartedSuccess => "[OK] Hotspot radio verified; broadcast visibility and connectivity require separate verification.",
            Self::RfConfigReady => "[OK] RF parameters saved to framework.",
            Self::ColorOsRfReady => "    -> ColorOS RF power amplifier and controller ready",
            Self::Locked160MChannels => {
                "    -> Locked 160MHz contiguous channel set via ACS: [36, 40, 44, 48, 52, 56, 60, 64]"
            }
            Self::Locked80MChannels => "    -> Locked 80MHz channel set via ACS",
            Self::Wpa3ForcedOn6G => "    -> 6 GHz band strictly requires WPA3-SAE security",
            Self::AntiSleepLocked => "[OK] Anti-sleep locks applied successfully (timeout=2147483647ms).",
            Self::AntiSleepUnlocked => "[OK] Restored default sleep and timeout policies.",
            Self::WatchdogRunning => "[*] Wi-Fi 7 status monitor and screen watchdog active...",
            Self::WatchdogExited => "[*] Watchdog exited safely.",
            Self::UnknownCommand => "[!] Unknown operation command.",
            Self::OperationFailed => "[!] Operation failed: ",
            Self::StatusRunning => "Running",
            Self::StatusStopped => "Stopped",
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn every_key_has_translations_in_both_languages() {
        let keys = [
            MsgKey::StoppingHotspot,
            MsgKey::StoppedSuccess,
            MsgKey::StartingTethering,
            MsgKey::StartedSuccess,
            MsgKey::RfConfigReady,
            MsgKey::ColorOsRfReady,
            MsgKey::Locked160MChannels,
            MsgKey::Locked80MChannels,
            MsgKey::Wpa3ForcedOn6G,
            MsgKey::AntiSleepLocked,
            MsgKey::AntiSleepUnlocked,
            MsgKey::WatchdogRunning,
            MsgKey::WatchdogExited,
            MsgKey::UnknownCommand,
            MsgKey::OperationFailed,
            MsgKey::StatusRunning,
            MsgKey::StatusStopped,
        ];

        for &key in &keys {
            let zh = key.text(Lang::Zh);
            let en = key.text(Lang::En);
            assert!(!zh.is_empty(), "Missing Chinese translation for {key:?}");
            assert!(!en.is_empty(), "Missing English translation for {key:?}");
            assert_ne!(zh, en, "Translations should differ between Zh and En for {key:?}");
        }
    }

    #[test]
    fn lang_parsing_and_detection() {
        assert_eq!("zh-CN".parse::<Lang>(), Ok(Lang::Zh));
        assert_eq!("en_US".parse::<Lang>(), Ok(Lang::En));
        assert!("fr".parse::<Lang>().is_err());
    }
}
