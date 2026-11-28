//! PHY120 `hostapd` control-path liveness. No radio or daemon lifecycle changes.
//! 中文：PHY120 `hostapd` 控制通道存活探测，不修改射频状态或守护进程生命周期。

use std::path::Path;
use std::time::Duration;

use serde::{Deserialize, Serialize};

use crate::exec::hostapd_control::{self, PingError};

const GLOBAL_CONTROL: &str = "/data/vendor/wifi/hostapd/global";

/// Result of a read-only control-path probe; responsive does not mean MLO works.
/// 中文：只读控制通道探测结果；`Responsive` 仅表示接口存活，不代表 MLO 可用。
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum ControlStatus {
    /// The local Root prerequisites have not permitted a probe.
    /// 中文：未满足本地 Root 前置条件，未执行探测。
    #[default]
    NotChecked,
    /// A connected endpoint returned the exact `hostapd` PONG response.
    /// 中文：已连接的控制套接字返回了精确的 `hostapd` PONG 响应。
    Responsive,
    /// The expected socket is absent, stale, or not a direct socket entry.
    /// 中文：预期套接字不存在、已失效或并非直接套接字文件。
    Unavailable,
    /// No protocol reply was received within 500 milliseconds.
    /// 中文：在 500 毫秒内未收到协议回复。
    TimedOut,
    /// A reply arrived but did not match the PONG protocol.
    /// 中文：收到了回复但不符合 PONG 协议格式。
    InvalidResponse,
    /// Another filesystem or IPC error prevented the probe.
    /// 中文：其他文件系统或 IPC 错误导致探测失败。
    IoError,
}

/// Probe only the fixed global endpoint from the audited PHY120 init service.
/// 中文：仅探测经审计的 PHY120 初始化服务对应的固定全局控制端点。
///
/// The caller must first verify local UID 0. The fixed path alone does not identify
/// the firmware or prove compatibility with a future control backend.
/// This sends only PING. It neither starts `hostapd` nor enables any AP or link.
#[must_use]
pub fn probe_global_control() -> ControlStatus {
    match hostapd_control::ping(Path::new(GLOBAL_CONTROL), Duration::from_millis(500)) {
        Ok(()) => ControlStatus::Responsive,
        Err(PingError::Unavailable) => ControlStatus::Unavailable,
        Err(PingError::TimedOut) => ControlStatus::TimedOut,
        Err(PingError::InvalidResponse) => ControlStatus::InvalidResponse,
        Err(PingError::Io) => ControlStatus::IoError,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn control_status_protocol_has_stable_snake_case_values() {
        for (status, wire) in [
            (ControlStatus::NotChecked, "not_checked"),
            (ControlStatus::Responsive, "responsive"),
            (ControlStatus::Unavailable, "unavailable"),
            (ControlStatus::TimedOut, "timed_out"),
            (ControlStatus::InvalidResponse, "invalid_response"),
            (ControlStatus::IoError, "io_error"),
        ] {
            let json = serde_json::to_string(&status).expect("serialize status");
            assert_eq!(json, format!("\"{wire}\""));
            assert_eq!(
                serde_json::from_str::<ControlStatus>(&json).expect("deserialize status"),
                status
            );
        }
    }
}
