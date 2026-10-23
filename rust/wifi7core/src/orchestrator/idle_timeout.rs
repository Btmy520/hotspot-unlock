//! One explicit saved-policy request and a separate, bounded active observation.

use super::bridge::bridge_command;
use super::diagnostics::{query_uid, read_output, BoundedExecutor};
use super::payload::BridgeRequest;
use crate::domain::idle_timeout::{
    IdleError, IdleReadbackState, IdleTimeoutReport, IdleTimeoutResponse, IdleTimeoutRuntime, IdleWriteState,
};
use crate::exec::{shell_quote, PrivilegeExecutor};

#[path = "idle_timeout_runtime.rs"]
mod runtime;

/// Read or set only the saved idle-shutdown flag; never restart or tune a radio.
///
/// The executor UID and bridge UID must agree and be 0 or 2000. Identity, bridge
/// and the selected active-manager dump each have a four-second deadline plus a
/// one-second termination grace. A set whose transport fails remains unconfirmed:
/// it is never retried or rolled back. A readback failure cannot erase accepted
/// write evidence, and saved verification cannot imply active policy adoption.
#[must_use]
pub fn execute_idle_timeout(
    requested: Option<bool>,
    bridge_path: &str,
    executor: &dyn PrivilegeExecutor,
) -> IdleTimeoutReport {
    let bounded = BoundedExecutor(executor);
    let mut response = IdleTimeoutResponse::not_attempted(requested, IdleError::RemoteError);
    match query_uid(&bounded) {
        Ok(uid) => {
            response.executor_uid = Some(uid);
            if !matches!(uid, 0 | 2000) {
                response.error = IdleError::PermissionDenied;
                return IdleTimeoutReport {
                    response,
                    runtime: IdleTimeoutRuntime::default(),
                };
            }
            let request = requested.map_or(BridgeRequest::IdleTimeoutStatus, |enabled| {
                BridgeRequest::IdleTimeoutSet { enabled }
            });
            // Existing bridge_command expects a shell fragment for the classpath;
            // quote the caller-provided path before embedding it in that fragment.
            if let Ok(command) = bridge_command(&shell_quote(bridge_path), &request) {
                response = run_bridge(requested, uid, &command, &bounded);
            } else {
                response.error = IdleError::InvalidRequest;
                response.readback_state = IdleReadbackState::NotRead;
            }
        }
        Err(_) => {
            return IdleTimeoutReport {
                response,
                runtime: IdleTimeoutRuntime::default(),
            }
        }
    }
    let runtime = read_output(&bounded, runtime::RUNTIME_COMMAND).map_or_else(
        |_| IdleTimeoutRuntime::default(),
        |text| runtime::parse_runtime(&text),
    );
    IdleTimeoutReport { response, runtime }
}

fn run_bridge(
    requested: Option<bool>,
    uid: u32,
    command: &str,
    bounded: &dyn PrivilegeExecutor,
) -> IdleTimeoutResponse {
    let mut failed = IdleTimeoutResponse::not_attempted(requested, IdleError::RemoteError);
    failed.executor_uid = Some(uid);
    if requested.is_some() {
        failed.write_state = IdleWriteState::Unconfirmed;
        failed.readback_state = IdleReadbackState::NotRead;
    }
    let Ok(output) = bounded.exec(command) else {
        return failed;
    };
    if !matches!(output.status, 0 | 1) {
        return failed;
    }
    if let Ok(response) = serde_json::from_str::<IdleTimeoutResponse>(&output.stdout) {
        if response.valid_for(requested, uid) && (output.success() || !response.is_success()) {
            return response;
        }
    }
    failed.error = IdleError::InvalidResponse;
    failed
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::domain::idle_timeout::{IdleOperation, IdleRuntimeState};
    use crate::exec::{mock::MockExecutor, Output};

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
            let report = execute_idle_timeout(requested, "/data/local/tmp/binderbridge.dex", &exec);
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
            let report = execute_idle_timeout(Some(true), "/test.dex", &exec);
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
            execute_idle_timeout(None, "/test.dex", &exec)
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
        assert!(execute_idle_timeout(None, "/test.dex", &exec)
            .response
            .is_success());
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
            let report = execute_idle_timeout(Some(false), "/test.dex", &fixture(&body));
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
        let report = execute_idle_timeout(Some(false), "/test.dex", &fixture(&body));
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
            let report = execute_idle_timeout(Some(false), "/test.dex", &fixture(&body));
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
            let report = execute_idle_timeout(Some(false), "/test.dex", &exec);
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
        let report = execute_idle_timeout(Some(false), "/data/local/tmp/a'$(touch sentinel).dex", &exec);
        assert!(report.response.is_success());
        assert_eq!(report.runtime.state, IdleRuntimeState::Unknown);
        let command = bridge_command(
            &shell_quote("/data/local/tmp/a'$(touch sentinel).dex"),
            &BridgeRequest::IdleTimeoutStatus,
        )
        .expect("command");
        assert!(command.contains("-Djava.class.path='/data/local/tmp/a'\\''$(touch sentinel).dex'"));
        assert_eq!(report.response.operation, IdleOperation::Set);
    }
}
