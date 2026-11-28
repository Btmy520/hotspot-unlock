//! Bounded, read-only framework/driver capability diagnostics.
//! 中文：有界、只读的 Android 框架与无线驱动能力诊断。
//!
//! Every command runs through the privilege executor and `timeout`. Missing
//! timeout support fails closed. No fallback collects a full `dumpsys` or writes
//! configuration. Reported features are evidence, never activation guarantees.

use crate::domain::capabilities::{
    CapabilityCheck, CapabilityReport, CapabilitySource, CapabilityState, CheckStatus, SixGhzState,
};
use crate::domain::{Band, Bandwidth, RadioProfile};
use crate::exec::PrivilegeExecutor;
#[cfg(test)]
use crate::exec::shell_quote;

use super::{
    OrchestratorError,
    channels::query_channels_without_fallback,
    diagnostics::{BoundedExecutor, query_uid, read_output},
};

const SOFTAP_COMMAND: &str = "cmd wifi get-softap-supported-features";
const WIFI_COMMAND: &str = "cmd wifi get-wifi-supported-features";

/// Collect capability evidence without changing hotspot/radio configuration.
/// 中文：在不修改热点与射频配置的前提下采集框架与驱动能力证据。
///
/// Identity is queried first. A failure stops all other queries. Non-root
/// executors only query public framework features. Commands have a 4-second
/// deadline and a 1-second forced termination grace period; unavailable `timeout`
/// is a failure, never a reason to run an unbounded command. No raw command
/// output, MAC address, SSID, credential or serial is included in the report.
#[must_use]
pub fn query_capabilities(bridge_path: &str, executor: &dyn PrivilegeExecutor) -> CapabilityReport {
    let bounded = BoundedExecutor(executor);
    let mut report = CapabilityReport::default();
    let identity = query_uid(&bounded);
    let uid = match identity {
        Ok(uid) => {
            report.executor_uid = Some(uid);
            record(&mut report, CapabilitySource::Identity, CheckStatus::Ok);
            uid
        }
        Err(status) => {
            record(&mut report, CapabilitySource::Identity, status);
            for source in [
                CapabilitySource::SoftapFeatures,
                CapabilitySource::WifiFeatures,
                CapabilitySource::DriverInterfaces,
                CapabilitySource::SixGhzSap,
            ] {
                record(&mut report, source, CheckStatus::NotQueried);
            }
            return report;
        }
    };

    let softap = read_output(&bounded, SOFTAP_COMMAND).and_then(|text| parse_softap_features(&text));
    match softap {
        Ok(()) => {
            record(&mut report, CapabilitySource::SoftapFeatures, CheckStatus::Ok);
        }
        Err(status) => record(&mut report, CapabilitySource::SoftapFeatures, status),
    }
    let wifi = read_output(&bounded, WIFI_COMMAND).and_then(|text| parse_wifi_features(&text));
    match wifi {
        Ok((mlo, bridged, dbs)) => {
            report.softap_mlo = mlo;
            report.bridged_ap = bridged;
            report.dbs = dbs;
            record(&mut report, CapabilitySource::WifiFeatures, CheckStatus::Ok);
        }
        Err(status) => record(&mut report, CapabilitySource::WifiFeatures, status),
    }

    if uid != 0 {
        report.driver_dual_ap = CapabilityState::RootRequired;
        report.six_ghz.state = SixGhzState::RootRequired;
        record(
            &mut report,
            CapabilitySource::DriverInterfaces,
            CheckStatus::RootRequired,
        );
        record(
            &mut report,
            CapabilitySource::SixGhzSap,
            CheckStatus::RootRequired,
        );
        return report;
    }

    match read_output(&bounded, "iw phy").and_then(|text| parse_driver_combinations(&text)) {
        Ok(state) => {
            report.driver_dual_ap = state;
            record(&mut report, CapabilitySource::DriverInterfaces, CheckStatus::Ok);
        }
        Err(status) => record(&mut report, CapabilitySource::DriverInterfaces, status),
    }
    query_six_ghz(&mut report, bridge_path, &bounded);
    report
}

fn record(report: &mut CapabilityReport, source: CapabilitySource, status: CheckStatus) {
    report.checks.push(CapabilityCheck { source, status });
}

fn query_six_ghz(report: &mut CapabilityReport, bridge_path: &str, executor: &dyn PrivilegeExecutor) {
    let profile = RadioProfile {
        band: Band::B6G,
        bandwidth: Bandwidth::W20,
        ..RadioProfile::default()
    };
    match query_channels_without_fallback(profile, bridge_path, executor) {
        Ok(channels) => {
            report.six_ghz.state = if channels.is_empty() {
                SixGhzState::NoChannels
            } else {
                SixGhzState::ChannelsReported
            };
            report.six_ghz.channels = channels;
            record(report, CapabilitySource::SixGhzSap, CheckStatus::Ok);
        }
        Err(error) => {
            let status = if matches!(error, OrchestratorError::Exec(_)) {
                CheckStatus::CommandFailed
            } else {
                CheckStatus::InvalidResponse
            };
            record(report, CapabilitySource::SixGhzSap, status);
        }
    }
}

fn evidence(present: bool) -> CapabilityState {
    if present {
        CapabilityState::Reported
    } else {
        CapabilityState::NotReported
    }
}

fn parse_softap_features(text: &str) -> Result<(), CheckStatus> {
    // Android documents one exact feature token per line. Help output, errors
    // with exit 0 and an empty response must not be mistaken for missing bits.
    const KNOWN: &[&str] = &[
        "wifi_softap_acs_supported",
        "wifi_softap_wpa3_sae_supported",
        "wifi_softap_bridged_ap_supported",
        "wifi_softap_bridged_ap_with_sta_supported",
        "wifi_softap_mlo_supported",
    ];
    let tokens: Vec<_> = text
        .lines()
        .map(str::trim)
        .filter(|line| !line.is_empty())
        .collect();
    if tokens.is_empty() || tokens.iter().any(|token| !KNOWN.contains(token)) {
        return Err(CheckStatus::InvalidResponse);
    }
    Ok(())
}

fn parse_wifi_features(
    text: &str,
) -> Result<(CapabilityState, CapabilityState, CapabilityState), CheckStatus> {
    let body = text
        .trim()
        .strip_prefix('[')
        .and_then(|text| text.strip_suffix(']'))
        .filter(|text| !text.trim().is_empty())
        .ok_or(CheckStatus::InvalidResponse)?;
    let tokens: Vec<_> = body.split(',').map(str::trim).collect();
    if tokens.iter().any(|token| {
        !token.strip_prefix("WIFI_FEATURE_").is_some_and(|name| {
            !name.is_empty()
                && name
                    .bytes()
                    .all(|byte| byte.is_ascii_uppercase() || byte.is_ascii_digit() || byte == b'_')
        })
    }) {
        return Err(CheckStatus::InvalidResponse);
    }
    Ok((
        evidence(tokens.contains(&"WIFI_FEATURE_SOFTAP_MLO")),
        evidence(tokens.contains(&"WIFI_FEATURE_BRIDGED_AP")),
        evidence(tokens.contains(&"WIFI_FEATURE_DUAL_BAND_SIMULTANEOUS")),
    ))
}

fn parse_driver_combinations(text: &str) -> Result<CapabilityState, CheckStatus> {
    let phys = text
        .trim()
        .strip_prefix("Wiphy ")
        .ok_or(CheckStatus::InvalidResponse)?;
    let mut unknown = false;
    for phy in phys.split("\nWiphy ") {
        match parse_phy_combinations(phy) {
            Ok(true) => return Ok(CapabilityState::Reported),
            Ok(false) => {}
            Err(_) => unknown = true,
        }
    }
    if unknown {
        Err(CheckStatus::InvalidResponse)
    } else {
        Ok(CapabilityState::NotReported)
    }
}

fn parse_phy_combinations(phy: &str) -> Result<bool, CheckStatus> {
    let mut lines = phy.lines();
    if lines.next().is_none_or(|name| name.trim().is_empty()) {
        return Err(CheckStatus::InvalidResponse);
    }
    let header = lines
        .find(|line| line.trim() == "valid interface combinations:")
        .ok_or(CheckStatus::InvalidResponse)?;
    let indent = indentation(header);
    let mut combinations = Vec::new();
    let mut current = String::new();
    for line in lines {
        if line.trim().is_empty() {
            continue;
        }
        if indentation(line) <= indent {
            break;
        }
        if let Some(start) = line.trim().strip_prefix('*') {
            if !current.is_empty() {
                combinations.push(std::mem::take(&mut current));
            }
            current.push_str(start.trim());
        } else if current.is_empty() {
            return Err(CheckStatus::InvalidResponse);
        } else {
            current.push(' ');
            current.push_str(line.trim());
        }
    }
    if !current.is_empty() {
        combinations.push(current);
    }
    if combinations.is_empty() {
        return Err(CheckStatus::InvalidResponse);
    }
    let mut reported = false;
    for combination in combinations {
        reported |= parse_combination(&combination)?;
    }
    Ok(reported)
}

fn indentation(line: &str) -> usize {
    line.len() - line.trim_start().len()
}

// Parse every constraint in a single combination. Never combine AP limits,
// total limits or channel limits across separate combinations or PHY devices.
fn parse_combination(combination: &str) -> Result<bool, CheckStatus> {
    let (mut groups, totals) = combination
        .split_once("total <=")
        .ok_or(CheckStatus::InvalidResponse)?;
    let mut ap_limit = None;
    let mut group_count = 0;
    while !groups.trim().is_empty() {
        let rest = groups
            .trim()
            .strip_prefix("#{")
            .ok_or(CheckStatus::InvalidResponse)?;
        let (modes, rest) = rest.split_once('}').ok_or(CheckStatus::InvalidResponse)?;
        let rest = rest
            .trim()
            .strip_prefix("<=")
            .ok_or(CheckStatus::InvalidResponse)?;
        let (limit, rest) = read_limit(rest)?;
        groups = rest
            .trim()
            .strip_prefix(',')
            .ok_or(CheckStatus::InvalidResponse)?;
        if modes.split(',').any(|mode| mode.trim() == "AP") {
            ap_limit = Some(ap_limit.map_or(limit, |old: u16| old.min(limit)));
        }
        group_count += 1;
    }
    let (total, rest) = read_limit(totals)?;
    let rest = rest
        .trim()
        .strip_prefix(',')
        .ok_or(CheckStatus::InvalidResponse)?;
    let rest = rest
        .trim()
        .strip_prefix("#channels <=")
        .ok_or(CheckStatus::InvalidResponse)?;
    let (channels, rest) = read_limit(rest)?;
    // iw may append additional constraints (e.g. matching beacon intervals).
    if group_count == 0 || (!rest.trim().is_empty() && !rest.trim().starts_with(',')) {
        return Err(CheckStatus::InvalidResponse);
    }
    Ok(ap_limit.is_some_and(|limit| limit >= 2) && total >= 2 && channels >= 2)
}

fn read_limit(text: &str) -> Result<(u16, &str), CheckStatus> {
    let text = text.trim_start();
    let digits = text.bytes().take_while(u8::is_ascii_digit).count();
    let (number, rest) = text.split_at(digits);
    let limit = number.parse::<u16>().map_err(|_| CheckStatus::InvalidResponse)?;
    Ok((limit, rest))
}

#[cfg(test)]
mod tests {
    use super::super::diagnostics::MAX_OUTPUT_BYTES;
    use super::*;
    use crate::exec::{Output, mock::MockExecutor};

    const SOFTAP: &str = include_str!("../../tests/fixtures/phy120-softap-features.txt");
    const WIFI: &str = include_str!("../../tests/fixtures/phy120-wifi-features.txt");
    const PHY: &str = include_str!("../../tests/fixtures/phy120-interface-combinations.txt");

    fn command_prefix(command: &str) -> String {
        format!("timeout -k 1 4 sh -c {}", shell_quote(command))
    }

    fn features(uid: &str) -> MockExecutor {
        MockExecutor::new()
            .on_ok(&command_prefix("id -u"), uid)
            .on_ok(&command_prefix(SOFTAP_COMMAND), SOFTAP)
            .on_ok(&command_prefix(WIFI_COMMAND), WIFI)
    }

    fn bridge_prefix() -> &'static str {
        "timeout -k 1 4 sh -c 'app_process "
    }

    #[test]
    fn real_samples_distinguish_framework_from_driver_evidence() {
        let exec = features("0\n")
            .on_ok(&command_prefix("iw phy"), PHY)
            .on_ok(bridge_prefix(), "[]");
        let report = query_capabilities("/test.dex", &exec);
        assert_eq!(report.schema_version, 1);
        assert_eq!(report.executor_uid, Some(0));
        assert_eq!(report.softap_mlo, CapabilityState::NotReported);
        assert_eq!(report.bridged_ap, CapabilityState::NotReported);
        assert_eq!(report.dbs, CapabilityState::Reported);
        assert_eq!(report.driver_dual_ap, CapabilityState::Reported);
        assert_eq!(report.six_ghz.state, SixGhzState::NoChannels);
        assert!(report.checks.iter().all(|check| check.status == CheckStatus::Ok));
        let json = serde_json::to_value(&report).expect("report JSON");
        assert_eq!(json["ap_mlo_control"], "not_implemented");
        assert_eq!(json["hbs_control"], "not_implemented");
        assert_eq!(exec.commands().len(), 5);
        assert!(
            exec.commands()
                .iter()
                .all(|command| command.starts_with("timeout -k 1 4 sh -c "))
        );
        assert!(exec.commands().iter().all(|command| !command.contains("dumpsys")));
    }

    #[test]
    fn missing_timeout_denied_or_invalid_identity_stops_all_other_queries() {
        for output in [
            Output {
                status: 127,
                stderr: "timeout: not found".into(),
                ..Output::default()
            },
            Output {
                status: 124,
                ..Output::default()
            },
            Output {
                status: 1,
                stderr: "Permission denied".into(),
                ..Output::default()
            },
            Output {
                stdout: "uid=0(root)".into(),
                ..Output::default()
            },
            Output {
                stdout: "0\n2000\n".into(),
                ..Output::default()
            },
            Output {
                stdout: "+0".into(),
                ..Output::default()
            },
            Output::default(),
        ] {
            let exec = MockExecutor::new().on(&command_prefix("id -u"), output);
            let report = query_capabilities("/test.dex", &exec);
            assert_eq!(report.executor_uid, None);
            assert_eq!(report.softap_mlo, CapabilityState::Unknown);
            assert_eq!(report.driver_dual_ap, CapabilityState::Unknown);
            assert_eq!(report.six_ghz.state, SixGhzState::Unknown);
            assert!(
                report.checks[1..]
                    .iter()
                    .all(|check| check.status == CheckStatus::NotQueried)
            );
            assert_eq!(exec.commands().len(), 1);
        }
    }

    #[test]
    fn non_root_never_runs_driver_or_sap_queries() {
        for uid in ["1000", "2000", "10123"] {
            let exec = features(uid);
            let report = query_capabilities("/test.dex", &exec);
            assert_eq!(report.driver_dual_ap, CapabilityState::RootRequired);
            assert_eq!(report.six_ghz.state, SixGhzState::RootRequired);
            assert_eq!(report.six_ghz.channels, [] as [u8; 0]);
            assert_eq!(exec.commands().len(), 3);
            assert!(
                exec.commands()
                    .iter()
                    .all(|command| !command.contains("iw phy") && !command.contains("app_process"))
            );
        }
    }

    #[test]
    fn softap_and_wifi_commands_fail_independently_and_bits_are_exact() {
        let exec = MockExecutor::new()
            .on_ok(&command_prefix("id -u"), "2000")
            .on_ok(&command_prefix(SOFTAP_COMMAND), "Permission denied")
            .on_ok(
                &command_prefix(WIFI_COMMAND),
                "[WIFI_FEATURE_SOFTAP_MLO, WIFI_FEATURE_BRIDGED_AP, WIFI_FEATURE_DUAL_BAND_SIMULTANEOUS]",
            );
        let report = query_capabilities("/test.dex", &exec);
        assert_eq!(report.softap_mlo, CapabilityState::Reported);
        assert_eq!(report.bridged_ap, CapabilityState::Reported);
        assert_eq!(report.dbs, CapabilityState::Reported);
        assert_eq!(report.checks[1].status, CheckStatus::InvalidResponse);
        let exec = MockExecutor::new()
            .on_ok(&command_prefix("id -u"), "2000")
            .on_ok(
                &command_prefix(SOFTAP_COMMAND),
                "wifi_softap_mlo_supported\nwifi_softap_bridged_ap_supported\n",
            )
            .on(
                &command_prefix(WIFI_COMMAND),
                Output {
                    status: 1,
                    stdout: WIFI.into(),
                    ..Output::default()
                },
            );
        let report = query_capabilities("/test.dex", &exec);
        assert_eq!(report.softap_mlo, CapabilityState::Unknown);
        assert_eq!(report.bridged_ap, CapabilityState::Unknown);
        assert_eq!(report.dbs, CapabilityState::Unknown);
        assert_eq!(report.checks[2].status, CheckStatus::CommandFailed);
        assert_eq!(
            parse_wifi_features(
                "[WIFI_FEATURE_MULTIPLE_MLD_ON_SAP, WIFI_FEATURE_BRIDGED_AP_WITH_STA, WIFI_FEATURE_DUAL_BAND_SIMULTANEOUS_EXTRA]"
            ),
            Ok((
                CapabilityState::NotReported,
                CapabilityState::NotReported,
                CapabilityState::NotReported
            ))
        );
    }

    #[test]
    fn help_exit_zero_errors_empty_and_unrecognized_feature_formats_are_unknown() {
        for text in [
            "",
            "\n",
            "Permission denied",
            "Unknown command",
            "java.lang.SecurityException: secret",
            "get-softap-supported-features\n    Prints wifi_softap_mlo_supported",
            "wifi_softap_acs_supported\nError: unavailable",
            "wifi_softap_future_supported",
        ] {
            assert!(parse_softap_features(text).is_err(), "{text}");
        }
        for text in [
            "",
            "[]",
            "[ ]",
            "[WIFI_FEATURE_INFRA,]",
            "WIFI_FEATURE_INFRA",
            "[WIFI_FEATURE_INFRA]\nPermission denied",
            "[WIFI_FEATURE_INFRA, ERROR]",
            "Usage: [WIFI_FEATURE_DUAL_BAND_SIMULTANEOUS]",
        ] {
            assert!(parse_wifi_features(text).is_err(), "{text}");
        }
        assert_eq!(
            parse_wifi_features("[WIFI_FEATURE_INFRA]"),
            Ok((
                CapabilityState::NotReported,
                CapabilityState::NotReported,
                CapabilityState::NotReported
            ))
        );
    }

    #[test]
    fn dual_ap_constraints_must_come_from_one_combination_and_one_phy() {
        let split_combination = "Wiphy phy0\n\tvalid interface combinations:\n\t\t* #{ AP } <= 2, total <= 2, #channels <= 1\n\t\t* #{ managed } <= 2, total <= 2, #channels <= 2\n";
        assert_eq!(
            parse_driver_combinations(split_combination),
            Ok(CapabilityState::NotReported)
        );
        let split_phy = "Wiphy phy0\n\tvalid interface combinations:\n\t\t* #{ AP } <= 2, total <= 2, #channels <= 1\nWiphy phy1\n\tvalid interface combinations:\n\t\t* #{ AP } <= 1, total <= 2, #channels <= 2\n";
        assert_eq!(
            parse_driver_combinations(split_phy),
            Ok(CapabilityState::NotReported)
        );
        assert_eq!(
            parse_driver_combinations(&format!("{split_phy}{PHY}")),
            Ok(CapabilityState::Reported)
        );
        assert_eq!(
            parse_driver_combinations(&format!("Wiphy phy9\n\tunknown\n{PHY}")),
            Ok(CapabilityState::Reported)
        );
        assert!(parse_driver_combinations(&format!("{split_phy}Wiphy phy9\n\tunknown\n")).is_err());
        assert!(!parse_combination("#{ AP } <= 2, total <= 1, #channels <= 2").expect("valid"));
        assert!(!parse_combination("#{ AP/VLAN } <= 2, total <= 2, #channels <= 2").expect("valid"));
    }

    #[test]
    fn missing_truncated_and_malformed_driver_data_remain_unknown() {
        for text in [
            "",
            "Permission denied",
            "Usage: iw phy",
            "Wiphy phy0\n",
            "Wiphy phy0\n\tvalid interface combinations:\n",
            "Wiphy phy0\n\tvalid interface combinations:\n\t\t* #{ AP } <= 2,\n",
            "Wiphy phy0\n\tvalid interface combinations:\n\t\t* #{ AP } <= x, total <= 2, #channels <= 2\n",
            "Wiphy phy0\n\tvalid interface combinations:\n\tOther section:\n\t\t* #{ AP } <= 2, total <= 2, #channels <= 2\n",
        ] {
            assert!(parse_driver_combinations(text).is_err(), "{text}");
        }
    }

    #[test]
    fn six_ghz_reads_current_twenty_mhz_sap_primaries_only() {
        let exec = features("0").on_ok(bridge_prefix(), "[5935,5955,5975,7115,5976,5180,5975]");
        let report = query_capabilities("/test.dex", &exec);
        assert_eq!(report.six_ghz.state, SixGhzState::ChannelsReported);
        assert_eq!(report.six_ghz.channels, [1, 2, 5, 233]);
        assert_eq!(report.driver_dual_ap, CapabilityState::Unknown);
        assert!(
            exec.commands()
                .last()
                .expect("bridge query")
                .contains(r#""scanner_band":8"#)
        );
    }

    #[test]
    fn unavailable_sap_api_does_not_collect_full_dump_or_invent_channels() {
        for response in [
            r#"{"unsupported":true}"#,
            r#"{"unsupported":false}"#,
            "Permission denied",
            "",
            "[ERROR] secret",
        ] {
            let exec = features("0").on_ok(bridge_prefix(), response);
            let report = query_capabilities("/test.dex", &exec);
            assert_eq!(report.six_ghz.state, SixGhzState::Unknown);
            assert_eq!(report.six_ghz.channels, [] as [u8; 0]);
            assert_eq!(exec.commands().len(), 5);
            assert!(exec.commands().iter().all(|command| !command.contains("dumpsys")));
            let json = serde_json::to_string(&report).expect("JSON");
            assert!(!json.contains("secret"));
            assert!(!json.contains("Permission denied"));
        }
    }

    #[test]
    fn stderr_even_with_success_and_oversized_responses_fail_closed() {
        for output in [
            Output {
                stdout: WIFI.into(),
                stderr: "Permission denied: private details".into(),
                ..Output::default()
            },
            Output {
                stdout: "x".repeat(MAX_OUTPUT_BYTES + 1),
                ..Output::default()
            },
        ] {
            let exec = MockExecutor::new()
                .on_ok(&command_prefix("id -u"), "2000")
                .on(&command_prefix(WIFI_COMMAND), output);
            let report = query_capabilities("/test.dex", &exec);
            assert_eq!(report.softap_mlo, CapabilityState::Unknown);
            assert_eq!(report.checks[2].status, CheckStatus::CommandFailed);
            let json = serde_json::to_string(&report).expect("JSON");
            assert!(!json.contains("private details"));
            assert!(json.len() < MAX_OUTPUT_BYTES);
        }
    }

    #[test]
    fn bridge_path_is_shell_quoted_inside_bounded_command() {
        let exec = features("0").on_ok(bridge_prefix(), "[]");
        let path = "/tmp/bridge'; echo marker; #.dex";
        let _report = query_capabilities(path, &exec);
        let bridge = super::super::bridge::bridge_command(
            path,
            &super::super::BridgeRequest::Channels { scanner_band: 8 },
        )
        .expect("bridge command");
        assert_eq!(
            exec.commands().last().expect("last query"),
            &command_prefix(&bridge)
        );
    }
}
