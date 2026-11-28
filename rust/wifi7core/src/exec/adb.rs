//! Desktop remote executor that drives the Android device over `adb shell`.
//! 中文：PC 桌面端执行器：经 `adb shell` 远程驱动手机。

use std::process::Command;

use super::{ExecError, Output, PrivilegeExecutor};

/// Desktop ADB executor for controlling an Android device remotely via `adb shell`.
/// 中文：PC 端 ADB 执行器。
///
/// 用途：同一套 `wifi7core` 源码交叉编译为 Windows/Linux 桌面 CLI 后，
/// 经 USB 或无线 ADB（`手机IP:5555`）驱动手机端操作，
/// 替代旧 `windows/*.bat` 脚本族——兑现 `REWRITE_ANALYSIS` 方案 C
/// "一套代码跨端复用"的核心优势。
#[derive(Debug, Clone, Default)]
pub struct AdbExecutor {
    /// 目标设备序列号；`None` = 使用默认唯一连接设备
    serial: Option<String>,
}

impl AdbExecutor {
    /// Creates an ADB executor targeting an optional `adb -s` device `serial`.
    /// 中文：构造执行器。`serial` 为多设备场景下的 `adb -s` 目标。
    #[must_use]
    pub fn new(serial: Option<String>) -> Self {
        Self { serial }
    }

    /// 组装 adb 参数向量（纯函数，便于脱离真机单测）。
    fn argv(&self, cmd: &str) -> Vec<String> {
        let mut argv = vec!["adb".to_string()];
        if let Some(serial) = &self.serial {
            argv.push("-s".to_string());
            argv.push(serial.clone());
        }
        argv.push("shell".to_string());
        argv.push(cmd.to_string());
        argv
    }
}

impl PrivilegeExecutor for AdbExecutor {
    fn exec(&self, cmd: &str) -> Result<Output, ExecError> {
        let argv = self.argv(cmd);
        let raw = Command::new(&argv[0]).args(&argv[1..]).output()?;
        Ok(Output::from(raw))
    }

    fn name(&self) -> &'static str {
        "adb(pc-remote)"
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn argv_without_serial_uses_default_device() {
        let exec = AdbExecutor::new(None);
        assert_eq!(exec.argv("id"), vec!["adb", "shell", "id"]);
    }

    #[test]
    fn argv_with_serial_inserts_selector() {
        let exec = AdbExecutor::new(Some("DEVICE01".to_string()));
        assert_eq!(exec.argv("id"), vec!["adb", "-s", "DEVICE01", "shell", "id"]);
    }
}
