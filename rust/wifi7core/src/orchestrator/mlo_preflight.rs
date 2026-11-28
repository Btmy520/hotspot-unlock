//! Independent read-only inputs for a Root AP MLO experiment plan.
//! 中文：Root AP MLO 实验规划所需的独立只读预检输入采集（wiphy 与 SAP 信道）。

use crate::domain::mlo_experiment::{
    MloExperimentPlan, MloObservationStatus, MloPhyObservation, MloPreflight, MloRequestedChannels,
};
use crate::domain::{Band, Bandwidth, RadioProfile, channel};
use crate::exec::netlink::NetlinkError;
#[cfg(test)]
use crate::exec::shell_quote;
use crate::exec::{ExecError, Output, PrivilegeExecutor, wiphy};

use super::OrchestratorError;
use super::channels::query_channels_without_fallback;
use super::diagnostics::BoundedExecutor;

// Root and local-execution gates belong to the public experiment orchestrator.
pub(super) fn collect_preflight(
    plan: &MloExperimentPlan,
    bridge_path: &str,
    executor: &dyn PrivilegeExecutor,
) -> MloPreflight {
    collect_with_wiphy(plan, bridge_path, executor, wiphy::query())
}

fn collect_with_wiphy(
    plan: &MloExperimentPlan,
    bridge_path: &str,
    executor: &dyn PrivilegeExecutor,
    wiphy: Result<Vec<MloPhyObservation>, NetlinkError>,
) -> MloPreflight {
    let (wiphy_status, phys) = match wiphy {
        Ok(phys) => (MloObservationStatus::Observed, phys),
        Err(error) => (netlink_status(&error), Vec::new()),
    };
    // Query every candidate 20 MHz primary, not only primaries usable at one
    // requested width. Membership of all constituents is still not permission
    // to use that width, to skip CAC/no-IR restrictions or to combine two links.
    let profile = RadioProfile {
        band: Band::B5G,
        bandwidth: Bandwidth::W20,
        ..RadioProfile::default()
    };
    let (sap_status, sap_channels, requested_channels) =
        match query_channels_without_fallback(profile, bridge_path, &SapExecutor(executor)) {
            Ok(channels) => {
                let requested = requested_membership(plan, &channels);
                (MloObservationStatus::Observed, channels, requested)
            }
            Err(error) => (sap_status(&error), Vec::new(), MloRequestedChannels::Unknown),
        };
    MloPreflight {
        wiphy_status,
        phys,
        sap_status,
        sap_channels,
        requested_channels,
    }
}

fn netlink_status(error: &NetlinkError) -> MloObservationStatus {
    match error {
        NetlinkError::Timeout => MloObservationStatus::TimedOut,
        NetlinkError::Malformed(_) => MloObservationStatus::InvalidResponse,
        NetlinkError::Io(error) if error.kind() == std::io::ErrorKind::TimedOut => {
            MloObservationStatus::TimedOut
        }
        NetlinkError::Io(_) => MloObservationStatus::Unavailable,
    }
}

fn sap_status(error: &OrchestratorError) -> MloObservationStatus {
    match error {
        OrchestratorError::Exec(ExecError::NonZeroExit { code: 124, .. }) => MloObservationStatus::TimedOut,
        OrchestratorError::Exec(ExecError::Spawn(error)) if error.kind() == std::io::ErrorKind::TimedOut => {
            MloObservationStatus::TimedOut
        }
        OrchestratorError::Exec(ExecError::Spawn(error))
            if error.kind() == std::io::ErrorKind::InvalidData =>
        {
            MloObservationStatus::InvalidResponse
        }
        OrchestratorError::Serialization(_) => MloObservationStatus::InvalidResponse,
        _ => MloObservationStatus::Unavailable,
    }
}

fn requested_membership(plan: &MloExperimentPlan, channels: &[u8]) -> MloRequestedChannels {
    let mut present = 0;
    let mut total = 0;
    for channel in plan.links.iter().flat_map(|link| &link.subchannels) {
        total += 1;
        present += usize::from(channels.contains(channel));
    }
    if present == total && total != 0 {
        MloRequestedChannels::AllListed
    } else if present == 0 {
        MloRequestedChannels::NoneListed
    } else {
        MloRequestedChannels::PartlyListed
    }
}

#[derive(serde::Deserialize)]
#[serde(deny_unknown_fields)]
struct UnsupportedReply {
    unsupported: bool,
}

/// Enforce the small SAP wire contract before the existing channel filter runs.
/// Invalid frequencies must not silently become an authoritative empty list.
struct SapExecutor<'a>(&'a dyn PrivilegeExecutor);

impl PrivilegeExecutor for SapExecutor<'_> {
    fn exec(&self, command: &str) -> Result<Output, ExecError> {
        let output = BoundedExecutor(self.0).exec(command)?;
        if output.success() {
            validate_sap_response(&output.stdout)?;
        }
        Ok(output)
    }

    fn name(&self) -> &'static str {
        "bounded-mlo-sap-query"
    }
}

fn validate_sap_response(text: &str) -> Result<(), ExecError> {
    let invalid = || std::io::Error::new(std::io::ErrorKind::InvalidData, "invalid SAP channel response");
    if let Ok(unsupported) = serde_json::from_str::<UnsupportedReply>(text) {
        return if unsupported.unsupported {
            Ok(())
        } else {
            Err(invalid().into())
        };
    }
    let frequencies: Vec<u32> = serde_json::from_str(text).map_err(|_| invalid())?;
    if frequencies.len() > channel::BAND5_ALL.len() {
        return Err(invalid().into());
    }
    for (position, frequency) in frequencies.iter().enumerate() {
        if frequencies[..position].contains(frequency)
            || !channel::BAND5_ALL
                .iter()
                .any(|primary| Band::B5G.frequency_of(*primary) == *frequency)
        {
            return Err(invalid().into());
        }
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::super::bridge::bridge_command;
    use super::super::payload::BridgeRequest;
    use super::*;
    use crate::domain::mlo_experiment::{MloExperimentRequest, MloLinkRequest, plan_mlo_experiment};
    use crate::exec::mock::MockExecutor;

    fn plan() -> MloExperimentPlan {
        plan_mlo_experiment(MloExperimentRequest {
            link_a: MloLinkRequest {
                primary_channel: 36,
                width_mhz: 160,
            },
            link_b: MloLinkRequest {
                primary_channel: 149,
                width_mhz: 80,
            },
        })
        .expect("nonoverlapping 5 GHz geometry")
    }

    fn command(path: &str) -> String {
        let bridge = bridge_command(path, &BridgeRequest::Channels { scanner_band: 6 }).expect("command");
        format!("timeout -k 1 4 sh -c {}", shell_quote(&bridge))
    }

    fn phy() -> Vec<MloPhyObservation> {
        vec![MloPhyObservation {
            index: 0,
            mlo_support: true,
            add_link_command: false,
            remove_link_command: false,
        }]
    }

    fn query(output: Output) -> (MloPreflight, Vec<String>) {
        let executor = MockExecutor::new().on(&command("/test.dex"), output);
        let report = collect_with_wiphy(&plan(), "/test.dex", &executor, Ok(phy()));
        (report, executor.commands())
    }

    #[test]
    fn compares_every_constituent_not_only_requested_primary_and_never_collects_a_dump() {
        for (response, expected) in [
            (
                "[5180,5200,5220,5240,5260,5280,5300,5320,5745,5765,5785,5805]",
                MloRequestedChannels::AllListed,
            ),
            (
                "[5180,5200,5220,5240,5745,5765,5785,5805]",
                MloRequestedChannels::PartlyListed,
            ),
            ("[5180,5745]", MloRequestedChannels::PartlyListed),
            ("[5825]", MloRequestedChannels::NoneListed),
            ("[]", MloRequestedChannels::NoneListed),
        ] {
            let (report, commands) = query(Output {
                stdout: response.into(),
                ..Output::default()
            });
            assert_eq!(report.requested_channels, expected);
            assert_eq!(report.sap_status, MloObservationStatus::Observed);
            assert_eq!(report.wiphy_status, MloObservationStatus::Observed);
            assert_eq!(report.phys, phy());
            assert_eq!(commands, [command("/test.dex")]);
        }
    }

    #[test]
    fn malformed_and_unsupported_sap_replies_never_become_known_empty_capability() {
        for response in [
            "[0]",
            "[5180,5180]",
            "[5180,5181]",
            "[2412]",
            "[true]",
            "",
            "null",
            r#"{"unsupported":false}"#,
            r#"{"unsupported":true,"extra":1}"#,
            r#"{"unsupported":true,"unsupported":true}"#,
            "[5180] trailing",
        ] {
            let (report, commands) = query(Output {
                stdout: response.into(),
                ..Output::default()
            });
            assert_eq!(
                report.sap_status,
                MloObservationStatus::InvalidResponse,
                "{response}"
            );
            assert_eq!(report.requested_channels, MloRequestedChannels::Unknown);
            assert_eq!(report.sap_channels, [] as [u8; 0]);
            assert_eq!(report.phys, phy());
            assert_eq!(commands.len(), 1);
        }
        let (report, commands) = query(Output {
            stdout: r#"{"unsupported":true}"#.into(),
            ..Output::default()
        });
        assert_eq!(report.sap_status, MloObservationStatus::Unavailable);
        assert_eq!(commands.len(), 1);
    }

    #[test]
    fn failures_timeouts_and_oversized_outputs_keep_independent_wiphy_evidence() {
        for (output, status) in [
            (
                Output {
                    status: 124,
                    stderr: "private timeout".into(),
                    ..Output::default()
                },
                MloObservationStatus::TimedOut,
            ),
            (
                Output {
                    status: 137,
                    ..Output::default()
                },
                MloObservationStatus::Unavailable,
            ),
            (
                Output {
                    status: 127,
                    ..Output::default()
                },
                MloObservationStatus::Unavailable,
            ),
            (
                Output {
                    stdout: "[]".into(),
                    stderr: "private stderr".into(),
                    ..Output::default()
                },
                MloObservationStatus::Unavailable,
            ),
            (
                Output {
                    stdout: " ".repeat(65_537),
                    ..Output::default()
                },
                MloObservationStatus::Unavailable,
            ),
        ] {
            let (report, _) = query(output);
            assert_eq!(report.sap_status, status);
            assert_eq!(report.phys, phy());
            assert_eq!(report.requested_channels, MloRequestedChannels::Unknown);
            assert!(
                !serde_json::to_string(&report)
                    .expect("report")
                    .contains("private")
            );
        }
    }

    #[test]
    fn wiphy_failures_preserve_sap_results_and_special_paths_are_one_argument() {
        let path = "/data/local/tmp/a'$(touch forbidden).dex";
        let executor = MockExecutor::new().on_ok(&command(path), "[5180]");
        for (error, expected) in [
            (NetlinkError::Timeout, MloObservationStatus::TimedOut),
            (
                NetlinkError::Malformed("truncated"),
                MloObservationStatus::InvalidResponse,
            ),
            (
                NetlinkError::Io(std::io::Error::from_raw_os_error(libc::EPERM)),
                MloObservationStatus::Unavailable,
            ),
        ] {
            let report = collect_with_wiphy(&plan(), path, &executor, Err(error));
            assert_eq!(report.wiphy_status, expected);
            assert_eq!(report.phys, [] as [MloPhyObservation; 0]);
            assert_eq!(report.sap_status, MloObservationStatus::Observed);
            assert_eq!(report.sap_channels, [36]);
            assert_eq!(report.requested_channels, MloRequestedChannels::PartlyListed);
        }
        assert!(executor.commands().iter().all(|actual| actual == &command(path)));
    }

    #[test]
    fn typed_execution_timeout_is_reported_without_matching_error_text() {
        struct TimedExecutor;
        impl PrivilegeExecutor for TimedExecutor {
            fn exec(&self, _: &str) -> Result<Output, ExecError> {
                Err(std::io::Error::new(std::io::ErrorKind::TimedOut, "private message").into())
            }
            fn name(&self) -> &'static str {
                "test-timeout"
            }
        }
        let report = collect_with_wiphy(&plan(), "/test.dex", &TimedExecutor, Ok(phy()));
        assert_eq!(report.sap_status, MloObservationStatus::TimedOut);
        assert_eq!(report.requested_channels, MloRequestedChannels::Unknown);
        assert_eq!(report.phys, phy());
        assert!(
            !serde_json::to_string(&report)
                .expect("report")
                .contains("private")
        );
    }
}
