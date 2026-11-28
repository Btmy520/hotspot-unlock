//! Root-local guarded saved-configuration transactions; no automatic retries.
//! 中文：本地 Root 门控的已保存配置事务编排，不执行任何自动重试。

use super::bridge::bridge_command;
use super::diagnostics::BoundedExecutor;
use super::payload::BridgeRequest;
use crate::domain::config_transaction::{
    TransactionOperation, TransactionReport, TransactionRequest, TransactionStatus, decode_transaction_report,
};
use crate::exec::PrivilegeExecutor;

/// Execute exactly one transaction request after actual local UID and shape checks.
/// 中文：在校验本地实际 UID 与请求结构后执行单次配置事务请求，不自动重试。
///
/// A failed transport may have interrupted a setter or journal commit. It is
/// never retried; the user must inspect durable status before any further action.
#[must_use]
pub fn execute_config_transaction(
    request: &TransactionRequest,
    bridge_path: &str,
    executor: &dyn PrivilegeExecutor,
    local_execution: bool,
) -> TransactionReport {
    // SAFETY: geteuid accepts no arguments and does not mutate process state.
    let uid = unsafe { libc::geteuid() };
    execute_with_io(request, local_execution, uid, || {
        call_bridge(request, uid, bridge_path, executor)
    })
}

fn execute_with_io(
    request: &TransactionRequest,
    local_execution: bool,
    uid: u32,
    call: impl FnOnce() -> TransactionReport,
) -> TransactionReport {
    let status = if !local_execution {
        Some(TransactionStatus::LocalExecutionRequired)
    } else if uid != 0 {
        Some(TransactionStatus::RootRequired)
    } else if !request.is_valid() {
        Some(TransactionStatus::InvalidRequest)
    } else {
        None
    };
    status.map_or_else(call, |status| {
        TransactionReport::empty(request.operation, uid, status)
    })
}

fn call_bridge(
    request: &TransactionRequest,
    uid: u32,
    bridge_path: &str,
    executor: &dyn PrivilegeExecutor,
) -> TransactionReport {
    let failure = |status| {
        let mut report = TransactionReport::empty(request.operation, uid, status);
        if matches!(
            request.operation,
            TransactionOperation::Apply | TransactionOperation::Restore
        ) && matches!(
            status,
            TransactionStatus::IoError | TransactionStatus::InvalidResponse
        ) {
            report.write_attempted = None;
        }
        report
    };
    let payload = BridgeRequest::ConfigTransaction {
        operation: request.operation,
        auto_shutdown: request.auto_shutdown,
        transaction_id: request.transaction_id.clone(),
    };
    let Ok(command) = bridge_command(bridge_path, &payload) else {
        return failure(TransactionStatus::InvalidRequest);
    };
    let Ok(output) = BoundedExecutor(executor).exec(&command) else {
        return failure(TransactionStatus::IoError);
    };
    if !output.success() {
        return failure(TransactionStatus::IoError);
    }
    decode_transaction_report(&output.stdout, request, uid).unwrap_or_else(failure)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::domain::config_transaction::{AutoShutdown, TransactionOperation};
    use crate::exec::{Output, mock::MockExecutor};

    const ID: &str = "12345678-1234-5678-9abc-123456789abc";

    fn request(operation: TransactionOperation) -> TransactionRequest {
        TransactionRequest {
            operation,
            auto_shutdown: (operation == TransactionOperation::Prepare).then_some(AutoShutdown::Keep),
            transaction_id: matches!(
                operation,
                TransactionOperation::Apply | TransactionOperation::Restore | TransactionOperation::Discard
            )
            .then(|| ID.parse().expect("ID")),
        }
    }

    fn no_io() -> TransactionReport {
        panic!("identity or shape gate must reject before all I/O")
    }

    #[test]
    fn actual_root_and_local_gates_precede_every_storage_or_framework_call() {
        for operation in [
            TransactionOperation::Prepare,
            TransactionOperation::Status,
            TransactionOperation::Apply,
            TransactionOperation::Restore,
            TransactionOperation::Discard,
        ] {
            let selected = request(operation);
            for uid in [0, 1000, 2000, u32::MAX] {
                let remote = execute_with_io(&selected, false, uid, no_io);
                assert_eq!(remote.status, TransactionStatus::LocalExecutionRequired);
                assert_eq!(remote.executor_uid, uid);
                assert_eq!(remote.write_attempted, Some(false));
                assert!(remote.transaction_id.is_none());
                if uid != 0 {
                    let nonroot = execute_with_io(&selected, true, uid, no_io);
                    assert_eq!(nonroot.status, TransactionStatus::RootRequired);
                    assert_eq!(nonroot.write_attempted, Some(false));
                }
            }
            let mut malformed = selected;
            malformed.auto_shutdown = if malformed.auto_shutdown.is_none() {
                Some(AutoShutdown::Keep)
            } else {
                None
            };
            let invalid = execute_with_io(&malformed, true, 0, no_io);
            assert_eq!(invalid.status, TransactionStatus::InvalidRequest);
            assert_eq!(invalid.write_attempted, Some(false));
        }
    }

    #[test]
    fn minimal_wire_requests_have_only_operation_specific_fields() {
        for (operation, wire) in [
            (
                TransactionOperation::Prepare,
                r#"{"op":"config_transaction","operation":"prepare","auto_shutdown":"keep"}"#,
            ),
            (
                TransactionOperation::Status,
                r#"{"op":"config_transaction","operation":"status"}"#,
            ),
            (
                TransactionOperation::Apply,
                r#"{"op":"config_transaction","operation":"apply","transaction_id":"12345678-1234-5678-9abc-123456789abc"}"#,
            ),
            (
                TransactionOperation::Restore,
                r#"{"op":"config_transaction","operation":"restore","transaction_id":"12345678-1234-5678-9abc-123456789abc"}"#,
            ),
            (
                TransactionOperation::Discard,
                r#"{"op":"config_transaction","operation":"discard","transaction_id":"12345678-1234-5678-9abc-123456789abc"}"#,
            ),
        ] {
            let selected = request(operation);
            let payload = BridgeRequest::ConfigTransaction {
                operation,
                auto_shutdown: selected.auto_shutdown,
                transaction_id: selected.transaction_id,
            };
            assert_eq!(serde_json::to_string(&payload).expect("wire"), wire);
        }
    }

    #[test]
    fn lost_or_untrusted_write_reply_reports_unknown_attempt_and_never_retries() {
        for operation in [
            TransactionOperation::Prepare,
            TransactionOperation::Status,
            TransactionOperation::Apply,
            TransactionOperation::Restore,
            TransactionOperation::Discard,
        ] {
            let selected = request(operation);
            for (output, status) in [
                (
                    Output {
                        status: 124,
                        stdout: String::new(),
                        stderr: String::new(),
                    },
                    TransactionStatus::IoError,
                ),
                (
                    Output {
                        status: 0,
                        stdout: "sensitive-not-json".into(),
                        stderr: String::new(),
                    },
                    TransactionStatus::InvalidResponse,
                ),
                (
                    Output {
                        status: 0,
                        stdout: String::new(),
                        stderr: "secret-exception".into(),
                    },
                    TransactionStatus::IoError,
                ),
                (
                    Output {
                        status: 0,
                        stdout: "x".repeat(65_537),
                        stderr: String::new(),
                    },
                    TransactionStatus::IoError,
                ),
            ] {
                let executor = MockExecutor::new().on("timeout ", output);
                let report = call_bridge(&selected, 0, "/a'$(never-run).dex", &executor);
                assert_eq!(report.status, status);
                assert_eq!(
                    report.write_attempted,
                    if matches!(
                        operation,
                        TransactionOperation::Apply | TransactionOperation::Restore
                    ) {
                        None
                    } else {
                        Some(false)
                    }
                );
                assert!(report.transaction_id.is_none());
                let json = serde_json::to_string(&report).expect("safe report");
                assert!(!json.contains("sensitive") && !json.contains("secret"));
                assert_eq!(executor.commands().len(), 1);
            }
        }
    }

    #[test]
    fn credible_setter_outcomes_survive_without_retry_or_automatic_restore() {
        for line in include_str!("../../tests/fixtures/config-transaction-reports.jsonl").lines() {
            let expected: TransactionReport = serde_json::from_str(line).expect("fixture");
            let Some(operation) = expected.operation else {
                continue;
            };
            if expected.executor_uid != 0 || expected.write_attempted.is_none() {
                continue;
            }
            let mut selected = request(operation);
            if operation == TransactionOperation::Prepare && expected.idle_before != expected.idle_candidate {
                selected.auto_shutdown = Some(AutoShutdown::Disabled);
            }
            let executor = MockExecutor::new().on_ok("timeout ", line);
            let report = call_bridge(&selected, 0, "/test.dex", &executor);
            assert_eq!(report, expected, "{line}");
            assert_eq!(executor.commands().len(), 1);
        }
    }
}
