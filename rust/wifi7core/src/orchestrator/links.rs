//! One Root-only, manually requested AP-interface observation; never a radio write.
//! 中文：单次仅限 Root、手动触发的 AP 接口快照观测，绝不写入任何射频配置。

use crate::domain::capabilities::CheckStatus;
use crate::domain::links::{LinksCheck, LinksReport, LinksSource, LinksState, parse_ap_interfaces};
use crate::exec::PrivilegeExecutor;

use super::diagnostics::{BoundedExecutor, query_uid, read_output};

/// Observe current AP-role interfaces without inferring MLO/HBS or starting a hotspot.
/// 中文：仅观测当前处于 AP 角色的网络接口，不推断 MLO/HBS 能力也不启动热点。
///
/// Two bounded commands verify UID 0 then query `iw dev`. Each has a four-second
/// deadline and one-second termination grace. Non-root or unknown identity skips
/// the driver query. A missing timeout, oversized response or malformed snapshot
/// remains unknown. No dumps, capability queries, polling or configuration writes
/// are performed; only whitelisted fields reach the report.
#[must_use]
pub fn query_links(executor: &dyn PrivilegeExecutor) -> LinksReport {
    let bounded = BoundedExecutor(executor);
    let mut report = LinksReport::default();
    match query_uid(&bounded) {
        Ok(uid) => {
            report.executor_uid = Some(uid);
            record(&mut report, LinksSource::Identity, CheckStatus::Ok);
            if uid != 0 {
                report.state = LinksState::RootRequired;
                record(&mut report, LinksSource::IwDev, CheckStatus::RootRequired);
                return report;
            }
        }
        Err(status) => {
            record(&mut report, LinksSource::Identity, status);
            record(&mut report, LinksSource::IwDev, CheckStatus::NotQueried);
            return report;
        }
    }
    let observed = read_output(&bounded, "iw dev").and_then(|text| parse_ap_interfaces(&text));
    match observed {
        Ok(interfaces) => {
            report.state = if interfaces.is_empty() {
                LinksState::NoAp
            } else {
                LinksState::Observed
            };
            report.ap_interface_count = Some(interfaces.len());
            report.interfaces = interfaces;
            record(&mut report, LinksSource::IwDev, CheckStatus::Ok);
        }
        Err(status) => record(&mut report, LinksSource::IwDev, status),
    }
    report
}

fn record(report: &mut LinksReport, source: LinksSource, status: CheckStatus) {
    report.checks.push(LinksCheck { source, status });
}

#[cfg(test)]
mod tests {
    use super::super::diagnostics::MAX_OUTPUT_BYTES;
    use super::*;
    use crate::domain::links::MultiLinkRuntime;
    use crate::exec::{Output, mock::MockExecutor};

    const ID: &str = "timeout -k 1 4 sh -c 'id -u'";
    const IW: &str = "timeout -k 1 4 sh -c 'iw dev'";
    const AP: &str = include_str!("../../tests/fixtures/phy120-iw-dev-ap-without-channel.txt");
    const NO_AP: &str = include_str!("../../tests/fixtures/phy120-iw-dev-no-ap.txt");

    #[test]
    fn only_two_bounded_read_only_commands_are_used_and_runtime_claims_stay_unknown() {
        for (snapshot, state, count) in [(AP, LinksState::Observed, 1), (NO_AP, LinksState::NoAp, 0)] {
            let exec = MockExecutor::new().on_ok(ID, "0\n").on_ok(IW, snapshot);
            let report = query_links(&exec);
            assert_eq!(report.executor_uid, Some(0));
            assert_eq!(report.state, state);
            assert_eq!(report.ap_interface_count, Some(count));
            assert_eq!(report.ap_mlo_runtime, MultiLinkRuntime::Unknown);
            assert_eq!(report.hbs_runtime, MultiLinkRuntime::Unknown);
            assert_eq!(exec.commands(), [ID, IW]);
            assert!(report.checks.iter().all(|check| check.status == CheckStatus::Ok));
            let json = serde_json::to_value(report).expect("report JSON");
            assert_eq!(json["schema_version"], 1);
            assert_eq!(json["ap_mlo_runtime"], "unknown");
            assert_eq!(json["hbs_runtime"], "unknown");
        }
    }

    #[test]
    fn identity_failure_or_nonroot_never_runs_iw() {
        for output in [
            Output {
                status: 127,
                stderr: "timeout not found".into(),
                ..Output::default()
            },
            Output {
                status: 124,
                ..Output::default()
            },
            Output {
                stdout: "0".into(),
                stderr: "Permission denied".into(),
                ..Output::default()
            },
            Output {
                stdout: "uid=0(root)".into(),
                ..Output::default()
            },
            Output {
                stdout: "0\n2000".into(),
                ..Output::default()
            },
            Output::default(),
        ] {
            let exec = MockExecutor::new().on(ID, output);
            let report = query_links(&exec);
            assert_eq!(report.executor_uid, None);
            assert_eq!(report.state, LinksState::Unknown);
            assert_eq!(report.ap_interface_count, None);
            assert_eq!(report.interfaces, []);
            assert_eq!(report.checks[1].status, CheckStatus::NotQueried);
            assert_eq!(exec.commands(), [ID]);
        }
        for uid in ["1000", "2000", "10123"] {
            let exec = MockExecutor::new().on_ok(ID, uid);
            let report = query_links(&exec);
            assert_eq!(report.state, LinksState::RootRequired);
            assert_eq!(report.ap_interface_count, None);
            assert_eq!(report.interfaces, []);
            assert_eq!(report.checks[1].status, CheckStatus::RootRequired);
            assert_eq!(exec.commands(), [ID]);
        }
    }

    #[test]
    fn command_failure_is_distinct_from_no_ap_and_raw_errors_never_escape() {
        for output in [
            Output {
                status: 1,
                stdout: AP.into(),
                stderr: "private-error".into(),
            },
            Output {
                status: 124,
                ..Output::default()
            },
            Output {
                stdout: AP.into(),
                stderr: "private-error".into(),
                ..Output::default()
            },
            Output {
                stdout: "x".repeat(MAX_OUTPUT_BYTES + 1),
                ..Output::default()
            },
        ] {
            let exec = MockExecutor::new().on_ok(ID, "0").on(IW, output);
            let report = query_links(&exec);
            assert_eq!(report.state, LinksState::Unknown);
            assert_eq!(report.ap_interface_count, None);
            assert_eq!(report.interfaces, []);
            assert_eq!(report.checks[1].status, CheckStatus::CommandFailed);
            assert!(
                !serde_json::to_string(&report)
                    .expect("JSON")
                    .contains("private-error")
            );
        }
    }

    #[test]
    fn exit_zero_errors_empty_and_incomplete_text_remain_unknown() {
        for output in [
            "",
            "Permission denied",
            "Usage: iw dev",
            "phy#0\n\tInterface ap0\n",
            "phy#0\n",
            "phy#0\n\tInterface ap0\n\t\ttype AP\nphy#1\n",
        ] {
            let exec = MockExecutor::new().on_ok(ID, "0").on_ok(IW, output);
            let report = query_links(&exec);
            assert_eq!(report.state, LinksState::Unknown);
            assert_eq!(report.ap_interface_count, None);
            assert_eq!(report.interfaces, []);
            assert_eq!(report.checks[1].status, CheckStatus::InvalidResponse);
        }
    }
}
