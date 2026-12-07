//! Hotspot shutdown and RF resource release use case (`StopHotspotUseCase`, Layer 3).
//! 中文：【第 3 层 · 编排层】停止热点并释放射频资源用例（`StopHotspotUseCase`）。

use crate::exec::PrivilegeExecutor;
use crate::orchestrator::apply::DEFAULT_BRIDGE_PATH;
use crate::orchestrator::bridge::{bridge_command, parse_control_response};
use crate::orchestrator::error::OrchestratorError;
use crate::orchestrator::payload::BridgeRequest;

/// Use case that stops the active Android hotspot via `binderbridge.dex`.
/// 中文：停止热点用例。
#[derive(Debug, Clone)]
pub struct StopHotspotUseCase {
    bridge_path: String,
}

impl Default for StopHotspotUseCase {
    fn default() -> Self {
        Self::new(DEFAULT_BRIDGE_PATH)
    }
}

impl StopHotspotUseCase {
    /// Constructs the use case with the absolute on-device path to `binderbridge.dex`.
    /// 中文：构造用例。`bridge_path` 为目标设备上 `binderbridge.dex` 的绝对路径。
    #[must_use]
    pub fn new(bridge_path: impl Into<String>) -> Self {
        Self {
            bridge_path: bridge_path.into(),
        }
    }

    /// Executes the hotspot stop flow and verifies the bridge response.
    /// 中文：执行停止热点流程。
    ///
    /// # Errors
    /// 当执行特权命令抛出 IO 错误时返回 [`OrchestratorError`]。
    pub fn execute(&self, executor: &dyn PrivilegeExecutor) -> Result<(), OrchestratorError> {
        let cmd = bridge_command(&self.bridge_path, &BridgeRequest::Stop)?;
        let out = executor.exec(&cmd)?;
        let _control = parse_control_response("stop", &out)?;
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::exec::Output;
    use crate::exec::mock::MockExecutor;

    #[test]
    fn stop_executes_stop_command() {
        let exec = MockExecutor::new().on(
            "app_process -Djava.class.path='/data/local/tmp/binderbridge.dex' /data/local/tmp com.btmy.wifi7hotspot.binderbridge.Main '{\"op\":\"stop\"}'",
            Output {
                status: 0,
                stdout: "[OK] Hotspot stopped\n".into(),
                stderr: String::new(),
            },
        );

        let use_case = StopHotspotUseCase::default();
        assert!(use_case.execute(&exec).is_ok());
    }
}
