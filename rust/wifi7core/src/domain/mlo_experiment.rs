//! Pure two-link 5 GHz geometry and the versioned, read-only AP MLO experiment report.
//!
//! A valid plan describes intent only: it neither authorizes transmission nor proves
//! that a driver can create both links in one MLD. Request IDs are not runtime link IDs.

use serde::Serialize;

use super::channel::{BAND5_ALL, bonded_layout_5g};
use super::{Band, Bandwidth};

/// Read-only experiment operation; there is deliberately no activation variant.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum MloExperimentOperation {
    /// Validate and describe the requested geometry without device queries.
    Plan,
    /// Plan first, then attempt independent read-only device observations.
    Preflight,
}

/// Explicit primary and exact width for one independently modelled link.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct MloLinkRequest {
    /// Explicit 5 GHz primary; zero/ACS is not supported in this experiment.
    pub primary_channel: u16,
    /// Exact width in MHz; no rounding or fallback is performed.
    pub width_mhz: u16,
}

/// Exactly two links; neither is keyed or deduplicated by band.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct MloExperimentRequest {
    /// First link's independent geometry.
    pub link_a: MloLinkRequest,
    /// Second link's independent geometry.
    pub link_b: MloLinkRequest,
}

/// Stable, sanitized reason why no plan or observations were produced.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, thiserror::Error)]
#[serde(rename_all = "snake_case")]
pub enum MloExperimentError {
    /// Local process effective UID is not zero.
    #[error("root_required")]
    RootRequired,
    /// Primary is absent from a complete standard block for the requested width.
    #[error("invalid_channel")]
    InvalidChannel,
    /// Width is not exactly 20, 40, 80 or 160 MHz.
    #[error("invalid_width")]
    InvalidWidth,
    /// Requested occupied frequency intervals intersect.
    #[error("overlapping_links")]
    OverlappingLinks,
    /// Host ADB execution could mix host netlink with device Binder observations.
    #[error("local_execution_required")]
    LocalExecutionRequired,
}

/// Completion state; `PreflightComplete` means attempted, not passed or supported.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum MloExperimentStatus {
    /// Pure requested geometry is valid.
    Planned,
    /// Independent read attempts finished, possibly with unavailable sources.
    PreflightComplete,
    /// No plan or device observations because effective UID is not zero.
    RootRequired,
    /// No observations because the request's geometry is invalid.
    InvalidRequest,
    /// No observations because the caller selected a remote executor.
    LocalExecutionRequired,
}

/// One planned link, including all its constituent 20 MHz primaries.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct MloExperimentLink {
    /// Stable request label (`link_a` or `link_b`), never a claimed runtime link ID.
    pub request_id: &'static str,
    /// Requested band; both independent records use `5g` in schema 1.
    pub band: &'static str,
    /// Selected standard 5 GHz primary.
    pub primary_channel: u8,
    /// Exact requested channel width.
    pub width_mhz: u16,
    /// Geometric center of the entire requested block.
    pub center_frequency_mhz: u32,
    /// Every constituent 20 MHz primary, in ascending order.
    pub subchannels: Vec<u8>,
}

/// Planned topology and proposed implementation order, with no executable backend.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct MloExperimentPlan {
    /// Exactly two independent 5 GHz records, in request order.
    pub links: Vec<MloExperimentLink>,
    /// Security intent; credentials are neither read nor exported.
    pub security: &'static str,
    /// EHT is required by the proposed experiment.
    pub eht_required: bool,
    /// Both runtime links would have to belong to a single common MLD.
    pub shared_mld_required: bool,
    /// Proposed future order, not actions performed by this command.
    pub startup_steps: [&'static str; 6],
    /// Proposed recovery requirements; no rollback implementation is claimed.
    pub recovery_steps: [&'static str; 4],
    /// Always `not_implemented` in this report version.
    pub execution_backend: &'static str,
    /// Always `not_implemented` in this report version.
    pub recovery_backend: &'static str,
}

/// Availability of an independent read-only source.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum MloObservationStatus {
    /// The complete bounded response parsed successfully.
    Observed,
    /// Source could not be queried, without inferring lack of support.
    Unavailable,
    /// Response was malformed, inconsistent or exceeded its bound.
    InvalidResponse,
    /// The read exceeded its deadline.
    TimedOut,
}

/// Independent nl80211 observations for one PHY; none proves an AP link can start.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct MloPhyObservation {
    /// Kernel PHY index; not an AP interface index or runtime link ID.
    pub index: u32,
    /// Presence of `NL80211_ATTR_MLO_SUPPORT` (315).
    pub mlo_support: bool,
    /// Presence of command 148 in supported commands, separately from attribute 315.
    pub add_link_command: bool,
    /// Presence of command 149 in supported commands, separately from attribute 315.
    pub remove_link_command: bool,
}

/// Membership of the entire requested geometry in the observed SAP primary list.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum MloRequestedChannels {
    /// All constituent primaries were listed; concurrency/DFS/CAC remain unverified.
    AllListed,
    /// Some, but not all, constituent primaries were listed.
    PartlyListed,
    /// No constituent primary was listed in a successfully observed SAP list.
    NoneListed,
    /// SAP observation was unavailable or invalid.
    Unknown,
}

/// Independent driver and SAP observations; not a combined activation decision.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct MloPreflight {
    /// Status of the complete `GET_WIPHY` read.
    pub wiphy_status: MloObservationStatus,
    /// Sanitized PHY observations; empty unless `GET_WIPHY` parsed successfully.
    pub phys: Vec<MloPhyObservation>,
    /// Status of the bounded SAP channel read.
    pub sap_status: MloObservationStatus,
    /// Observed standard 5 GHz primaries, empty when the source failed.
    pub sap_channels: Vec<u8>,
    /// List membership only, never a bandwidth or concurrent-transmission permit.
    pub requested_channels: MloRequestedChannels,
}

/// Schema 1 report with explicit nulls and permanent read-only/nonactivation flags.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct MloExperimentReport {
    /// Stable schema version for the App parser.
    pub schema_version: u8,
    /// Requested read-only operation.
    pub operation: MloExperimentOperation,
    /// Completion or gate result.
    pub status: MloExperimentStatus,
    /// Always true; even successful preflight never configures a device.
    pub read_only: bool,
    /// Always false; no runtime experiment backend exists yet.
    pub activation_supported: bool,
    /// Sanitized gate/validation failure, otherwise null.
    pub error: Option<MloExperimentError>,
    /// Pure validated geometry, otherwise null.
    pub plan: Option<MloExperimentPlan>,
    /// Independent observations only for a valid Root preflight, otherwise null.
    pub preflight: Option<MloPreflight>,
}

/// Build a proposed two-link topology from exact 5 GHz channel geometry.
///
/// # Errors
/// Rejects unsupported widths, incomplete/unknown primary blocks and overlapping
/// occupied intervals. Device support and regulatory availability are not inferred.
pub fn plan_mlo_experiment(request: MloExperimentRequest) -> Result<MloExperimentPlan, MloExperimentError> {
    let link_a = plan_link("link_a", request.link_a)?;
    let link_b = plan_link("link_b", request.link_b)?;
    let (a_low, a_high) = frequency_edges(&link_a);
    let (b_low, b_high) = frequency_edges(&link_b);
    if a_low < b_high && b_low < a_high {
        return Err(MloExperimentError::OverlappingLinks);
    }
    Ok(MloExperimentPlan {
        links: vec![link_a, link_b],
        security: "wpa3_sae",
        eht_required: true,
        shared_mld_required: true,
        startup_steps: [
            "snapshot_current_hotspot",
            "create_shared_mld",
            "add_link_a",
            "add_link_b",
            "verify_shared_mld_links",
            "verify_client_negotiation",
        ],
        recovery_steps: [
            "remove_created_links",
            "remove_created_mld",
            "restore_saved_hotspot",
            "verify_restored_hotspot",
        ],
        execution_backend: "not_implemented",
        recovery_backend: "not_implemented",
    })
}

fn plan_link(
    request_id: &'static str,
    request: MloLinkRequest,
) -> Result<MloExperimentLink, MloExperimentError> {
    let width = match request.width_mhz {
        20 => Bandwidth::W20,
        40 => Bandwidth::W40,
        80 => Bandwidth::W80,
        160 => Bandwidth::W160,
        _ => return Err(MloExperimentError::InvalidWidth),
    };
    let primary = u8::try_from(request.primary_channel).map_err(|_| MloExperimentError::InvalidChannel)?;
    let (center, _) = bonded_layout_5g(primary, width).ok_or(MloExperimentError::InvalidChannel)?;
    let half_width = u32::from(width.mhz()) / 2;
    let subchannels = BAND5_ALL
        .iter()
        .copied()
        .filter(|&channel| {
            let frequency = Band::B5G.frequency_of(channel);
            frequency > center - half_width && frequency < center + half_width
        })
        .collect();
    Ok(MloExperimentLink {
        request_id,
        band: "5g",
        primary_channel: primary,
        width_mhz: width.mhz(),
        center_frequency_mhz: center,
        subchannels,
    })
}

fn frequency_edges(link: &MloExperimentLink) -> (u32, u32) {
    let half_width = u32::from(link.width_mhz) / 2;
    (
        link.center_frequency_mhz - half_width,
        link.center_frequency_mhz + half_width,
    )
}

#[cfg(test)]
mod tests {
    use super::*;

    fn link(primary_channel: u16, width_mhz: u16) -> MloLinkRequest {
        MloLinkRequest {
            primary_channel,
            width_mhz,
        }
    }

    #[test]
    fn same_band_links_keep_separate_geometry_and_have_no_executable_backend() {
        let plan = plan_mlo_experiment(MloExperimentRequest {
            link_a: link(36, 160),
            link_b: link(149, 80),
        })
        .expect("two complete disjoint blocks");
        assert_eq!(plan.links.len(), 2);
        assert_eq!(plan.links[0].request_id, "link_a");
        assert_eq!(plan.links[1].request_id, "link_b");
        assert_eq!(plan.links[0].band, plan.links[1].band);
        assert_eq!(plan.links[0].center_frequency_mhz, 5250);
        assert_eq!(plan.links[0].subchannels, [36, 40, 44, 48, 52, 56, 60, 64]);
        assert_eq!(plan.links[1].center_frequency_mhz, 5775);
        assert_eq!(plan.links[1].subchannels, [149, 153, 157, 161]);
        assert_eq!(plan.execution_backend, "not_implemented");
        assert_eq!(plan.recovery_backend, "not_implemented");
        assert_eq!(plan.security, "wpa3_sae");
        assert!(plan.eht_required && plan.shared_mld_required);
    }

    #[test]
    fn widths_are_exact_and_invalid_primaries_never_become_acs_or_other_bands() {
        for width in [0, 19, 21, 79, 100, 159, 161, 320, u16::MAX] {
            assert_eq!(
                plan_link("link_a", link(36, width)),
                Err(MloExperimentError::InvalidWidth)
            );
        }
        for channel in [0, 1, 35, 37, 50, 68, 132, 149, 165, 255, 256, u16::MAX] {
            assert_eq!(
                plan_link("link_a", link(channel, 160)),
                Err(MloExperimentError::InvalidChannel)
            );
        }
        for width in [40, 80, 160] {
            assert_eq!(
                plan_link("link_b", link(165, width)),
                Err(MloExperimentError::InvalidChannel)
            );
        }
        assert_eq!(
            plan_link("link_b", link(165, 20))
                .expect("standalone")
                .subchannels,
            [165]
        );
    }

    #[test]
    fn complete_blocks_have_exact_constituents_for_every_supported_primary() {
        for width in [Bandwidth::W20, Bandwidth::W40, Bandwidth::W80, Bandwidth::W160] {
            for &primary in BAND5_ALL {
                if bonded_layout_5g(primary, width).is_some() {
                    let planned = plan_link("link_a", link(u16::from(primary), width.mhz())).expect("layout");
                    assert!(planned.subchannels.contains(&primary));
                    assert_eq!(planned.subchannels.len(), usize::from(width.mhz() / 20));
                    assert!(planned.subchannels.windows(2).all(|pair| pair[1] - pair[0] == 4));
                }
            }
        }
    }

    #[test]
    fn overlap_uses_entire_blocks_instead_of_just_primary_channels() {
        for (a, b) in [
            (link(36, 160), link(64, 20)),
            (link(40, 80), link(48, 40)),
            (link(149, 80), link(161, 80)),
            (link(100, 160), link(116, 80)),
        ] {
            for (link_a, link_b) in [(a, b), (b, a)] {
                assert_eq!(
                    plan_mlo_experiment(MloExperimentRequest { link_a, link_b }),
                    Err(MloExperimentError::OverlappingLinks)
                );
            }
        }
        for (link_a, link_b) in [
            (link(36, 80), link(52, 80)),
            (link(149, 80), link(165, 20)),
            (link(36, 20), link(40, 20)),
            (link(36, 160), link(100, 160)),
        ] {
            assert!(plan_mlo_experiment(MloExperimentRequest { link_a, link_b }).is_ok());
        }
    }
}
