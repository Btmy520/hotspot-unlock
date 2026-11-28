//! Local Root-gated checkpoint storage and a separate read-only native probe.
//! 中文：本地 Root 门控的配置检查点存储编排，附带独立的只读原生控制探针。

use serde::Serialize;

use super::bridge::bridge_command;
use super::diagnostics::BoundedExecutor;
use super::payload::BridgeRequest;
use crate::domain::mlo_checkpoint::{
    CheckpointOperation, CheckpointResponse, CheckpointStatus, decode_checkpoint_response,
};
use crate::exec::PrivilegeExecutor;
use crate::vendor::oplus_mlo_control::{ControlStatus, probe_global_control};

/// Checkpoint result plus independent native-control liveness, never activation.
/// 中文：配置检查点操作结果与独立原生控制通道存活状态，不代表 MLO 激活能力。
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct MloCheckpointReport {
    /// Strict, sanitized bridge result or a locally produced gate failure.
    /// 中文：经严格校验与脱敏的桥接响应，或本地门控拦截结果。
    #[serde(flatten)]
    pub response: CheckpointResponse,
    /// PING/PONG observation, only collected for a locally authorized status call.
    /// 中文：PING/PONG 存活观测，仅在本地授权的 `status` 查询中采集。
    pub control_status: ControlStatus,
    /// Always false: saving a snapshot does not implement restoration.
    /// 中文：恒为 `false`：保存快照并不实现自动恢复。
    pub restore_supported: bool,
    /// Always false: none of these operations creates an AP MLO link.
    /// 中文：恒为 `false`：这些操作均不会创建任何 AP MLO 链路。
    pub activation_supported: bool,
}

/// Save, inspect, compare or discard a Root-private configuration checkpoint.
/// 中文：保存、查询、比对或丢弃 Root 私有热点配置检查点。
///
/// Effective UID is read locally before any bridge or control-socket access.
/// Remote executors are rejected because a local socket must never be combined
/// with another device's Binder/configuration state. Calls are not retried after
/// uncertain transport failures; users can inspect status without overwriting.
#[must_use]
pub fn execute_mlo_checkpoint(
    operation: CheckpointOperation,
    bridge_path: &str,
    executor: &dyn PrivilegeExecutor,
    local_execution: bool,
) -> MloCheckpointReport {
    // SAFETY: geteuid accepts no arguments and does not mutate process state.
    let uid = unsafe { libc::geteuid() };
    execute_with_io(
        operation,
        local_execution,
        uid,
        || call_bridge(operation, uid, bridge_path, executor),
        probe_global_control,
    )
}

fn execute_with_io(
    operation: CheckpointOperation,
    local_execution: bool,
    uid: u32,
    bridge: impl FnOnce() -> CheckpointResponse,
    probe: impl FnOnce() -> ControlStatus,
) -> MloCheckpointReport {
    let mut report = MloCheckpointReport {
        response: CheckpointResponse::empty(operation, uid, CheckpointStatus::LocalExecutionRequired),
        control_status: ControlStatus::NotChecked,
        restore_supported: false,
        activation_supported: false,
    };
    if !local_execution {
        return report;
    }
    if uid != 0 {
        report.response.status = CheckpointStatus::RootRequired;
        return report;
    }
    report.response = bridge();
    if operation == CheckpointOperation::Status {
        report.control_status = probe();
    }
    report
}

fn call_bridge(
    operation: CheckpointOperation,
    uid: u32,
    bridge_path: &str,
    executor: &dyn PrivilegeExecutor,
) -> CheckpointResponse {
    let failure = |status| CheckpointResponse::empty(operation, uid, status);
    let Ok(command) = bridge_command(bridge_path, &BridgeRequest::MloCheckpoint { operation }) else {
        return failure(CheckpointStatus::InvalidRequest);
    };
    let Ok(output) = BoundedExecutor(executor).exec(&command) else {
        return failure(CheckpointStatus::IoError);
    };
    if !output.success() {
        return failure(CheckpointStatus::IoError);
    }
    decode_checkpoint_response(&output.stdout, operation, uid).unwrap_or_else(failure)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::exec::{Output, mock::MockExecutor};

    const CREATED: &str = r#"{"schema_version":1,"operation":"create","executor_uid":0,"status":"created","configuration_match":true,"parcel_bytes":1024}"#;

    fn no_bridge() -> CheckpointResponse {
        panic!("a gate must reject before bridge I/O")
    }
    fn no_probe() -> ControlStatus {
        panic!("this operation must not access a control socket")
    }

    #[test]
    fn actual_identity_and_local_gate_precede_every_kind_of_io() {
        for operation in [
            CheckpointOperation::Create,
            CheckpointOperation::Status,
            CheckpointOperation::Check,
            CheckpointOperation::Discard,
        ] {
            for uid in [0, 1000, 2000, u32::MAX] {
                let remote = execute_with_io(operation, false, uid, no_bridge, no_probe);
                assert_eq!(remote.response.status, CheckpointStatus::LocalExecutionRequired);
                assert_eq!(remote.response.executor_uid, uid);
                assert_eq!(remote.control_status, ControlStatus::NotChecked);
                if uid != 0 {
                    let nonroot = execute_with_io(operation, true, uid, no_bridge, no_probe);
                    assert_eq!(nonroot.response.status, CheckpointStatus::RootRequired);
                    assert_eq!(nonroot.control_status, ControlStatus::NotChecked);
                }
            }
        }
    }

    #[test]
    fn only_status_reads_the_native_control_path_and_pong_never_claims_activation() {
        for operation in [
            CheckpointOperation::Create,
            CheckpointOperation::Check,
            CheckpointOperation::Discard,
        ] {
            let report = execute_with_io(
                operation,
                true,
                0,
                || CheckpointResponse::empty(operation, 0, CheckpointStatus::IoError),
                no_probe,
            );
            assert_eq!(report.control_status, ControlStatus::NotChecked);
        }
        let report = execute_with_io(
            CheckpointOperation::Status,
            true,
            0,
            || CheckpointResponse::empty(CheckpointOperation::Status, 0, CheckpointStatus::Absent),
            || ControlStatus::Responsive,
        );
        assert_eq!(report.control_status, ControlStatus::Responsive);
        assert!(!report.restore_supported && !report.activation_supported);
        let wire = serde_json::to_value(report).expect("report");
        assert_eq!(wire.as_object().expect("flat object").len(), 9);
        assert_eq!(wire["configuration_match"], serde_json::Value::Null);
        assert_eq!(wire["parcel_bytes"], serde_json::Value::Null);
    }

    #[test]
    fn bridge_requests_only_checkpoint_operation_and_never_retries() {
        let executor = MockExecutor::new().on_ok("timeout ", CREATED);
        let response = call_bridge(CheckpointOperation::Create, 0, "/test.dex", &executor);
        assert_eq!(response.status, CheckpointStatus::Created);
        let commands = executor.commands();
        assert_eq!(commands.len(), 1);
        let request = BridgeRequest::MloCheckpoint {
            operation: CheckpointOperation::Create,
        };
        assert_eq!(
            serde_json::to_string(&request).expect("request"),
            r#"{"op":"mlo_checkpoint","operation":"create"}"#
        );
    }

    #[test]
    fn shared_app_fixtures_match_flat_rust_serialization_and_bridge_rules() {
        for line in include_str!("../../tests/fixtures/mlo-checkpoint-reports.jsonl").lines() {
            let expected: serde_json::Value = serde_json::from_str(line).expect("fixture");
            let mut fields = expected.as_object().expect("flat object").clone();
            let control_status = serde_json::from_value(fields.remove("control_status").expect("control"))
                .expect("known control status");
            assert_eq!(
                fields.remove("restore_supported"),
                Some(serde_json::Value::Bool(false))
            );
            assert_eq!(
                fields.remove("activation_supported"),
                Some(serde_json::Value::Bool(false))
            );
            let bridge_json = serde_json::to_string(&fields).expect("bridge fields");
            let response: CheckpointResponse =
                serde_json::from_str(&bridge_json).expect("strict bridge shape");
            if !matches!(
                response.status,
                CheckpointStatus::LocalExecutionRequired | CheckpointStatus::InvalidResponse
            ) {
                assert_eq!(
                    decode_checkpoint_response(
                        &bridge_json,
                        response.operation.unwrap_or(CheckpointOperation::Create),
                        response.executor_uid
                    ),
                    Ok(response.clone())
                );
            }
            let report = MloCheckpointReport {
                response,
                control_status,
                restore_supported: false,
                activation_supported: false,
            };
            assert_eq!(serde_json::to_value(report).expect("report"), expected);
        }
    }

    #[test]
    fn transport_and_response_failures_stay_redacted() {
        for (output, expected) in [
            (
                Output {
                    status: 1,
                    stdout: CREATED.into(),
                    stderr: String::new(),
                },
                CheckpointStatus::IoError,
            ),
            (
                Output {
                    status: 0,
                    stdout: CREATED.into(),
                    stderr: "password-sensitive-exception".into(),
                },
                CheckpointStatus::IoError,
            ),
            (
                Output {
                    status: 0,
                    stdout: "password-sensitive-invalid-json".into(),
                    stderr: String::new(),
                },
                CheckpointStatus::InvalidResponse,
            ),
            (
                Output {
                    status: 0,
                    stdout: CREATED.replace("\"executor_uid\":0", "\"executor_uid\":2000"),
                    stderr: String::new(),
                },
                CheckpointStatus::InvalidResponse,
            ),
        ] {
            let executor = MockExecutor::new().on("timeout ", output);
            let response = call_bridge(CheckpointOperation::Create, 0, "/test.dex", &executor);
            assert_eq!(response.status, expected);
            assert!(
                !serde_json::to_string(&response)
                    .expect("failure")
                    .contains("password")
            );
            assert_eq!(executor.commands().len(), 1);
        }
    }
}
