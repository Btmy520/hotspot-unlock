//! Shared fail-closed execution for manually requested, read-only diagnostics.
//! 中文：面向手动触发的只读诊断命令的共享失败关闭（fail-closed）执行封装。

use crate::domain::capabilities::CheckStatus;
use crate::exec::{ExecError, Output, PrivilegeExecutor, shell_quote};

const COMMAND_TIMEOUT_SECONDS: u8 = 4;
const TIMEOUT_KILL_GRACE_SECONDS: u8 = 1;
pub(super) const MAX_OUTPUT_BYTES: usize = 65_536;

pub(super) struct BoundedExecutor<'a>(pub(super) &'a dyn PrivilegeExecutor);

impl PrivilegeExecutor for BoundedExecutor<'_> {
    fn exec(&self, command: &str) -> Result<Output, ExecError> {
        let command = format!(
            "timeout -k {TIMEOUT_KILL_GRACE_SECONDS} {COMMAND_TIMEOUT_SECONDS} sh -c {}",
            shell_quote(command)
        );
        let output = self.0.exec(&command)?;
        // Capture still uses the existing executor interface. Bound the data
        // admitted to parsers and reports; no raw response is ever serialized.
        if !output.stderr.trim().is_empty()
            || output.stdout.len() > MAX_OUTPUT_BYTES
            || output.stderr.len() > MAX_OUTPUT_BYTES
        {
            return Err(ExecError::NonZeroExit {
                code: output.status,
                stderr: "diagnostic command emitted stderr or response exceeded size limit".into(),
            });
        }
        Ok(output)
    }

    fn name(&self) -> &'static str {
        "bounded-capability-query"
    }
}

pub(super) fn read_output(executor: &dyn PrivilegeExecutor, command: &str) -> Result<String, CheckStatus> {
    executor
        .exec_checked(command)
        .map(|output| output.stdout)
        .map_err(|_| CheckStatus::CommandFailed)
}

pub(super) fn query_uid(executor: &dyn PrivilegeExecutor) -> Result<u32, CheckStatus> {
    let text = read_output(executor, "id -u")?;
    let text = text.trim();
    if text.is_empty() || !text.bytes().all(|byte| byte.is_ascii_digit()) {
        return Err(CheckStatus::InvalidResponse);
    }
    text.parse().map_err(|_| CheckStatus::InvalidResponse)
}
