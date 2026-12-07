//! Binder bridge command construction and structured response verification (Layer 3).
//! 中文：【第 3 层 · 编排层】Binder 桥接命令构造与结构化响应解析。
//!
//! `apply` / `stop` / `probe_api` 等所有经 `binderbridge.dex` 的操作共用本模块，
//! 优先解析 `schema_version=1` JSON 响应信封，同时兼容旧版文本回执。

use crate::exec::{ExecError, Output, PrivilegeExecutor, shell_quote};
use crate::orchestrator::error::OrchestratorError;
use crate::orchestrator::payload::BridgeRequest;

/// 桥接进程入口类（`binderbridge.dex` 内）。
const BRIDGE_MAIN_CLASS: &str = "com.btmy.wifi7hotspot.binderbridge.Main";

/// `app_process` 工作目录（即 dex 部署目录）。
const BRIDGE_WORK_DIR: &str = "/data/local/tmp";

/// Structured control outcome decoded from `binderbridge.dex` (`apply` / `stop`).
/// 中文：从 `binderbridge.dex` 解码得到的 `apply`/`stop` 结构化控制结果。
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct ControlResponse {
    /// Start-tethering fallback tier that succeeded (`1`..=`3`), or `None` for `stop` / legacy bridge.
    /// 中文：生效的 `startTethering` 回退层级（`1`..=`3`），`stop` 或旧版桥接为 `None`。
    pub fallback_tier: Option<u8>,
    /// Tethering callback code reported by `IIntResultListener`, if present.
    /// 中文：`IIntResultListener` 返回的结果码。
    pub tether_code: Option<i32>,
    /// Framework Wi-Fi AP state observed after the operation (`11`=disabled, `13`=enabled, `-1`=unknown).
    /// 中文：操作后观测到的框架热点状态（`11`=已关闭、`13`=已开启、`-1`=未知）。
    pub ap_state: Option<i32>,
}

/// Read-only reflection capability snapshot returned by `{"op":"probe_api"}`.
/// 中文：由 `{"op":"probe_api"}` 返回的只读框架反射能力快照。
#[derive(Debug, Clone, Default, PartialEq, Eq)]
#[allow(clippy::struct_excessive_bools)]
pub struct BridgeApiProbe {
    /// Caller UID observed inside `app_process`.
    /// 中文：`app_process` 内部观测到的调用方 UID。
    pub executor_uid: i32,
    /// Whether `ServiceManager.getService("wifi")` resolved non-null.
    /// 中文：是否成功获取 `wifi` 系统服务代理。
    pub wifi_service: bool,
    /// Whether `ServiceManager.getService("tethering")` resolved non-null.
    /// 中文：是否成功获取 `tethering` 系统服务代理。
    pub tethering_service: bool,
    /// Whether `SoftApConfiguration$Builder.setIeee80211axEnabled(boolean)` exists.
    /// 中文：是否存在 `setIeee80211axEnabled` 方法。
    pub ieee80211ax_setter: bool,
    /// Whether `SoftApConfiguration$Builder.setIeee80211beEnabled(boolean)` exists.
    /// 中文：是否存在 `setIeee80211beEnabled` 方法。
    pub ieee80211be_setter: bool,
    /// Whether `SoftApConfiguration$Builder.setMaxChannelBandwidth(int)` exists.
    /// 中文：是否存在 `setMaxChannelBandwidth` 方法。
    pub max_bandwidth_setter: bool,
    /// Whether `SoftApConfiguration$Builder.setAllowedAcsChannels(int, int[])` exists.
    /// 中文：是否存在 `setAllowedAcsChannels` 方法。
    pub allowed_acs_channels_setter: bool,
    /// Whether `TetheringManager$TetheringRequest$Builder(int)` + `build()` exists.
    /// 中文：是否存在 `TetheringRequest$Builder` 构造器。
    pub tethering_request_builder: bool,
    /// Whether `TetheringRequest$Builder.setSoftApConfiguration(SoftApConfiguration)` exists.
    /// 中文：是否存在内联 `setSoftApConfiguration` 构造选项。
    pub tethering_request_inline_softap: bool,
    /// Whether `TetheringRequestParcel.uid` exists (Android 15/16+ Connectivity mainline).
    /// 中文：`TetheringRequestParcel` 是否包含 `uid` 字段。
    pub tethering_parcel_uid_field: bool,
}

impl BridgeApiProbe {
    /// Serializes this probe snapshot into a compact `schema_version=1` JSON string.
    /// 中文：将框架反射探测结果序列化为紧凑的 `schema_version=1` JSON 字符串。
    #[must_use]
    pub fn to_json(&self) -> String {
        format!(
            "{{\"schema_version\":1,\"op\":\"probe_api\",\"status\":\"ok\",\"executor_uid\":{},\"wifi_service\":{},\"tethering_service\":{},\"ieee80211ax_setter\":{},\"ieee80211be_setter\":{},\"max_bandwidth_setter\":{},\"allowed_acs_channels_setter\":{},\"tethering_request_builder\":{},\"tethering_request_inline_softap\":{},\"tethering_parcel_uid_field\":{}}}",
            self.executor_uid,
            self.wifi_service,
            self.tethering_service,
            self.ieee80211ax_setter,
            self.ieee80211be_setter,
            self.max_bandwidth_setter,
            self.allowed_acs_channels_setter,
            self.tethering_request_builder,
            self.tethering_request_inline_softap,
            self.tethering_parcel_uid_field,
        )
    }
}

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

/// Parses a `schema_version=1` JSON control response (`apply` / `stop`) with legacy text fallback.
/// 中文：解析 `apply` / `stop` 的 `schema_version=1` 结构化 JSON 响应，并向后兼容旧版文本输出。
///
/// # Errors
/// 桥接返回结构化错误、非零退出码或旧版异常文本时返回对应 [`OrchestratorError`]。
#[inline(never)]
pub fn parse_control_response(expected_op: &str, out: &Output) -> Result<ControlResponse, OrchestratorError> {
    if let Some(json_line) = find_envelope_line(&out.stdout) {
        if json_i32_field(json_line, "\"schema_version\":") != Some(1)
            || json_token_field(json_line, "\"op\":") != Some(expected_op)
        {
            return Err(OrchestratorError::Bridge(
                "invalid bridge response envelope".into(),
            ));
        }
        match json_token_field(json_line, "\"status\":") {
            Some("ok") if out.success() => {
                return Ok(ControlResponse {
                    fallback_tier: json_i32_field(json_line, "\"fallback_tier\":")
                        .and_then(|v| u8::try_from(v).ok()),
                    tether_code: json_i32_field(json_line, "\"tether_code\":"),
                    ap_state: json_i32_field(json_line, "\"ap_state\":"),
                });
            }
            Some("error") => {
                let kind = json_token_field(json_line, "\"error_kind\":");
                if kind == Some("root_required") {
                    return Err(OrchestratorError::RootRequired);
                }
                let detail = json_string_field(json_line, "\"detail\":")
                    .or_else(|| json_token_field(json_line, "\"tether_error\":").map(str::to_owned))
                    .or_else(|| kind.map(str::to_owned))
                    .unwrap_or_else(|| "bridge operation rejected".into());
                return Err(OrchestratorError::Bridge(detail));
            }
            _ => {
                return Err(OrchestratorError::Bridge("unexpected bridge status".into()));
            }
        }
    }

    if !out.success() {
        return Err(ExecError::NonZeroExit {
            code: out.status,
            stderr: out.stderr.trim().to_string(),
        }
        .into());
    }
    check_bridge_output(out)?;
    Ok(ControlResponse::default())
}

/// Executes read-only `{"op":"probe_api"}` against `binderbridge.dex` and decodes its capabilities.
/// 中文：向 `binderbridge.dex` 发起只读 `probe_api` 探测并解析当前框架反射能力。
///
/// # Errors
/// 命令执行失败或返回无效 JSON 信封时返回 [`OrchestratorError`]。
pub fn probe_bridge_api(
    bridge_path: &str,
    executor: &dyn PrivilegeExecutor,
) -> Result<BridgeApiProbe, OrchestratorError> {
    let cmd = bridge_command(bridge_path, &BridgeRequest::ProbeApi)?;
    let out = executor.exec_checked(&cmd)?;
    parse_probe_api(&out)
}

/// Parses a `probe_api` response output into a typed [`BridgeApiProbe`].
/// 中文：将 `probe_api` 命令输出解析为强类型 [`BridgeApiProbe`]。
///
/// # Errors
/// 当响应缺少有效 `schema_version=1` JSON 信封或必需字段时返回 [`OrchestratorError::Bridge`]。
pub fn parse_probe_api(out: &Output) -> Result<BridgeApiProbe, OrchestratorError> {
    let Some(line) = find_envelope_line(&out.stdout) else {
        return Err(OrchestratorError::Bridge(
            "missing probe_api JSON response".into(),
        ));
    };
    if json_i32_field(line, "\"schema_version\":") != Some(1)
        || json_token_field(line, "\"op\":") != Some("probe_api")
        || json_token_field(line, "\"status\":") != Some("ok")
    {
        return Err(OrchestratorError::Bridge(
            "invalid probe_api JSON envelope".into(),
        ));
    }
    Ok(BridgeApiProbe {
        executor_uid: json_i32_field(line, "\"executor_uid\":").unwrap_or(-1),
        wifi_service: json_bool_field(line, "\"wifi_service\":").unwrap_or(false),
        tethering_service: json_bool_field(line, "\"tethering_service\":").unwrap_or(false),
        ieee80211ax_setter: json_bool_field(line, "\"ieee80211ax_setter\":").unwrap_or(false),
        ieee80211be_setter: json_bool_field(line, "\"ieee80211be_setter\":").unwrap_or(false),
        max_bandwidth_setter: json_bool_field(line, "\"max_bandwidth_setter\":").unwrap_or(false),
        allowed_acs_channels_setter: json_bool_field(line, "\"allowed_acs_channels_setter\":")
            .unwrap_or(false),
        tethering_request_builder: json_bool_field(line, "\"tethering_request_builder\":").unwrap_or(false),
        tethering_request_inline_softap: json_bool_field(line, "\"tethering_request_inline_softap\":")
            .unwrap_or(false),
        tethering_parcel_uid_field: json_bool_field(line, "\"tethering_parcel_uid_field\":").unwrap_or(false),
    })
}

/// Validates legacy bridge process output for embedded Java exceptions or `[ERROR]` markers.
/// 中文：校验旧版桥接进程文本输出，拦截 `[ERROR]` 或 Java 异常堆栈。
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

fn find_envelope_line(stdout: &str) -> Option<&str> {
    stdout
        .lines()
        .map(str::trim)
        .find(|line| line.starts_with('{') && line.ends_with('}') && line.contains("\"schema_version\":"))
}

#[inline(never)]
fn json_field_raw<'a>(json: &'a str, key_colon: &str) -> Option<&'a str> {
    Some(json.split_once(key_colon)?.1.trim_start())
}

#[inline(never)]
fn json_token_field<'a>(json: &'a str, key_colon: &str) -> Option<&'a str> {
    let rest = json_field_raw(json, key_colon)?.strip_prefix('"')?;
    Some(rest.split_once('"')?.0)
}

#[inline(never)]
fn json_string_field(json: &str, key_colon: &str) -> Option<String> {
    let bytes = json_field_raw(json, key_colon)?.strip_prefix('"')?;
    let mut out = String::new();
    let mut chars = bytes.chars();
    while let Some(ch) = chars.next() {
        match ch {
            '"' => return Some(out),
            '\\' => out.push(match chars.next()? {
                'n' => '\n',
                'r' => '\r',
                't' => '\t',
                other => other,
            }),
            other => out.push(other),
        }
    }
    None
}

#[inline(never)]
fn json_i32_field(json: &str, key_colon: &str) -> Option<i32> {
    let rest = json_field_raw(json, key_colon)?;
    let mut sign = 1i32;
    let mut digits = rest.as_bytes();
    if digits.first() == Some(&b'-') {
        sign = -1;
        digits = &digits[1..];
    }
    let mut val = 0i32;
    let mut seen = false;
    for &b in digits {
        if !b.is_ascii_digit() {
            break;
        }
        seen = true;
        val = val.checked_mul(10)?.checked_add(i32::from(b - b'0'))?;
    }
    seen.then(|| val.saturating_mul(sign))
}

fn json_bool_field(json: &str, key_colon: &str) -> Option<bool> {
    let rest = json_field_raw(json, key_colon)?;
    if rest.starts_with("true") {
        Some(true)
    } else if rest.starts_with("false") {
        Some(false)
    } else {
        None
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::exec::mock::MockExecutor;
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
    fn probe_api_wire_contract_and_parser() {
        let cmd = bridge_command("/test.dex", &BridgeRequest::ProbeApi).expect("probe command");
        assert!(cmd.ends_with(r#"'{"op":"probe_api"}'"#));

        let sample = r#"{"schema_version":1,"op":"probe_api","status":"ok","executor_uid":2000,"wifi_service":true,"tethering_service":true,"ieee80211ax_setter":true,"ieee80211be_setter":false,"max_bandwidth_setter":true,"allowed_acs_channels_setter":true,"tethering_request_builder":true,"tethering_request_inline_softap":false,"tethering_parcel_uid_field":false}"#;
        let exec = MockExecutor::new().on_ok("app_process", sample);
        let probe = probe_bridge_api("/test.dex", &exec).expect("parsed probe");
        assert_eq!(probe.executor_uid, 2000);
        assert!(probe.wifi_service && probe.tethering_service && probe.ieee80211ax_setter);
        assert!(!probe.ieee80211be_setter && !probe.tethering_request_inline_softap);
        assert!(!probe.tethering_parcel_uid_field);
    }

    #[test]
    fn parse_control_response_decodes_ok_error_root_required_and_legacy_text() {
        let ok_apply = Output {
            status: 0,
            stdout: r#"{"schema_version":1,"op":"apply","status":"ok","fallback_tier":2,"tether_code":0,"ap_state":13}"#
                .into(),
            stderr: String::new(),
        };
        let parsed = parse_control_response("apply", &ok_apply).expect("ok apply");
        assert_eq!(parsed.fallback_tier, Some(2));
        assert_eq!(parsed.tether_code, Some(0));
        assert_eq!(parsed.ap_state, Some(13));

        let err_apply = Output {
            status: 1,
            stdout: r#"{"schema_version":1,"op":"apply","status":"error","error_kind":"tether_rejected","fallback_tier":3,"tether_code":5,"tether_error":"TETHER_ERROR_INTERNAL_ERROR","ap_state":11,"detail":"System rejected startTethering (code=5)"}"#
                .into(),
            stderr: "[ERROR] System rejected startTethering (code=5)\n".into(),
        };
        let err = parse_control_response("apply", &err_apply).expect_err("error apply");
        assert!(matches!(err, OrchestratorError::Bridge(ref msg) if msg.contains("code=5")));

        let root_err = Output {
            status: 1,
            stdout: r#"{"schema_version":1,"op":"apply","status":"error","error_kind":"root_required","ap_state":-1,"detail":"6 GHz testing requires Root (UID 0)"}"#
                .into(),
            stderr: String::new(),
        };
        assert!(matches!(
            parse_control_response("apply", &root_err),
            Err(OrchestratorError::RootRequired)
        ));

        // Legacy text response continues working for backward compatibility.
        let legacy_ok = Output {
            status: 0,
            stdout: "[OK] Hotspot stopped\n".into(),
            stderr: String::new(),
        };
        assert_eq!(
            parse_control_response("stop", &legacy_ok).expect("legacy ok"),
            ControlResponse::default()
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
