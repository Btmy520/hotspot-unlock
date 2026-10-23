//! Read-only capability evidence, separate from implemented controls and live radio state.

use serde::Serialize;

/// What a successfully queried capability source reports, not a hardware guarantee.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum CapabilityState {
    /// The source explicitly reports the capability.
    Reported,
    /// A valid source response does not report this capability.
    NotReported,
    /// The source could not be queried or its response was not recognized.
    Unknown,
    /// The query is deliberately restricted to verified UID 0.
    RootRequired,
}

/// Availability of currently usable 20 MHz SAP primaries in the 6 GHz band.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum SixGhzState {
    /// The current SAP query returned one or more usable primary channels.
    ChannelsReported,
    /// The current SAP query returned no usable primary channels.
    NoChannels,
    /// The query failed or the current capability is unavailable.
    Unknown,
    /// This query requires verified UID 0.
    RootRequired,
}

/// Current 6 GHz SAP evidence; this does not guarantee hotspot startup succeeds.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct SixGhzCapability {
    /// Whether channel evidence was available.
    pub state: SixGhzState,
    /// Currently usable 20 MHz SAP primary channels, never a static fallback list.
    pub channels: Vec<u8>,
}

/// Product implementation status, independent of hardware capability evidence.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum ControlState {
    /// No product backend exists to activate this mode.
    NotImplemented,
}

/// Bounded, read-only source used for this diagnostic.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum CapabilitySource {
    /// Executor identity from `id -u`.
    Identity,
    /// `cmd wifi get-softap-supported-features`.
    SoftapFeatures,
    /// `cmd wifi get-wifi-supported-features`.
    WifiFeatures,
    /// `iw phy` valid interface combinations.
    DriverInterfaces,
    /// Existing Binder SAP channel query, without a full `dumpsys` fallback.
    SixGhzSap,
}

/// Sanitized check result; raw command output is never serialized.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum CheckStatus {
    /// The response was successfully parsed.
    Ok,
    /// Process launch, timeout, exit status or stderr indicated failure.
    CommandFailed,
    /// A successful process returned an unrecognized or unavailable response.
    InvalidResponse,
    /// Query skipped because the executor is not UID 0.
    RootRequired,
    /// Query skipped because executor identity was not established.
    NotQueried,
}

/// One sanitized diagnostic result.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct CapabilityCheck {
    /// Source that was queried, or deliberately skipped.
    pub source: CapabilitySource,
    /// Machine-readable reason; contains no device identifiers or raw output.
    pub status: CheckStatus,
}

/// Versioned capability report used by the app's read-only diagnostics.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct CapabilityReport {
    /// Wire schema version, currently 1.
    pub schema_version: u8,
    /// Verified executor UID, or null when identity could not be established.
    pub executor_uid: Option<u32>,
    /// Standard framework `SoftAP` MLO report, not activation success.
    pub softap_mlo: CapabilityState,
    /// Standard framework bridged-AP report, not MLO.
    pub bridged_ap: CapabilityState,
    /// General dual-band simultaneous report, not HBS or AP MLO.
    pub dbs: CapabilityState,
    /// At least one driver's single valid combination permits 2 APs / 2 channels.
    /// It does not identify the band pair or prove simultaneous transmission.
    pub driver_dual_ap: CapabilityState,
    /// Current Root-only 6 GHz SAP channel evidence.
    pub six_ghz: SixGhzCapability,
    /// Whether this product implements AP MLO activation.
    pub ap_mlo_control: ControlState,
    /// Whether this product implements HBS activation.
    pub hbs_control: ControlState,
    /// Sanitized, per-source diagnostic results.
    pub checks: Vec<CapabilityCheck>,
}

impl Default for CapabilityReport {
    fn default() -> Self {
        Self {
            schema_version: 1,
            executor_uid: None,
            softap_mlo: CapabilityState::Unknown,
            bridged_ap: CapabilityState::Unknown,
            dbs: CapabilityState::Unknown,
            driver_dual_ap: CapabilityState::Unknown,
            six_ghz: SixGhzCapability {
                state: SixGhzState::Unknown,
                channels: Vec::new(),
            },
            ap_mlo_control: ControlState::NotImplemented,
            hbs_control: ControlState::NotImplemented,
            checks: Vec::new(),
        }
    }
}
