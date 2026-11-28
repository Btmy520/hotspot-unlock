//! Binder bridge command construction and output verification (Layer 3).
//! 中文：【第 3 层 · 编排层】Binder 桥接命令构造与响应校验。
//!
//! `apply` / `stop` 等所有经 `binderbridge.dex` 的操作共用本模块，
//! 避免桥接命令模板与输出校验逻辑散落重复。

use crate::exec::{Output, shell_quote};
use crate::orchestrator::error::OrchestratorError;
use crate::orchestrator::payload::BridgeRequest;

/// 桥接进程入口类（`binderbridge.dex` 内）。
const BRIDGE_MAIN_CLASS: &str = "com.btmy.wifi7hotspot.binderbridge.Main";

/// `app_process` 工作目录（即 dex 部署目录）。
const BRIDGE_WORK_DIR: &str = "/data/local/tmp";

/// Builds the full shell command invoking `binderbridge.dex` through `app_process`.
/// 中文：构造经 `app_process` 调用 `binderbridge.dex` 的完整 shell 命令。
///
/// 原始路径和 JSON 载荷统一经 [`shell_quote`] 转义；调用方不要提前转义。
///
/// # Errors
/// JSON 序列化失败时返回 [`OrchestratorError::Serialization`]。
pub fn bridge_command(bridge_path: &str, req: &BridgeRequest) -> Result<String, OrchestratorError> {
    let json = serde_json::to_string(req)?;
    Ok(format!(
        "app_process -Djava.class.path={} {BRIDGE_WORK_DIR} {BRIDGE_MAIN_CLASS} {}",
        shell_quote(bridge_path),
        shell_quote(&json)
    ))
}

/// Validates bridge process output for embedded Java exceptions or `[ERROR]` markers.
/// 中文：校验桥接进程输出。
///
/// `app_process` 退出码为 0 不代表业务成功——Java 层反射异常可能仅打印到
/// stdout/stderr，故做内容级二次校验。
///
/// # Errors
/// 输出中包含 `[ERROR]` 或 `Exception` 时返回 [`OrchestratorError::Bridge`]。
pub fn check_bridge_output(out: &Output) -> Result<(), OrchestratorError> {
    if out.stdout.contains("[ERROR]") || out.stderr.contains("Exception") {
        return Err(OrchestratorError::Bridge(format!(
            "{}{}",
            out.stdout.trim(),
            out.stderr.trim()
        )));
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::orchestrator::payload::{ApplyPayload, BridgeRequest};

    #[test]
    fn command_embeds_shell_quoted_json() {
        let cmd =
            bridge_command("/data/local/tmp/binderbridge.dex", &BridgeRequest::Stop).expect("build command");
        assert_eq!(
            cmd,
            r#"app_process -Djava.class.path='/data/local/tmp/binderbridge.dex' /data/local/tmp com.btmy.wifi7hotspot.binderbridge.Main '{"op":"stop"}'"#
        );
    }

    #[test]
    #[cfg(unix)]
    fn shell_treats_a_hostile_classpath_as_one_literal_argument() {
        use std::fs;
        use std::os::unix::fs::PermissionsExt;
        use std::process::Command;
        use std::time::{SystemTime, UNIX_EPOCH};

        let nonce = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .expect("clock")
            .as_nanos();
        let directory = std::env::temp_dir().join(format!("bridge-quote-{}-{nonce}", std::process::id()));
        fs::create_dir(&directory).expect("temporary directory");
        let executable = directory.join("app_process");
        fs::write(
            &executable,
            "#!/bin/sh\nprintf '%s\\n' \"$#\" \"$1\" \"$2\" \"$3\" \"$4\"\n",
        )
        .expect("fake bridge");
        fs::set_permissions(&executable, fs::Permissions::from_mode(0o700)).expect("executable");
        let marker = directory.join("injected");
        let path = format!(
            "/tmp/space ' ;touch {}; # $(touch {}) `touch {}`.dex",
            marker.display(),
            marker.display(),
            marker.display()
        );
        let command = bridge_command(&path, &BridgeRequest::Stop).expect("command");
        let output = Command::new("/bin/sh")
            .args(["-c", &command])
            .env("PATH", &directory)
            .output()
            .expect("shell");
        assert!(output.status.success());
        assert_eq!(output.stderr, [] as [u8; 0]);
        let expected = format!(
            "4\n-Djava.class.path={path}\n{BRIDGE_WORK_DIR}\n{BRIDGE_MAIN_CLASS}\n{{\"op\":\"stop\"}}\n"
        );
        assert_eq!(String::from_utf8(output.stdout).expect("utf8"), expected);
        assert!(!marker.exists());
        fs::remove_dir_all(&directory).expect("cleanup");
    }

    #[test]
    fn idle_timeout_requests_are_minimal_and_do_not_carry_radio_configuration() {
        for (request, wire) in [
            (
                BridgeRequest::IdleTimeoutStatus,
                r#"{"op":"idle_timeout_status"}"#,
            ),
            (
                BridgeRequest::IdleTimeoutSet {
                    enabled: false,
                    timeout_ms: None,
                },
                r#"{"op":"idle_timeout_set","enabled":false}"#,
            ),
            (
                BridgeRequest::IdleTimeoutSet {
                    enabled: true,
                    timeout_ms: None,
                },
                r#"{"op":"idle_timeout_set","enabled":true}"#,
            ),
            (
                BridgeRequest::IdleTimeoutSet {
                    enabled: true,
                    timeout_ms: Some(-1),
                },
                r#"{"op":"idle_timeout_set","enabled":true,"timeout_ms":-1}"#,
            ),
            (
                BridgeRequest::IdleTimeoutSet {
                    enabled: false,
                    timeout_ms: Some(600_000),
                },
                r#"{"op":"idle_timeout_set","enabled":false,"timeout_ms":600000}"#,
            ),
        ] {
            assert_eq!(serde_json::to_string(&request).expect("minimal wire"), wire);
            let command = bridge_command("/test.dex", &request).expect("command");
            assert!(command.ends_with(&shell_quote(wire)));
        }
    }

    #[test]
    fn command_safely_quotes_special_chars_in_passphrase() {
        let payload = ApplyPayload {
            band: 2,
            bandwidth: 6,
            allowed_acs_channels: vec![36],
            channel: 0,
            security: 3,
            wifi6: true,
            wifi7: true,
            hidden_ssid: false,
            passphrase: Some("it's-a-Test".to_string()),
        };
        let cmd = bridge_command("/data/local/tmp/binderbridge.dex", &BridgeRequest::Apply(payload))
            .expect("build command");
        // 单引号被转义为 '\'' 序列，shell 不会提前截断 JSON
        assert!(cmd.contains(r"it'\''s-a-Test"));
    }

    #[test]
    fn explicit_primary_reaches_bridge_without_reopening_the_candidate_set() {
        let profile = crate::domain::RadioProfile {
            channel: Some(40),
            ..Default::default()
        };
        let payload = ApplyPayload::from_profile(&profile, &[36, 40, 44, 48], None).expect("valid primary");
        let cmd = bridge_command("/data/local/tmp/binderbridge.dex", &BridgeRequest::Apply(payload))
            .expect("command");
        assert!(cmd.contains(r#""allowed_acs_channels":[40]"#));
        assert!(cmd.contains(r#""channel":0"#));
    }

    #[test]
    fn output_check_flags_embedded_java_exception() {
        let bad = Output {
            status: 0,
            stdout: String::new(),
            stderr: "java.lang.SecurityException".to_string(),
        };
        assert!(matches!(
            check_bridge_output(&bad),
            Err(OrchestratorError::Bridge(_))
        ));

        let good = Output {
            status: 0,
            stdout: "[OK] Hotspot started".to_string(),
            stderr: String::new(),
        };
        assert!(check_bridge_output(&good).is_ok());
    }

    #[test]
    fn channels_wire_contract_uses_scanner_band_and_explicit_unsupported_response() {
        // Scanner's 6 GHz mask is 8; SoftApConfiguration's 6 GHz flag is 4.
        let command = bridge_command("/test.dex", &BridgeRequest::Channels { scanner_band: 8 })
            .expect("channel query command");
        assert!(command.ends_with(r#"'{"op":"channels","scanner_band":8}'"#));
        let unsupported = Output {
            stdout: r#"{"unsupported":true}"#.into(),
            ..Output::default()
        };
        assert!(check_bridge_output(&unsupported).is_ok());
    }

    #[test]
    fn mlo_metadata_requests_have_only_fixed_target_and_operation() {
        use crate::domain::mlo_diagnostics::HalTarget;
        for (target, wire) in [
            (HalTarget::Wifi, r#"{"op":"mlo_hal_status","target":"wifi"}"#),
            (
                HalTarget::Hostapd,
                r#"{"op":"mlo_hal_status","target":"hostapd"}"#,
            ),
        ] {
            let request = BridgeRequest::MloHalStatus { target };
            assert_eq!(serde_json::to_string(&request).expect("wire"), wire);
            assert!(
                bridge_command("/test.dex", &request)
                    .expect("command")
                    .ends_with(&shell_quote(wire))
            );
        }
    }
}
