//! 手机端本进程直接执行器。

use std::process::Command;

use super::{ExecError, Output, PrivilegeExecutor};

/// POSIX shell 路径候选（Android 为 `/system/bin/sh`，桌面 Linux 为 `/bin/sh`；
/// 供宿主机单测与手机端运行共用同一套代码）。
const SH_CANDIDATES: &[&str] = &["/system/bin/sh", "/bin/sh"];

/// 解析当前环境可用的 shell 路径。
fn resolve_sh() -> &'static str {
    SH_CANDIDATES
        .iter()
        .copied()
        .find(|p| std::path::Path::new(p).exists())
        .unwrap_or("sh")
}

/// 手机端执行器：经系统 `sh -c` 直接执行命令。
///
/// 运行前提：本进程已被 Shizuku（UID 2000）或 adb shell 拉起，
/// 天然继承其特权上下文，无需额外提权。
///
/// ```
/// use wifi7core::exec::{PrivilegeExecutor, ShellExecutor};
/// let out = ShellExecutor.exec("echo wifi7").expect("spawn sh");
/// assert!(out.success());
/// ```
#[derive(Debug, Clone, Copy, Default)]
pub struct ShellExecutor;

impl PrivilegeExecutor for ShellExecutor {
    fn exec(&self, cmd: &str) -> Result<Output, ExecError> {
        let raw = Command::new(resolve_sh()).arg("-c").arg(cmd).output()?;
        Ok(Output::from(raw))
    }

    fn name(&self) -> &'static str {
        "shell(on-device)"
    }
}
