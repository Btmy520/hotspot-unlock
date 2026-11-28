//! Explicit policy changes with a read-only duration-protocol check and independent runtime.
//! 中文：带只读时长协议预检与独立运行时采样的显式空闲关闭策略编排。

use super::bridge::bridge_command;
use super::diagnostics::{BoundedExecutor, query_uid, read_output};
use super::payload::BridgeRequest;
use crate::domain::idle_timeout::{
    IdleBridgeProtocol, IdleError, IdleReadbackState, IdleTimeoutReport, IdleTimeoutRequest,
    IdleTimeoutResponse, IdleTimeoutRuntime, IdleWriteState, decode_idle_response,
};
use crate::exec::PrivilegeExecutor;
#[cfg(test)]
use crate::exec::shell_quote;

#[path = "idle_timeout_runtime.rs"]
mod runtime;

/// Read or set saved idle policy; never restart or tune a radio.
/// 中文：读取或设置已保存的热点空闲关闭策略，绝不重启或调整射频。
///
/// Every command has a four-second deadline plus one-second termination grace.
/// Explicit durations require a successful schema-2 status preflight before any
/// set is sent. Legacy bridges remain usable only for reads and flag-only writes.
/// Transport failures are never retried or rolled back, and saved verification
/// never implies active policy adoption. Both requested fields share one value.
#[must_use]
pub fn execute_idle_timeout(
    request: IdleTimeoutRequest,
    bridge_path: &str,
    executor: &dyn PrivilegeExecutor,
) -> IdleTimeoutReport {
    let bounded = BoundedExecutor(executor);
    let mut response = IdleTimeoutResponse::not_attempted(request, IdleError::RemoteError);
    let Ok(uid) = query_uid(&bounded) else {
        return without_runtime(response);
    };
    response.executor_uid = Some(uid);
    if !matches!(uid, 0 | 2000) {
        response.error = IdleError::PermissionDenied;
        return without_runtime(response);
    }
    response = execute_verified_request(request, uid, bridge_path, &bounded);
    let runtime = read_output(&bounded, runtime::RUNTIME_COMMAND).map_or_else(
        |_| IdleTimeoutRuntime::default(),
        |text| runtime::parse_runtime(&text),
    );
    IdleTimeoutReport { response, runtime }
}

fn without_runtime(response: IdleTimeoutResponse) -> IdleTimeoutReport {
    IdleTimeoutReport {
        response,
        runtime: IdleTimeoutRuntime::default(),
    }
}

fn execute_verified_request(
    request: IdleTimeoutRequest,
    uid: u32,
    bridge_path: &str,
    executor: &dyn PrivilegeExecutor,
) -> IdleTimeoutResponse {
    if request.timeout_ms().is_some() {
        let probe = call_bridge(IdleTimeoutRequest::Status, uid, bridge_path, executor);
        if let Some(failure) = duration_preflight_failure(request, uid, &probe) {
            return failure;
        }
    }
    call_bridge(request, uid, bridge_path, executor).response
}

struct BridgeReply {
    response: IdleTimeoutResponse,
    protocol: Option<IdleBridgeProtocol>,
}

fn duration_preflight_failure(
    request: IdleTimeoutRequest,
    uid: u32,
    probe: &BridgeReply,
) -> Option<IdleTimeoutResponse> {
    if probe.protocol == Some(IdleBridgeProtocol::DurationV2) && probe.response.is_success() {
        return None;
    }
    let error = if probe.protocol == Some(IdleBridgeProtocol::LegacyV1) {
        IdleError::Unsupported
    } else if probe.response.error == IdleError::None {
        IdleError::InvalidResponse
    } else {
        probe.response.error
    };
    let mut failure = IdleTimeoutResponse::not_attempted(request, error);
    failure.executor_uid = Some(uid);
    if probe.protocol == Some(IdleBridgeProtocol::DurationV2)
        && probe.response.readback_state == IdleReadbackState::Unavailable
    {
        failure.readback_state = IdleReadbackState::Unavailable;
    }
    Some(failure)
}

fn call_bridge(
    request: IdleTimeoutRequest,
    uid: u32,
    bridge_path: &str,
    executor: &dyn PrivilegeExecutor,
) -> BridgeReply {
    let payload = match request {
        IdleTimeoutRequest::Status => BridgeRequest::IdleTimeoutStatus,
        IdleTimeoutRequest::Set { enabled, .. } => BridgeRequest::IdleTimeoutSet {
            enabled,
            timeout_ms: request.timeout_ms(),
        },
    };
    let Ok(command) = bridge_command(bridge_path, &payload) else {
        let mut response = IdleTimeoutResponse::not_attempted(request, IdleError::InvalidRequest);
        response.executor_uid = Some(uid);
        response.readback_state = IdleReadbackState::NotRead;
        return BridgeReply {
            response,
            protocol: None,
        };
    };
    run_bridge(request, uid, &command, executor)
}

fn run_bridge(
    request: IdleTimeoutRequest,
    uid: u32,
    command: &str,
    executor: &dyn PrivilegeExecutor,
) -> BridgeReply {
    let mut failed = IdleTimeoutResponse::not_attempted(request, IdleError::RemoteError);
    failed.executor_uid = Some(uid);
    if request.enabled().is_some() {
        failed.write_state = IdleWriteState::Unconfirmed;
        failed.readback_state = IdleReadbackState::NotRead;
    }
    if let Ok(output) = executor.exec(command) {
        if matches!(output.status, 0 | 1) {
            if let Some((response, protocol)) = decode_idle_response(&output.stdout, request, uid) {
                if output.success() || !response.is_success() {
                    return BridgeReply {
                        response,
                        protocol: Some(protocol),
                    };
                }
            }
            failed.error = IdleError::InvalidResponse;
        }
    }
    BridgeReply {
        response: failed,
        protocol: None,
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::domain::idle_timeout::{IdleOperation, IdleRuntimeState};
    use crate::exec::{Output, mock::MockExecutor};

    const UID: &str = "timeout -k 1 4 sh -c 'id -u'";
    const BRIDGE: &str = "timeout -k 1 4 sh -c 'app_process ";
    const DUMP: &str = "timeout -k 1 4 sh -c 'set -o pipefail; dumpsys wifi";
    const REAL: &str = include_str!("../../tests/fixtures/phy120-idle-timeout-active-sanitized.txt");
    const STATUS: &str = r#"{"schema_version":1,"operation":"status","executor_uid":0,"requested_enabled":null,"write_state":"not_requested","readback_state":"observed","saved_enabled":false,"saved_timeout_ms":-1,"error":"none"}"#;
    const MATCHED: &str = r#"{"schema_version":1,"operation":"set","executor_uid":0,"requested_enabled":false,"write_state":"accepted","readback_state":"matched","saved_enabled":false,"saved_timeout_ms":-1,"error":"none"}"#;

    fn fixture(response: &str) -> MockExecutor {
        MockExecutor::new()
            .on_ok(UID, "0\n")
            .on_ok(BRIDGE, response)
            .on_ok(DUMP, REAL)
    }

    #[test]
    fn saved_and_active_policy_are_independent_and_no_hidden_writes_occur() {
        for (requested, body) in [(None, STATUS), (Some(false), MATCHED)] {
            let exec = fixture(body);
            let report = execute_idle_timeout(requested.into(), "/data/local/tmp/binderbridge.dex", &exec);
            assert!(report.response.is_success());
            assert_eq!(report.response.saved_enabled, Some(false));
            assert_eq!(report.response.saved_timeout_ms, Some(-1));
            assert_eq!(report.runtime.enabled, Some(true));
            assert_eq!(report.runtime.timeout_ms, Some(2_147_483_647));
            let commands = exec.commands();
            assert_eq!(commands.len(), 3);
            assert_eq!(commands[0], UID);
            assert!(commands[1].starts_with(BRIDGE));
            assert!(commands[2].starts_with(DUMP));
            for command in commands {
                for forbidden in [
                    "settings put",
                    "force-overlay",
                    "stopTethering",
                    "startTethering",
                    "watchdog",
                    "--band",
                ] {
                    assert!(!command.contains(forbidden));
                }
            }
            let json = serde_json::to_value(report).expect("report");
            assert_eq!(json["saved_enabled"], false);
            assert_eq!(json["runtime"]["enabled"], true);
            assert!(json.get("response").is_none());
        }
    }

    #[test]
    fn identity_failure_skips_bridge_and_dump_without_claiming_a_write() {
        for uid in ["", "uid=0(root)", "0\n2000", "1000", "10381"] {
            let exec = MockExecutor::new().on_ok(UID, uid);
            let report = execute_idle_timeout(Some(true).into(), "/test.dex", &exec);
            assert_eq!(report.response.write_state, IdleWriteState::NotAttempted);
            assert!(!report.response.is_success());
            assert_eq!(report.runtime.state, IdleRuntimeState::Unknown);
            assert_eq!(exec.commands(), [UID]);
        }
        let exec = MockExecutor::new().on(
            UID,
            Output {
                status: 124,
                ..Output::default()
            },
        );
        assert_eq!(
            execute_idle_timeout(IdleTimeoutRequest::Status, "/test.dex", &exec)
                .response
                .executor_uid,
            None
        );
        assert_eq!(exec.commands(), [UID]);
        let body = STATUS.replace("\"executor_uid\":0", "\"executor_uid\":2000");
        let exec = MockExecutor::new()
            .on_ok(UID, "2000")
            .on_ok(BRIDGE, &body)
            .on_ok(DUMP, REAL);
        assert!(
            execute_idle_timeout(IdleTimeoutRequest::Status, "/test.dex", &exec)
                .response
                .is_success()
        );
    }

    #[test]
    fn bridge_errors_preserve_accepted_or_uncertain_write_evidence() {
        for (write, readback, error) in [
            ("accepted", "unavailable", "remote_error"),
            ("unconfirmed", "not_read", "remote_error"),
            ("rejected", "not_read", "none"),
            ("not_attempted", "unavailable", "permission_denied"),
            ("not_attempted", "not_read", "unsupported"),
        ] {
            let body = MATCHED
                .replace("\"accepted\"", &format!("\"{write}\""))
                .replace("\"matched\"", &format!("\"{readback}\""))
                .replace("\"saved_enabled\":false", "\"saved_enabled\":null")
                .replace("\"saved_timeout_ms\":-1", "\"saved_timeout_ms\":null")
                .replace("\"none\"", &format!("\"{error}\""));
            let report = execute_idle_timeout(Some(false).into(), "/test.dex", &fixture(&body));
            assert!(!report.response.is_success());
            assert_eq!(
                serde_json::to_value(&report.response).expect("JSON")["write_state"],
                write
            );
            assert_ne!(report.response.error, IdleError::InvalidResponse);
            assert_eq!(report.runtime.state, IdleRuntimeState::Observed);
        }
        let body = MATCHED
            .replace("\"matched\"", "\"mismatch\"")
            .replace("\"saved_enabled\":false", "\"saved_enabled\":true");
        let report = execute_idle_timeout(Some(false).into(), "/test.dex", &fixture(&body));
        assert_eq!(report.response.readback_state, IdleReadbackState::Mismatch);
        assert_eq!(report.response.write_state, IdleWriteState::Accepted);
        assert!(!report.response.is_success());
    }

    #[test]
    fn malformed_missing_duplicate_or_contradictory_bridge_fields_are_rejected() {
        let mut variants = vec![String::new(), "not json".into(), format!("{MATCHED}\n{MATCHED}")];
        for (from, to) in [
            ("\"schema_version\":1", "\"schema_version\":2"),
            ("\"executor_uid\":0", "\"executor_uid\":2000"),
            ("\"executor_uid\":0", "\"executor_uid\":null"),
            ("\"requested_enabled\":false,", ""),
            ("\"saved_enabled\":false,", ""),
            ("\"saved_enabled\":false", "\"saved_enabled\":\"false\""),
            ("\"saved_enabled\":false", "\"saved_enabled\":true"),
            ("\"saved_timeout_ms\":-1", "\"saved_timeout_ms\":null"),
            ("\"saved_timeout_ms\":-1", "\"saved_timeout_ms\":-2"),
            ("\"saved_timeout_ms\":-1", "\"saved_timeout_ms\":1.5"),
            (
                "\"saved_timeout_ms\":-1",
                "\"saved_timeout_ms\":9223372036854775808",
            ),
            ("\"error\":\"none\"", "\"error\":\"permission_denied\""),
            (
                "\"write_state\":\"accepted\"",
                "\"write_state\":\"not_attempted\"",
            ),
            (
                "\"readback_state\":\"matched\"",
                "\"readback_state\":\"mismatch\"",
            ),
            (
                "\"schema_version\":1",
                "\"schema_version\":1,\"schema_version\":1",
            ),
            ("\"schema_version\":1", "\"schema_version\":1,\"extra\":false"),
        ] {
            variants.push(MATCHED.replace(from, to));
        }
        for body in variants {
            let report = execute_idle_timeout(Some(false).into(), "/test.dex", &fixture(&body));
            assert_eq!(report.response.error, IdleError::InvalidResponse, "{body}");
            assert_eq!(report.response.write_state, IdleWriteState::Unconfirmed);
            assert_eq!(report.response.saved_enabled, None);
        }
    }

    #[test]
    fn transport_failure_is_never_retried_and_cannot_leak_untrusted_output() {
        for output in [
            Output {
                status: 124,
                stdout: MATCHED.into(),
                ..Output::default()
            },
            Output {
                status: 0,
                stdout: MATCHED.into(),
                stderr: "private_ssid secret_pass".into(),
            },
            Output {
                status: 1,
                stdout: MATCHED.into(),
                ..Output::default()
            },
            Output {
                status: 0,
                stdout: "private_ssid secret_pass".repeat(5000),
                ..Output::default()
            },
        ] {
            let exec = MockExecutor::new()
                .on_ok(UID, "0")
                .on(BRIDGE, output)
                .on_ok(DUMP, REAL);
            let report = execute_idle_timeout(Some(false).into(), "/test.dex", &exec);
            assert_eq!(report.response.write_state, IdleWriteState::Unconfirmed);
            assert_eq!(report.response.readback_state, IdleReadbackState::NotRead);
            assert_eq!(exec.commands().len(), 3);
            let serialized = serde_json::to_string(&report).expect("JSON");
            assert!(!serialized.contains("private_ssid") && !serialized.contains("secret_pass"));
        }
    }

    #[test]
    fn missing_runtime_does_not_erase_saved_verification_and_paths_are_quoted() {
        let exec = MockExecutor::new().on_ok(UID, "0").on_ok(BRIDGE, MATCHED);
        let report = execute_idle_timeout(
            Some(false).into(),
            "/data/local/tmp/a'$(touch sentinel).dex",
            &exec,
        );
        assert!(report.response.is_success());
        assert_eq!(report.runtime.state, IdleRuntimeState::Unknown);
        let command = bridge_command(
            "/data/local/tmp/a'$(touch sentinel).dex",
            &BridgeRequest::IdleTimeoutStatus,
        )
        .expect("command");
        assert!(command.contains("-Djava.class.path='/data/local/tmp/a'\\''$(touch sentinel).dex'"));
        assert_eq!(report.response.operation, IdleOperation::Set);
    }

    fn duration_request(millis: i64) -> IdleTimeoutRequest {
        IdleTimeoutRequest::Set {
            enabled: false,
            timeout: Some(
                crate::domain::idle_timeout::IdleTimeoutDuration::from_millis(millis)
                    .expect("valid duration"),
            ),
        }
    }

    fn v2(text: &str, requested_timeout: Option<i64>) -> String {
        let mut value: serde_json::Value = serde_json::from_str(text).expect("fixture JSON");
        value["schema_version"] = 2.into();
        value["requested_timeout_ms"] = requested_timeout.map_or(serde_json::Value::Null, Into::into);
        serde_json::to_string(&value).expect("v2 fixture")
    }

    fn bounded_bridge(request: &BridgeRequest) -> String {
        let command = bridge_command("/test.dex", request).expect("bridge command");
        format!("timeout -k 1 4 sh -c {}", shell_quote(&command))
    }

    fn duration_executor(probe: &str, response: &str, millis: i64) -> MockExecutor {
        MockExecutor::new()
            .on_ok(UID, "0")
            .on_ok(&bounded_bridge(&BridgeRequest::IdleTimeoutStatus), probe)
            .on_ok(
                &bounded_bridge(&BridgeRequest::IdleTimeoutSet {
                    enabled: false,
                    timeout_ms: Some(millis),
                }),
                response,
            )
            .on_ok(DUMP, REAL)
    }

    #[test]
    fn explicit_duration_requires_schema_two_read_only_preflight_then_exact_set() {
        for millis in [-1, 60_000, 600_000, 1_800_000, 3_600_000, 86_400_000] {
            let body = v2(
                &MATCHED.replace(
                    "\"saved_timeout_ms\":-1",
                    &format!("\"saved_timeout_ms\":{millis}"),
                ),
                Some(millis),
            );
            let exec = duration_executor(&v2(STATUS, None), &body, millis);
            let report = execute_idle_timeout(duration_request(millis), "/test.dex", &exec);
            assert!(report.response.is_success());
            assert_eq!(report.response.schema_version, 2);
            assert_eq!(report.response.requested_timeout_ms, Some(millis));
            assert_eq!(report.response.saved_timeout_ms, Some(millis));
            // The current manager remains an independent sample of its old policy.
            assert_eq!(report.runtime.timeout_ms, Some(2_147_483_647));
            let commands = exec.commands();
            assert_eq!(commands.len(), 4);
            assert_eq!(commands[0], UID);
            assert_eq!(commands[1], bounded_bridge(&BridgeRequest::IdleTimeoutStatus));
            assert_eq!(
                commands[2],
                bounded_bridge(&BridgeRequest::IdleTimeoutSet {
                    enabled: false,
                    timeout_ms: Some(millis)
                })
            );
            assert!(commands[3].starts_with(DUMP));
        }
    }

    #[test]
    fn legacy_or_invalid_preflight_never_sends_any_set_or_drops_duration() {
        for (probe, expected) in [
            (STATUS.to_string(), IdleError::Unsupported),
            (
                v2(STATUS, None).replace("\"schema_version\":2", "\"schema_version\":3"),
                IdleError::InvalidResponse,
            ),
            ("malformed".to_string(), IdleError::InvalidResponse),
        ] {
            let exec = duration_executor(&probe, MATCHED, 600_000);
            let report = execute_idle_timeout(duration_request(600_000), "/test.dex", &exec);
            assert_eq!(report.response.schema_version, 2);
            assert_eq!(report.response.write_state, IdleWriteState::NotAttempted);
            assert_eq!(report.response.readback_state, IdleReadbackState::NotRead);
            assert_eq!(report.response.error, expected);
            assert_eq!(report.response.requested_enabled, Some(false));
            assert_eq!(report.response.requested_timeout_ms, Some(600_000));
            assert!(
                exec.commands()
                    .iter()
                    .all(|command| !command.contains("idle_timeout_set"))
            );
            assert_eq!(exec.commands().len(), 3);
        }
        let failure = v2(STATUS, None)
            .replace("\"observed\"", "\"unavailable\"")
            .replace("\"saved_enabled\":false", "\"saved_enabled\":null")
            .replace("\"saved_timeout_ms\":-1", "\"saved_timeout_ms\":null")
            .replace("\"none\"", "\"permission_denied\"");
        let exec = duration_executor(&failure, MATCHED, 600_000);
        let report = execute_idle_timeout(duration_request(600_000), "/test.dex", &exec);
        assert_eq!(report.response.write_state, IdleWriteState::NotAttempted);
        assert_eq!(report.response.readback_state, IdleReadbackState::Unavailable);
        assert_eq!(report.response.error, IdleError::PermissionDenied);
        assert!(
            exec.commands()
                .iter()
                .all(|command| !command.contains("idle_timeout_set"))
        );
    }

    #[test]
    fn bridge_change_after_preflight_cannot_acknowledge_or_retry_a_duration() {
        let exec = duration_executor(&v2(STATUS, None), MATCHED, 600_000);
        let report = execute_idle_timeout(duration_request(600_000), "/test.dex", &exec);
        assert_eq!(report.response.write_state, IdleWriteState::Unconfirmed);
        assert_eq!(report.response.error, IdleError::InvalidResponse);
        assert_eq!(
            exec.commands()
                .iter()
                .filter(|command| command.contains("idle_timeout_set"))
                .count(),
            1
        );
        assert_eq!(exec.commands().len(), 4);
    }

    #[test]
    fn duration_preflight_transport_failure_is_not_a_dispatched_write() {
        let exec = MockExecutor::new()
            .on_ok(UID, "0")
            .on(
                &bounded_bridge(&BridgeRequest::IdleTimeoutStatus),
                Output {
                    status: 124,
                    ..Output::default()
                },
            )
            .on_ok(DUMP, REAL);
        let report = execute_idle_timeout(duration_request(60_000), "/test.dex", &exec);
        assert_eq!(report.response.error, IdleError::RemoteError);
        assert_eq!(report.response.write_state, IdleWriteState::NotAttempted);
        assert_eq!(report.response.requested_timeout_ms, Some(60_000));
        assert!(
            exec.commands()
                .iter()
                .all(|command| !command.contains("idle_timeout_set"))
        );
        assert_eq!(exec.commands().len(), 3);
    }
}
