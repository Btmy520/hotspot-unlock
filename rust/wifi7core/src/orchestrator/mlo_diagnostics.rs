//! Independent bounded Root reads for AP MLO prerequisites and AP interfaces.
//! 中文：独立的 Root 有界只读查询，用于检查 AP MLO 前置条件与 AP 接口快照。

use crate::domain::capabilities::CapabilityState;
use crate::domain::links::{LinksState, parse_ap_interfaces};
use crate::domain::mlo_diagnostics::{
    FrameworkResources, HalObservation, HalStatus, HalTarget, MloDiagnosticsReport, SourceStatus,
    StandardWifiMloApi, decode_hal_response,
};
use crate::exec::{ExecError, PrivilegeExecutor, shell_quote};

use super::bridge::bridge_command;
use super::diagnostics::MAX_OUTPUT_BYTES;
use super::payload::BridgeRequest;

const SOFTAP_COMMAND: &str = "cmd wifi get-softap-supported-features";
const RESOURCES_COMMAND: &str = "cmd wifi get-overlay-config-values";
const IW_COMMAND: &str = "iw dev";

/// Read current AP MLO prerequisites without changing radio or system settings.
/// 中文：只读采集当前设备 AP MLO 前置条件与接口状态，不修改任何射频或系统配置。
///
/// A bounded identity query runs first. Only verified UID 0 permits five further
/// independent reads: hotspot feature gate, resource cache, two fixed HAL version
/// requests, and one AP-interface snapshot. Every command has a four-second
/// deadline and a one-second kill grace. Each admitted output is at most 64 KiB;
/// failures retain independent successful evidence. No raw responses, arbitrary
/// Binder requests, fallback dumps, retries, polling or configuration writes occur.
#[must_use]
pub fn query_mlo_diagnostics(bridge_path: &str, executor: &dyn PrivilegeExecutor) -> MloDiagnosticsReport {
    let mut report = MloDiagnosticsReport::default();
    let identity = read_bounded(executor, "id -u").and_then(|text| parse_uid(&text));
    let uid = match identity {
        Ok(uid) => {
            report.executor_uid = Some(uid);
            report.identity_status = SourceStatus::Ok;
            uid
        }
        Err(status) => {
            report.identity_status = status;
            return report;
        }
    };
    if uid != 0 {
        report.framework_gate.state = CapabilityState::RootRequired;
        report.framework_gate.status = SourceStatus::RootRequired;
        report.framework_resources.status = SourceStatus::RootRequired;
        report.wifi_hal.status = HalStatus::RootRequired;
        report.hostapd_hal.status = HalStatus::RootRequired;
        report.standard_wifi_mlo_api = StandardWifiMloApi::RootRequired;
        report.ap_snapshot.state = LinksState::RootRequired;
        report.ap_snapshot.status = SourceStatus::RootRequired;
        return report;
    }

    match read_bounded(executor, SOFTAP_COMMAND).and_then(|text| parse_framework_gate(&text)) {
        Ok(state) => {
            report.framework_gate.state = state;
            report.framework_gate.status = SourceStatus::Ok;
        }
        Err(status) => report.framework_gate.status = status,
    }
    match read_bounded(executor, RESOURCES_COMMAND).and_then(|text| parse_resources(&text)) {
        Ok(resources) => report.framework_resources = resources,
        Err(status) => report.framework_resources.status = status,
    }
    report.wifi_hal = query_hal(bridge_path, executor, HalTarget::Wifi, uid);
    report.hostapd_hal = query_hal(bridge_path, executor, HalTarget::Hostapd, uid);
    report.standard_wifi_mlo_api = match report.wifi_hal.interface_version {
        Some(3..) => StandardWifiMloApi::VersionRequirementMet,
        Some(_) => StandardWifiMloApi::VersionRequirementUnmet,
        None => StandardWifiMloApi::Unknown,
    };
    match read_bounded(executor, IW_COMMAND)
        .and_then(|text| parse_ap_interfaces(&text).map_err(|_| SourceStatus::InvalidResponse))
    {
        Ok(interfaces) => {
            report.ap_snapshot.state = if interfaces.is_empty() {
                LinksState::NoAp
            } else {
                LinksState::Observed
            };
            report.ap_snapshot.status = SourceStatus::Ok;
            report.ap_snapshot.ap_interface_count = Some(interfaces.len());
            report.ap_snapshot.interfaces = interfaces;
        }
        Err(status) => report.ap_snapshot.status = status,
    }
    report
}

// This path preserves known timeout results without changing legacy diagnostics.
fn read_bounded(executor: &dyn PrivilegeExecutor, command: &str) -> Result<String, SourceStatus> {
    let command = format!("timeout -k 1 4 sh -c {}", shell_quote(command));
    let output = executor.exec(&command).map_err(|error| match error {
        ExecError::NonZeroExit { code: 124, .. } => SourceStatus::TimedOut,
        ExecError::Spawn(error) if error.kind() == std::io::ErrorKind::TimedOut => SourceStatus::TimedOut,
        _ => SourceStatus::CommandFailed,
    })?;
    if output.status == 124 {
        return Err(SourceStatus::TimedOut);
    }
    if !output.success()
        || !output.stderr.trim().is_empty()
        || output.stdout.len() > MAX_OUTPUT_BYTES
        || output.stderr.len() > MAX_OUTPUT_BYTES
    {
        return Err(SourceStatus::CommandFailed);
    }
    Ok(output.stdout)
}

fn parse_uid(text: &str) -> Result<u32, SourceStatus> {
    let text = text.trim();
    if text.is_empty() || !text.bytes().all(|byte| byte.is_ascii_digit()) {
        return Err(SourceStatus::InvalidResponse);
    }
    text.parse().map_err(|_| SourceStatus::InvalidResponse)
}

fn query_hal(
    bridge_path: &str,
    executor: &dyn PrivilegeExecutor,
    target: HalTarget,
    uid: u32,
) -> HalObservation {
    let request = BridgeRequest::MloHalStatus { target };
    let Ok(command) = bridge_command(bridge_path, &request) else {
        return HalObservation::unavailable(HalStatus::InvalidResponse);
    };
    match read_bounded(executor, &command) {
        Ok(text) => decode_hal_response(&text, target, uid),
        Err(SourceStatus::TimedOut) => HalObservation::unavailable(HalStatus::TimedOut),
        Err(_) => HalObservation::unavailable(HalStatus::CommandFailed),
    }
}

fn parse_framework_gate(text: &str) -> Result<CapabilityState, SourceStatus> {
    const KNOWN: &[&str] = &[
        "wifi_softap_acs_supported",
        "wifi_softap_wpa3_sae_supported",
        "wifi_softap_bridged_ap_supported",
        "wifi_softap_bridged_ap_with_sta_supported",
        "wifi_softap_mlo_supported",
    ];
    let mut seen = Vec::new();
    for token in text.lines().map(str::trim).filter(|token| !token.is_empty()) {
        if !KNOWN.contains(&token) || seen.contains(&token) {
            return Err(SourceStatus::InvalidResponse);
        }
        seen.push(token);
    }
    if seen.is_empty() {
        Err(SourceStatus::InvalidResponse)
    } else if seen.contains(&"wifi_softap_mlo_supported") {
        Ok(CapabilityState::Reported)
    } else {
        Ok(CapabilityState::NotReported)
    }
}

fn parse_resources(text: &str) -> Result<FrameworkResources, SourceStatus> {
    const HEADER: &str = "Dump of WifiResourceCache";
    const BEGIN: &str = "WifiResourceCache - resource value Begin ----";
    const END: &str = "WifiResourceCache - resource value End ----";
    let invalid = SourceStatus::InvalidResponse;
    let mut stage = 0;
    let mut header = false;
    let mut max_mlds = None;
    let mut bridged_supported = None;
    for line in text.lines().map(str::trim).filter(|line| !line.is_empty()) {
        if stage == 0 && line == HEADER && !header {
            header = true;
        } else if stage == 0 && line == BEGIN {
            stage = 1;
        } else if stage == 1 && line == END {
            stage = 2;
        } else if stage == 1 {
            let (name, value) = line
                .strip_prefix("Resource Name: ")
                .and_then(|rest| rest.split_once(", value:"))
                .ok_or(invalid)?;
            if name.is_empty()
                || !name
                    .bytes()
                    .all(|byte| byte.is_ascii_alphanumeric() || byte == b'_')
            {
                return Err(invalid);
            }
            let value = value.trim();
            match name {
                "config_wifiSoftApMaxNumberMLDSupported" => {
                    if max_mlds.is_some()
                        || value.is_empty()
                        || !value.bytes().all(|byte| byte.is_ascii_digit())
                    {
                        return Err(invalid);
                    }
                    max_mlds = Some(value.parse::<i32>().map_err(|_| invalid)?);
                }
                "config_wifiBridgedSoftApSupported" => {
                    if bridged_supported.is_some() {
                        return Err(invalid);
                    }
                    bridged_supported = Some(match value {
                        "true" => true,
                        "false" => false,
                        _ => return Err(invalid),
                    });
                }
                _ => {}
            }
        } else {
            return Err(invalid);
        }
    }
    if stage != 2 {
        return Err(invalid);
    }
    Ok(FrameworkResources {
        status: if max_mlds.is_some() && bridged_supported.is_some() {
            SourceStatus::Ok
        } else {
            SourceStatus::Incomplete
        },
        max_mlds,
        bridged_supported,
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::domain::links::MultiLinkRuntime;
    use crate::exec::{Output, mock::MockExecutor};

    const ID: &str = "timeout -k 1 4 sh -c 'id -u'";
    const AP: &str = include_str!("../../tests/fixtures/phy120-iw-dev-ap-without-channel.txt");
    const NO_AP: &str = include_str!("../../tests/fixtures/phy120-iw-dev-no-ap.txt");
    const GATE: &str = include_str!("../../tests/fixtures/phy120-mlo-softap-features-20261023.txt");
    const CACHE: &str = include_str!("../../tests/fixtures/phy120-mlo-resources-20261023-sanitized.txt");
    const WIFI: &str =
        r#"{"schema_version":1,"executor_uid":0,"target":"wifi","status":"observed","interface_version":1}"#;
    const HOSTAPD: &str = r#"{"schema_version":1,"executor_uid":0,"target":"hostapd","status":"observed","interface_version":1}"#;

    fn bounded(command: &str) -> String {
        format!("timeout -k 1 4 sh -c {}", shell_quote(command))
    }

    fn hal_command(target: HalTarget) -> String {
        bounded(&bridge_command("/test.dex", &BridgeRequest::MloHalStatus { target }).expect("command"))
    }

    fn fixture() -> MockExecutor {
        MockExecutor::new()
            .on_ok(ID, "0\n")
            .on_ok(&bounded(SOFTAP_COMMAND), GATE)
            .on_ok(&bounded(RESOURCES_COMMAND), CACHE)
            .on_ok(&hal_command(HalTarget::Wifi), WIFI)
            .on_ok(&hal_command(HalTarget::Hostapd), HOSTAPD)
            .on_ok(&bounded(IW_COMMAND), AP)
    }

    #[test]
    fn all_six_commands_are_fixed_bounded_reads_and_no_runtime_support_is_inferred() {
        let exec = fixture();
        let report = query_mlo_diagnostics("/test.dex", &exec);
        assert_eq!(report.framework_gate.state, CapabilityState::NotReported);
        assert_eq!(report.framework_resources.max_mlds, Some(0));
        assert_eq!(report.framework_resources.bridged_supported, Some(false));
        assert_eq!(
            report.standard_wifi_mlo_api,
            StandardWifiMloApi::VersionRequirementUnmet
        );
        assert_eq!(report.ap_snapshot.ap_interface_count, Some(1));
        assert_eq!(report.ap_mlo_runtime, MultiLinkRuntime::Unknown);
        assert_eq!(report.hbs_runtime, MultiLinkRuntime::Unknown);
        assert_eq!(
            exec.commands(),
            [
                ID.to_string(),
                bounded(SOFTAP_COMMAND),
                bounded(RESOURCES_COMMAND),
                hal_command(HalTarget::Wifi),
                hal_command(HalTarget::Hostapd),
                bounded(IW_COMMAND)
            ]
        );
        let json = serde_json::to_string(&report).expect("JSON");
        for private in ["<redacted>", "02:00:00:00:00:00", "ssid", "passphrase", "stderr"] {
            assert!(!json.contains(private), "{private}");
        }
        assert!(json.len() < 32_768);
    }

    #[test]
    fn observed_version_prerequisite_depends_only_on_wifi_hal_not_other_sources() {
        for version in [1, 2, 3, i32::MAX] {
            let wifi = WIFI.replace(
                "\"interface_version\":1",
                &format!("\"interface_version\":{version}"),
            );
            let exec = MockExecutor::new()
                .on_ok(ID, "0")
                .on_ok(&hal_command(HalTarget::Wifi), &wifi);
            let report = query_mlo_diagnostics("/test.dex", &exec);
            assert_eq!(
                report.standard_wifi_mlo_api,
                if version >= 3 {
                    StandardWifiMloApi::VersionRequirementMet
                } else {
                    StandardWifiMloApi::VersionRequirementUnmet
                }
            );
            assert_eq!(report.framework_gate.status, SourceStatus::CommandFailed);
            assert_eq!(report.hostapd_hal.status, HalStatus::CommandFailed);
            assert_eq!(report.ap_snapshot.ap_interface_count, None);
            assert_eq!(exec.commands().len(), 6);
        }
        let exec = MockExecutor::new().on_ok(ID, "0").on_ok(
            &hal_command(HalTarget::Hostapd),
            &HOSTAPD.replace("\"interface_version\":1", "\"interface_version\":3"),
        );
        assert_eq!(
            query_mlo_diagnostics("/test.dex", &exec).standard_wifi_mlo_api,
            StandardWifiMloApi::Unknown
        );
    }

    #[test]
    fn nonroot_or_unknown_identity_skips_every_data_source() {
        for uid in [1, 1000, 2000, 10123, u32::MAX] {
            let exec = MockExecutor::new().on_ok(ID, &uid.to_string());
            let report = query_mlo_diagnostics("/test.dex", &exec);
            assert_eq!(report.executor_uid, Some(uid));
            assert_eq!(report.identity_status, SourceStatus::Ok);
            assert_eq!(report.framework_gate.state, CapabilityState::RootRequired);
            assert_eq!(report.framework_resources.status, SourceStatus::RootRequired);
            assert_eq!(report.wifi_hal.status, HalStatus::RootRequired);
            assert_eq!(report.hostapd_hal.status, HalStatus::RootRequired);
            assert_eq!(report.standard_wifi_mlo_api, StandardWifiMloApi::RootRequired);
            assert_eq!(report.ap_snapshot.state, LinksState::RootRequired);
            assert_eq!(report.ap_snapshot.ap_interface_count, None);
            assert_eq!(report.ap_snapshot.interfaces, []);
            assert_eq!(exec.commands(), [ID]);
        }
        for text in ["", "uid=0(root)", "0\n2000", "-1", "4294967296", "0.0"] {
            let exec = MockExecutor::new().on_ok(ID, text);
            let report = query_mlo_diagnostics("/test.dex", &exec);
            assert_eq!(report.executor_uid, None);
            assert_eq!(report.identity_status, SourceStatus::InvalidResponse);
            assert_eq!(report.framework_gate.status, SourceStatus::NotQueried);
            assert_eq!(report.framework_resources.status, SourceStatus::NotQueried);
            assert_eq!(report.wifi_hal.status, HalStatus::NotQueried);
            assert_eq!(report.ap_snapshot.status, SourceStatus::NotQueried);
            assert_eq!(report.standard_wifi_mlo_api, StandardWifiMloApi::Unknown);
            assert_eq!(exec.commands(), [ID]);
        }
    }

    #[test]
    fn independent_source_failures_preserve_successful_neighbors_and_timeout_reason() {
        let commands = [
            bounded(SOFTAP_COMMAND),
            bounded(RESOURCES_COMMAND),
            hal_command(HalTarget::Wifi),
            hal_command(HalTarget::Hostapd),
            bounded(IW_COMMAND),
        ];
        let responses = [GATE, CACHE, WIFI, HOSTAPD, AP];
        for failed in 0..commands.len() {
            for (code, source_status, hal_status) in [
                (124, SourceStatus::TimedOut, HalStatus::TimedOut),
                (137, SourceStatus::CommandFailed, HalStatus::CommandFailed),
                (127, SourceStatus::CommandFailed, HalStatus::CommandFailed),
            ] {
                let mut exec = MockExecutor::new().on_ok(ID, "0");
                for (i, command) in commands.iter().enumerate() {
                    exec = if i == failed {
                        exec.on(
                            command,
                            Output {
                                status: code,
                                stderr: "private_error".into(),
                                ..Output::default()
                            },
                        )
                    } else {
                        exec.on_ok(command, responses[i])
                    };
                }
                let report = query_mlo_diagnostics("/test.dex", &exec);
                let statuses = [
                    report.framework_gate.status,
                    report.framework_resources.status,
                    report.ap_snapshot.status,
                ];
                for (i, index) in [0, 1, 4].into_iter().enumerate() {
                    assert_eq!(
                        statuses[i],
                        if index == failed {
                            source_status
                        } else {
                            SourceStatus::Ok
                        }
                    );
                }
                assert_eq!(
                    report.wifi_hal.status,
                    if failed == 2 {
                        hal_status
                    } else {
                        HalStatus::Observed
                    }
                );
                assert_eq!(
                    report.hostapd_hal.status,
                    if failed == 3 {
                        hal_status
                    } else {
                        HalStatus::Observed
                    }
                );
                assert_eq!(exec.commands().len(), 6);
                assert!(
                    !serde_json::to_string(&report)
                        .expect("JSON")
                        .contains("private_error")
                );
            }
        }
    }

    #[test]
    fn untrusted_output_is_bounded_and_stderr_never_becomes_permission_evidence() {
        for output in [
            Output {
                stdout: GATE.into(),
                stderr: "Permission denied private_ssid".into(),
                ..Output::default()
            },
            Output {
                stdout: "x".repeat(MAX_OUTPUT_BYTES + 1),
                ..Output::default()
            },
            Output {
                stderr: " ".repeat(MAX_OUTPUT_BYTES + 1),
                ..Output::default()
            },
        ] {
            let exec = MockExecutor::new()
                .on_ok(ID, "0")
                .on(&bounded(SOFTAP_COMMAND), output);
            let report = query_mlo_diagnostics("/test.dex", &exec);
            assert_eq!(report.framework_gate.status, SourceStatus::CommandFailed);
            assert_eq!(report.framework_gate.state, CapabilityState::Unknown);
            assert!(
                !serde_json::to_string(&report)
                    .expect("JSON")
                    .contains("private_ssid")
            );
        }
        for code in [124, 137, 127] {
            let exec = MockExecutor::new().on(
                ID,
                Output {
                    status: code,
                    ..Output::default()
                },
            );
            let report = query_mlo_diagnostics("/test.dex", &exec);
            assert_eq!(
                report.identity_status,
                if code == 124 {
                    SourceStatus::TimedOut
                } else {
                    SourceStatus::CommandFailed
                }
            );
            assert_eq!(report.framework_gate.status, SourceStatus::NotQueried);
            assert_eq!(exec.commands(), [ID]);
        }
    }

    #[test]
    fn feature_gate_requires_recognized_complete_nonduplicate_tokens() {
        assert_eq!(parse_framework_gate(GATE), Ok(CapabilityState::NotReported));
        assert_eq!(
            parse_framework_gate(&format!("{GATE}wifi_softap_mlo_supported\n")),
            Ok(CapabilityState::Reported)
        );
        for text in [
            "",
            "  \n",
            "Usage: cmd wifi",
            "wifi_softap_unknown",
            "[]",
            "wifi_softap_mlo_supported\nwifi_softap_mlo_supported",
            "wifi_softap_acs_supported\nerror",
        ] {
            assert_eq!(
                parse_framework_gate(text),
                Err(SourceStatus::InvalidResponse),
                "{text}"
            );
        }
    }

    #[test]
    fn cache_observation_retains_missing_selected_values_without_inventing_defaults() {
        let prefix = "Dump of WifiResourceCache\nWifiResourceCache - resource value Begin ----\n";
        let suffix = "WifiResourceCache - resource value End ----\n";
        for (body, max_mlds, bridged, status) in [
            ("", None, None, SourceStatus::Incomplete),
            (
                "Resource Name: config_other, value: \n",
                None,
                None,
                SourceStatus::Incomplete,
            ),
            (
                "Resource Name: config_wifiSoftApMaxNumberMLDSupported, value: 0\n",
                Some(0),
                None,
                SourceStatus::Incomplete,
            ),
            (
                "Resource Name: config_wifiBridgedSoftApSupported, value: false\n",
                None,
                Some(false),
                SourceStatus::Incomplete,
            ),
            (
                "Resource Name: config_wifiSoftApMaxNumberMLDSupported, value: 2147483647\nResource Name: config_wifiBridgedSoftApSupported, value: true\n",
                Some(i32::MAX),
                Some(true),
                SourceStatus::Ok,
            ),
        ] {
            let result = parse_resources(&format!("{prefix}{body}{suffix}")).expect("cache");
            assert_eq!(result.max_mlds, max_mlds);
            assert_eq!(result.bridged_supported, bridged);
            assert_eq!(result.status, status);
        }
        assert_eq!(
            parse_resources(CACHE).expect("captured cache").status,
            SourceStatus::Ok
        );
    }

    #[test]
    fn malformed_or_duplicate_cache_fails_without_retaining_partial_values() {
        let mut variants = vec![
            String::new(),
            "Permission denied".into(),
            format!("{CACHE}{CACHE}"),
            format!("error\n{CACHE}"),
            format!("{CACHE}error"),
        ];
        for (from, to) in [
            ("WifiResourceCache - resource value Begin ----", ""),
            ("WifiResourceCache - resource value End ----", ""),
            (
                "WifiResourceCache - resource value End ----",
                "WifiResourceCache - resource value Begin ----",
            ),
            ("value: 0", "value: -1"),
            ("value: 0", "value: 2147483648"),
            ("value: 0", "value: 1.0"),
            ("value: 0", "value: true"),
            ("value: false", "value: False"),
            ("value: false", "value: 0"),
            ("value: false", "value: "),
            (
                "Resource Name: config_wifiBridgedSoftApSupported, value: false",
                "Resource Name: config_wifiBridgedSoftApSupported, value: false\nResource Name: config_wifiBridgedSoftApSupported, value: false",
            ),
            (
                "Resource Name: config_wifiSoftApMaxNumberMLDSupported, value: 0",
                "Resource Name: config_wifiSoftApMaxNumberMLDSupported, value: 0\nResource Name: config_wifiSoftApMaxNumberMLDSupported, value: 2",
            ),
            ("Resource Name: ", "Resource:"),
        ] {
            variants.push(CACHE.replace(from, to));
        }
        for text in variants {
            assert_eq!(
                parse_resources(&text),
                Err(SourceStatus::InvalidResponse),
                "{text}"
            );
            let exec = MockExecutor::new()
                .on_ok(ID, "0")
                .on_ok(&bounded(RESOURCES_COMMAND), &text);
            let report = query_mlo_diagnostics("/test.dex", &exec);
            assert_eq!(report.framework_resources.status, SourceStatus::InvalidResponse);
            assert_eq!(report.framework_resources.max_mlds, None);
            assert_eq!(report.framework_resources.bridged_supported, None);
        }
    }

    #[test]
    fn ap_snapshot_retains_existing_role_boundaries_and_does_not_claim_nested_links() {
        let nested = "phy#0\n\tInterface ap0\n\t\ttype AP\n\t\tlink 0:\n\t\t\tchannel 36 (5180 MHz), width: 80 MHz, center1: 5210 MHz\n\t\tlink 1:\n\t\t\tchannel 149 (5745 MHz), width: 80 MHz, center1: 5775 MHz\n";
        for (text, state, count) in [
            (AP, LinksState::Observed, 1),
            (NO_AP, LinksState::NoAp, 0),
            (nested, LinksState::Observed, 1),
        ] {
            let exec = MockExecutor::new()
                .on_ok(ID, "0")
                .on_ok(&bounded(IW_COMMAND), text);
            let report = query_mlo_diagnostics("/test.dex", &exec);
            assert_eq!(report.ap_snapshot.state, state);
            assert_eq!(report.ap_snapshot.ap_interface_count, Some(count));
            assert!(
                report
                    .ap_snapshot
                    .interfaces
                    .iter()
                    .all(|interface| interface.frequency_mhz.is_none())
            );
            assert_eq!(report.ap_mlo_runtime, MultiLinkRuntime::Unknown);
        }
        let exec = MockExecutor::new()
            .on_ok(ID, "0")
            .on_ok(&bounded(IW_COMMAND), "phy#0\n");
        let report = query_mlo_diagnostics("/test.dex", &exec);
        assert_eq!(report.ap_snapshot.status, SourceStatus::InvalidResponse);
        assert_eq!(report.ap_snapshot.ap_interface_count, None);
    }

    #[test]
    fn shared_app_report_fixtures_match_actual_orchestrator_semantics() {
        let partial = MockExecutor::new().on_ok(ID, "0")
            .on(&bounded(SOFTAP_COMMAND), Output { status: 124, ..Output::default() })
            .on_ok(&bounded(RESOURCES_COMMAND), "Dump of WifiResourceCache\nWifiResourceCache - resource value Begin ----\nResource Name: config_wifiSoftApMaxNumberMLDSupported, value: 2\nWifiResourceCache - resource value End ----\n")
            .on_ok(&hal_command(HalTarget::Wifi), &WIFI.replace("\"interface_version\":1", "\"interface_version\":3"))
            .on_ok(&hal_command(HalTarget::Hostapd), &HOSTAPD.replace("\"observed\"", "\"service_unavailable\"").replace("\"interface_version\":1", "\"interface_version\":null"))
            .on_ok(&bounded(IW_COMMAND), NO_AP);
        let sources = [
            fixture(),
            partial,
            MockExecutor::new().on_ok(ID, "2000"),
            MockExecutor::new().on_ok(ID, ""),
            MockExecutor::new().on_ok(ID, "4294967295"),
        ];
        let lines: Vec<_> = include_str!("../../tests/fixtures/mlo-diagnostics-reports.jsonl")
            .lines()
            .collect();
        assert_eq!(sources.len(), lines.len());
        for (exec, line) in sources.iter().zip(lines) {
            let actual = serde_json::to_value(query_mlo_diagnostics("/test.dex", exec)).expect("report");
            let expected: serde_json::Value = serde_json::from_str(line).expect("fixture");
            assert_eq!(actual, expected);
        }
    }

    #[test]
    fn special_bridge_paths_remain_one_shell_argument() {
        let exec = MockExecutor::new().on_ok(ID, "0");
        let path = "/data/local/tmp/a'$(touch forbidden).dex";
        let _ = query_mlo_diagnostics(path, &exec);
        let command = bridge_command(
            path,
            &BridgeRequest::MloHalStatus {
                target: HalTarget::Wifi,
            },
        )
        .expect("command");
        assert!(command.contains("-Djava.class.path='/data/local/tmp/a'\\''$(touch forbidden).dex'"));
        assert_eq!(exec.commands()[3], bounded(&command));
    }

    #[test]
    fn typed_timeout_does_not_depend_on_untrusted_error_text() {
        struct TimedExecutor;
        impl PrivilegeExecutor for TimedExecutor {
            fn exec(&self, _: &str) -> Result<Output, ExecError> {
                Err(std::io::Error::new(std::io::ErrorKind::TimedOut, "private_error").into())
            }
            fn name(&self) -> &'static str {
                "timed-test"
            }
        }
        assert_eq!(
            query_mlo_diagnostics("/test.dex", &TimedExecutor).identity_status,
            SourceStatus::TimedOut
        );
    }

    #[test]
    fn maximum_sanitized_ap_snapshot_stays_below_app_json_limit() {
        use std::fmt::Write;
        let mut snapshot = "phy#0\n".to_string();
        for index in 0..32 {
            writeln!(snapshot, "\tInterface ap{index:013}\n\t\ttype AP\n\t\tchannel 36 (5180 MHz), width: 80+80 MHz, center1: 5210 MHz, center2: 5775 MHz").expect("append synthetic interface");
        }
        let exec = MockExecutor::new()
            .on_ok(ID, "0")
            .on_ok(&bounded(IW_COMMAND), &snapshot);
        let report = query_mlo_diagnostics("/test.dex", &exec);
        assert_eq!(report.ap_snapshot.status, SourceStatus::Ok);
        assert_eq!(report.ap_snapshot.ap_interface_count, Some(32));
        assert!(serde_json::to_string(&report).expect("maximum report").len() < 32_768);
    }
}
