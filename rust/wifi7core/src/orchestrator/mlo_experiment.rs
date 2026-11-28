//! Local Root gate around pure MLO planning and independent, read-only preflight.
//! 中文：本地 Root 门控下的纯 MLO 双链路规划与独立只读预检编排。

use crate::domain::mlo_experiment::{
    MloExperimentError, MloExperimentOperation, MloExperimentPlan, MloExperimentReport, MloExperimentRequest,
    MloExperimentStatus, MloPreflight, plan_mlo_experiment,
};
use crate::exec::PrivilegeExecutor;

use super::mlo_preflight::collect_preflight;

/// Produce a read-only plan or preflight on the device running this process.
/// 中文：在当前运行设备上生成只读双链路 MLO 规划或预检报告。
///
/// `local_execution` must be false for a remote executor: kernel netlink and Binder
/// observations must describe the same device. Effective UID zero is mandatory
/// for both operations and is checked before any device observations. Neither
/// operation changes the hotspot, creates a link, or implements recovery.
#[must_use]
pub fn execute_mlo_experiment(
    operation: MloExperimentOperation,
    request: MloExperimentRequest,
    bridge_path: &str,
    executor: &dyn PrivilegeExecutor,
    local_execution: bool,
) -> MloExperimentReport {
    // SAFETY: geteuid has no arguments and does not mutate process state.
    let effective_uid = unsafe { libc::geteuid() };
    execute_with_preflight(operation, request, local_execution, effective_uid, |plan| {
        collect_preflight(plan, bridge_path, executor)
    })
}

fn execute_with_preflight(
    operation: MloExperimentOperation,
    request: MloExperimentRequest,
    local_execution: bool,
    effective_uid: u32,
    collect: impl FnOnce(&MloExperimentPlan) -> MloPreflight,
) -> MloExperimentReport {
    if !local_execution {
        return failed_report(operation, MloExperimentError::LocalExecutionRequired);
    }
    if effective_uid != 0 {
        return failed_report(operation, MloExperimentError::RootRequired);
    }
    let plan = match plan_mlo_experiment(request) {
        Ok(plan) => plan,
        Err(error) => return failed_report(operation, error),
    };
    let preflight = match operation {
        MloExperimentOperation::Plan => None,
        MloExperimentOperation::Preflight => Some(collect(&plan)),
    };
    MloExperimentReport {
        schema_version: 1,
        operation,
        status: match operation {
            MloExperimentOperation::Plan => MloExperimentStatus::Planned,
            MloExperimentOperation::Preflight => MloExperimentStatus::PreflightComplete,
        },
        read_only: true,
        activation_supported: false,
        error: None,
        plan: Some(plan),
        preflight,
    }
}

fn failed_report(operation: MloExperimentOperation, error: MloExperimentError) -> MloExperimentReport {
    MloExperimentReport {
        schema_version: 1,
        operation,
        status: match error {
            MloExperimentError::RootRequired => MloExperimentStatus::RootRequired,
            MloExperimentError::LocalExecutionRequired => MloExperimentStatus::LocalExecutionRequired,
            MloExperimentError::InvalidChannel
            | MloExperimentError::InvalidWidth
            | MloExperimentError::OverlappingLinks => MloExperimentStatus::InvalidRequest,
        },
        read_only: true,
        activation_supported: false,
        error: Some(error),
        plan: None,
        preflight: None,
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::domain::mlo_experiment::{
        MloLinkRequest, MloObservationStatus, MloPhyObservation, MloRequestedChannels,
    };

    fn request() -> MloExperimentRequest {
        MloExperimentRequest {
            link_a: MloLinkRequest {
                primary_channel: 36,
                width_mhz: 160,
            },
            link_b: MloLinkRequest {
                primary_channel: 149,
                width_mhz: 80,
            },
        }
    }

    fn no_reads(_: &MloExperimentPlan) -> MloPreflight {
        panic!("no observations may occur behind a gate or during pure planning")
    }

    #[test]
    fn local_and_root_gates_skip_all_observations_for_both_operations() {
        for operation in [MloExperimentOperation::Plan, MloExperimentOperation::Preflight] {
            for uid in [0, 1000, 2000, u32::MAX] {
                let remote = execute_with_preflight(operation, request(), false, uid, no_reads);
                assert_eq!(remote.error, Some(MloExperimentError::LocalExecutionRequired));
                assert_eq!(remote.status, MloExperimentStatus::LocalExecutionRequired);
                assert!(remote.plan.is_none() && remote.preflight.is_none());
                if uid != 0 {
                    let nonroot = execute_with_preflight(operation, request(), true, uid, no_reads);
                    assert_eq!(nonroot.error, Some(MloExperimentError::RootRequired));
                    assert_eq!(nonroot.status, MloExperimentStatus::RootRequired);
                    assert!(nonroot.plan.is_none() && nonroot.preflight.is_none());
                }
            }
        }
    }

    #[test]
    fn invalid_geometry_is_rejected_before_any_device_read() {
        for (link_b, expected) in [
            (
                MloLinkRequest {
                    primary_channel: 64,
                    width_mhz: 20,
                },
                MloExperimentError::OverlappingLinks,
            ),
            (
                MloLinkRequest {
                    primary_channel: 0,
                    width_mhz: 80,
                },
                MloExperimentError::InvalidChannel,
            ),
            (
                MloLinkRequest {
                    primary_channel: 149,
                    width_mhz: 100,
                },
                MloExperimentError::InvalidWidth,
            ),
        ] {
            let invalid = MloExperimentRequest { link_b, ..request() };
            let report =
                execute_with_preflight(MloExperimentOperation::Preflight, invalid, true, 0, no_reads);
            assert_eq!(report.error, Some(expected));
            assert_eq!(report.status, MloExperimentStatus::InvalidRequest);
            assert!(report.plan.is_none() && report.preflight.is_none());
            assert!(report.read_only && !report.activation_supported);
        }
    }

    #[test]
    fn pure_plan_never_reads_or_claims_activation_and_serializes_explicit_nulls() {
        let report = execute_with_preflight(MloExperimentOperation::Plan, request(), true, 0, no_reads);
        assert_eq!(report.status, MloExperimentStatus::Planned);
        assert!(report.read_only && !report.activation_supported);
        assert!(report.error.is_none() && report.preflight.is_none());
        let json = serde_json::to_value(report).expect("report");
        assert_eq!(json["schema_version"], 1);
        assert_eq!(json["operation"], "plan");
        assert_eq!(json["error"], serde_json::Value::Null);
        assert_eq!(json["preflight"], serde_json::Value::Null);
        assert_eq!(json["plan"]["execution_backend"], "not_implemented");
        assert_eq!(json["plan"]["recovery_backend"], "not_implemented");
    }

    #[test]
    fn preflight_sources_can_fail_without_becoming_activation_support() {
        let mut calls = 0;
        let report = execute_with_preflight(MloExperimentOperation::Preflight, request(), true, 0, |plan| {
            calls += 1;
            assert_eq!(plan.links[0].subchannels.len(), 8);
            MloPreflight {
                wiphy_status: MloObservationStatus::TimedOut,
                phys: Vec::new(),
                sap_status: MloObservationStatus::Unavailable,
                sap_channels: Vec::new(),
                requested_channels: MloRequestedChannels::Unknown,
            }
        });
        assert_eq!(calls, 1);
        assert_eq!(report.status, MloExperimentStatus::PreflightComplete);
        assert!(report.error.is_none() && report.plan.is_some() && report.preflight.is_some());
        assert!(report.read_only && !report.activation_supported);
    }

    #[test]
    fn shared_app_fixtures_match_rust_reports_and_failures_use_explicit_nulls() {
        let plan = execute_with_preflight(MloExperimentOperation::Plan, request(), true, 0, no_reads);
        let observed = execute_with_preflight(MloExperimentOperation::Preflight, request(), true, 0, |_| {
            MloPreflight {
                wiphy_status: MloObservationStatus::Observed,
                phys: vec![MloPhyObservation {
                    index: 0,
                    mlo_support: true,
                    add_link_command: false,
                    remove_link_command: false,
                }],
                sap_status: MloObservationStatus::Observed,
                sap_channels: vec![36, 40, 44, 48, 149, 153, 157, 161],
                requested_channels: MloRequestedChannels::PartlyListed,
            }
        });
        let unavailable =
            execute_with_preflight(MloExperimentOperation::Preflight, request(), true, 0, |_| {
                MloPreflight {
                    wiphy_status: MloObservationStatus::Unavailable,
                    phys: Vec::new(),
                    sap_status: MloObservationStatus::Unavailable,
                    sap_channels: Vec::new(),
                    requested_channels: MloRequestedChannels::Unknown,
                }
            });
        let nonroot = execute_with_preflight(MloExperimentOperation::Plan, request(), true, 2000, no_reads);
        let invalid = execute_with_preflight(
            MloExperimentOperation::Preflight,
            MloExperimentRequest {
                link_b: MloLinkRequest {
                    primary_channel: 64,
                    width_mhz: 20,
                },
                ..request()
            },
            true,
            0,
            no_reads,
        );
        let remote = execute_with_preflight(MloExperimentOperation::Preflight, request(), false, 0, no_reads);
        let reports = [plan, observed, unavailable, nonroot, invalid, remote];
        let lines: Vec<_> = include_str!("../../tests/fixtures/mlo-experiment-reports.jsonl")
            .lines()
            .collect();
        assert_eq!(lines.len(), reports.len());
        for (report, line) in reports.into_iter().zip(lines) {
            let actual = serde_json::to_value(report).expect("report");
            let expected: serde_json::Value = serde_json::from_str(line).expect("fixture");
            assert_eq!(actual, expected);
        }
    }
}
