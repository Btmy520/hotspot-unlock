//! Test-only mock executor supporting command recording and prefix-based replay.
//! 中文：测试专用模拟执行器：命令录放（record & replay）。
//!
//! 仅 `cargo test` 时编译（`#[cfg(test)]`，见 `exec/mod.rs`）。
//! 编排层 / 厂商层单测借此断言"发出的命令序列与内容"，无需真实设备。

use std::sync::Mutex;

use super::{ExecError, Output, PrivilegeExecutor};

/// Mock executor that returns preset outputs by command prefix and logs every invocation.
/// 中文：模拟执行器：按命令**前缀匹配**返回预设输出，并记录全部命令日志。
///
/// # 匹配语义
/// - 注册顺序即匹配优先级，**首个前缀命中生效**；
/// - 无任何命中时返回退出码 `127`（模拟 shell 的 "command not found"），
///   使未预设的命令在测试中显式暴露而非静默成功。
pub struct MockExecutor {
    responses: Vec<(String, Output)>,
    /// 已执行命令的完整日志（供断言命令序列与内容）
    log: Mutex<Vec<String>>,
}

impl Default for MockExecutor {
    fn default() -> Self {
        Self::new()
    }
}

impl MockExecutor {
    /// Creates an empty mock executor with no preset command responses.
    /// 中文：构造空模拟器（无任何预设响应）。
    #[must_use]
    pub fn new() -> Self {
        Self {
            responses: Vec::new(),
            log: Mutex::new(Vec::new()),
        }
    }

    /// Registers a preset `output` for commands starting with `prefix` (builder pattern).
    /// 中文：注册一条响应：命令以 `prefix` 开头时返回 `output`（建造者风格）。
    #[must_use]
    pub fn on(mut self, prefix: &str, output: Output) -> Self {
        self.responses.push((prefix.to_string(), output));
        self
    }

    /// Convenience helper registering an exit-code `0` response with the given `stdout`.
    /// 中文：快捷注册"退出码 0 + 指定 stdout"的成功响应。
    #[must_use]
    pub fn on_ok(self, prefix: &str, stdout: &str) -> Self {
        self.on(
            prefix,
            Output {
                status: 0,
                stdout: stdout.to_string(),
                stderr: String::new(),
            },
        )
    }

    /// Returns a snapshot of all recorded commands executed so far.
    /// 中文：已记录命令日志的快照。
    pub fn commands(&self) -> Vec<String> {
        self.log.lock().map(|g| g.clone()).unwrap_or_default()
    }
}

impl PrivilegeExecutor for MockExecutor {
    fn exec(&self, cmd: &str) -> Result<Output, ExecError> {
        if let Ok(mut log) = self.log.lock() {
            log.push(cmd.to_string());
        }
        let out = self
            .responses
            .iter()
            .find(|(prefix, _)| cmd.starts_with(prefix.as_str()))
            .map_or_else(
                || Output {
                    status: 127,
                    stdout: String::new(),
                    stderr: format!("mock: no response registered for `{cmd}`"),
                },
                |(_, out)| out.clone(),
            );
        Ok(out)
    }

    fn send_datagram(&self, path: &str, message: &[u8]) -> Result<(), ExecError> {
        self.exec_checked(&format!("unix-dgram {path} {}", String::from_utf8_lossy(message)))?;
        Ok(())
    }

    fn name(&self) -> &'static str {
        "mock(test)"
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn records_and_replays_by_prefix() {
        let exec = MockExecutor::new()
            .on_ok("settings put", "")
            .on_ok("dumpsys wifi", "SoftApInfo{...}");

        assert!(exec.exec("settings put secure k 1").expect("mock").success());
        let out = exec.exec("dumpsys wifi | grep x").expect("mock");
        assert_eq!(out.stdout, "SoftApInfo{...}");

        assert_eq!(
            exec.commands(),
            vec!["settings put secure k 1", "dumpsys wifi | grep x"]
        );
    }

    #[test]
    fn first_registered_prefix_wins() {
        let exec = MockExecutor::new()
            .on_ok("dumpsys", "generic")
            .on_ok("dumpsys wifi", "specific");
        // "dumpsys" 先注册，优先命中（注册顺序即优先级）
        assert_eq!(exec.exec("dumpsys wifi").expect("mock").stdout, "generic");
    }

    #[test]
    fn unmatched_command_returns_127() {
        let exec = MockExecutor::new();
        let out = exec.exec("rm -rf /").expect("mock");
        assert_eq!(out.status, 127);
        assert!(out.stderr.contains("no response registered"));
    }
}
