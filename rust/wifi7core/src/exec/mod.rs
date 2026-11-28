//! # Privilege Infrastructure (Layer 4)
//!
//! Implements the `IPrivilegeExecutor` abstraction: all privileged operations (ADB UID 2000)
//! flow through this layer so upper layers never invoke process APIs directly.
//! 中文：【蓝图第 4 层】特权执行适配层（Privilege Infrastructure）：所有特权操作一律经本层 trait
//! 发出，上层（编排层 / 厂商层）不直接触碰进程 API。
//!
//! ## 实现矩阵
//!
//! | 实现 | 运行位置 | 用途 |
//! |---|---|---|
//! | [`ShellExecutor`] | 手机端（本进程内） | Shizuku / adb shell 拉起后继承特权上下文 |
//! | [`AdbExecutor`] | PC 桌面端 | 经 `adb shell` 远程驱动手机（替代旧 `windows/*.bat` 脚本族） |
//!
//! ## 并发模型决策（ADR-002）
//!
//! 引擎流水线为严格顺序执行，无并发需求；全层使用阻塞式
//! [`std::process::Command`]，避免引入 tokio 等异步运行时（体积 +700KB，
//! 违背文档"零运行时、二进制 ≤800KB"的核心指标）。

pub(crate) mod hostapd_control;

mod adb;
pub(crate) mod netlink;
mod shell;
pub(crate) mod wiphy;

#[cfg(test)]
pub(crate) mod mock;

pub use adb::AdbExecutor;
pub use shell::ShellExecutor;

/// Captured result of a single command execution.
/// 中文：一次命令执行的完整捕获结果。
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct Output {
    /// Process exit code; `-1` when terminated by a signal without an exit status.
    /// 中文：退出码；`-1` 表示进程被信号终止等无退出码情形。
    pub status: i32,
    /// Captured standard output (lossy UTF-8 conversion).
    /// 中文：标准输出（UTF-8 有损转换，Android 侧天然 UTF-8 无损）。
    pub stdout: String,
    /// Captured standard error (lossy UTF-8 conversion).
    /// 中文：标准错误（UTF-8 有损转换）。
    pub stderr: String,
}

impl Output {
    /// Returns whether the process exited with status code `0`.
    /// 中文：退出码是否为 0。
    #[must_use]
    pub const fn success(&self) -> bool {
        self.status == 0
    }

    /// Returns a line iterator over `stdout` for status parsers.
    /// 中文：`stdout` 逐行迭代器（供 status 解析器消费）。
    pub fn stdout_lines(&self) -> std::str::Lines<'_> {
        self.stdout.lines()
    }
}

impl From<std::process::Output> for Output {
    fn from(raw: std::process::Output) -> Self {
        Self {
            status: raw.status.code().unwrap_or(-1),
            stdout: String::from_utf8_lossy(&raw.stdout).into_owned(),
            stderr: String::from_utf8_lossy(&raw.stderr).into_owned(),
        }
    }
}

/// Typed error domain for the privilege execution layer.
/// 中文：执行层错误域。
#[derive(Debug, thiserror::Error)]
pub enum ExecError {
    /// Failed to spawn the subprocess (e.g. `sh` or `adb` missing on host).
    /// 中文：进程启动失败（如宿主环境不存在 `sh` / `adb`）。
    #[error("failed to spawn process: {0}")]
    Spawn(#[from] std::io::Error),

    /// Command exited with a non-zero status (raised by [`PrivilegeExecutor::exec_checked`]).
    /// 中文：命令退出码非零（仅 [`PrivilegeExecutor::exec_checked`] 抛出）。
    #[error("command exited with code {code}: {stderr}")]
    NonZeroExit {
        /// Non-zero exit code returned by the command.
        /// 中文：退出码。
        code: i32,
        /// Trimmed standard error captured from the command.
        /// 中文：标准错误内容（已裁剪首尾空白）。
        stderr: String,
    },
}

/// Trait abstracting privileged shell and local IPC command execution.
/// 中文：特权命令执行器抽象。
///
/// # 实现契约（PR 新增实现前必读）
///
/// - [`exec`](Self::exec) **不因退出码非零而报错**——退出码语义由调用方
///   按业务判定（如 `grep` 未命中返回 1 是正常结果）；仅在进程无法启动
///   或 IO 失败时返回 [`ExecError::Spawn`]。
/// - 实现必须是 `Send + Sync`（看门狗等后台任务将跨线程共享执行器）。
pub trait PrivilegeExecutor: Send + Sync {
    /// Executes a shell command and captures its output without checking the exit code.
    /// 中文：执行 shell 命令并捕获全部输出（不校验退出码）。
    ///
    /// # Errors
    /// 进程启动失败或 IO 错误时返回 [`ExecError::Spawn`]。
    fn exec(&self, cmd: &str) -> Result<Output, ExecError>;

    /// Send one Unix datagram without binding a reply socket.
    /// A successful send is transport acceptance, not confirmation of radio state.
    /// 中文：发送单个无回包 Unix 数据报；发送成功仅表示传输受理，不代表射频状态确认。
    ///
    /// # Errors
    /// Returns an unsupported error unless the executor implements local IPC.
    fn send_datagram(&self, _path: &str, _message: &[u8]) -> Result<(), ExecError> {
        Err(std::io::Error::new(std::io::ErrorKind::Unsupported, "local Unix IPC unavailable").into())
    }

    /// Returns a static identifier for this executor used in logs and diagnostics.
    /// 中文：执行器标识（日志与诊断输出用）。
    fn name(&self) -> &'static str;

    /// Executes a shell command and requires exit code `0`.
    /// 中文：执行命令并要求退出码为 0。
    ///
    /// # Errors
    /// 进程启动失败返回 [`ExecError::Spawn`]；
    /// 退出码非零返回 [`ExecError::NonZeroExit`]（附 stderr 摘要）。
    fn exec_checked(&self, cmd: &str) -> Result<Output, ExecError> {
        let out = self.exec(cmd)?;
        if out.success() {
            Ok(out)
        } else {
            Err(ExecError::NonZeroExit {
                code: out.status,
                stderr: out.stderr.trim().to_string(),
            })
        }
    }

    /// Executes a shell command on a best-effort basis, ignoring errors.
    /// 中文：Best-effort 执行：忽略一切失败。
    ///
    /// 语义对齐旧代码的 `try { ... } catch (Throwable ignored) {}`，
    /// 仅用于"锦上添花"型操作（如厂商射频解锁 `settings put`）。
    /// 仅进程无法启动时返回 `None`；退出码非零仍返回 `Some`。
    fn exec_quiet(&self, cmd: &str) -> Option<Output> {
        self.exec(cmd).ok()
    }
}

/// Escapes an argument using POSIX single quotes for safe shell interpolation.
/// 中文：POSIX shell 单引号安全转义。
///
/// 用于把 JSON 负载等含特殊字符的参数安全嵌入命令行（T6 Binder 桥使用）：
///
/// ```
/// use wifi7core::exec::shell_quote;
/// assert_eq!(shell_quote("abc"), "'abc'");
/// assert_eq!(shell_quote("a'b"), "'a'\\''b'");
/// ```
#[must_use]
pub fn shell_quote(arg: &str) -> String {
    format!("'{}'", arg.replace('\'', r"'\''"))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn shell_quote_wraps_and_escapes() {
        assert_eq!(shell_quote("plain"), "'plain'");
        assert_eq!(shell_quote(""), "''");
        assert_eq!(shell_quote("it's"), r"'it'\''s'");
        assert_eq!(shell_quote(r#"{"op":"apply"}"#), r#"'{"op":"apply"}'"#);
    }

    #[test]
    fn output_success_semantics() {
        assert!(Output::default().success());
        assert!(
            !Output {
                status: 1,
                ..Output::default()
            }
            .success()
        );
        assert!(
            !Output {
                status: -1,
                ..Output::default()
            }
            .success()
        );
    }

    #[test]
    fn shell_executor_runs_on_host() {
        let exec = ShellExecutor;
        let out = exec.exec("echo hello").expect("echo must spawn");
        assert!(out.success());
        assert_eq!(out.stdout.trim(), "hello");
    }

    #[test]
    fn exec_checked_maps_nonzero_to_typed_error() {
        let exec = ShellExecutor;
        let err = exec
            .exec_checked("echo oops >&2; exit 3")
            .expect_err("exit 3 must error");
        assert!(matches!(
            err,
            ExecError::NonZeroExit { code: 3, ref stderr } if stderr == "oops"
        ));
    }

    #[test]
    fn exec_quiet_ignores_exit_code_but_not_spawn_failure() {
        let exec = ShellExecutor;
        // 退出码 1 → 仍返回 Some（对齐旧 catch-ignore 语义）
        assert!(exec.exec_quiet("exit 1").is_some());
    }
}
