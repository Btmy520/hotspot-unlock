//! Measured client telemetry. PHY samples are never theoretical maxima or throughput.

use serde::Serialize;

/// Observed modulation family for this association.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum ClientProtocol {
    /// IEEE 802.11ac / VHT.
    Wifi5,
    /// IEEE 802.11ax / HE.
    Wifi6,
    /// IEEE 802.11be / EHT.
    Wifi7,
}

/// Evidence used for protocol identification; exposed so consumers cannot mistake inference for a direct report.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum ProtocolEvidence {
    /// Explicit modulation marker in the kernel's current rate information.
    KernelRate,
    /// Accepted EHT association IE corroborated by this peer's MCS 12/13 frame counters.
    EhtAssociationAndFrames,
}

/// One associated peer, always identified by AP interface and MAC together.
#[derive(Debug, Clone, Serialize)]
pub struct ClientLink {
    /// AP interface name, discovered dynamically.
    pub interface: String,
    /// Current peer MAC, not an IP or a lease-cache entry.
    pub mac: String,
    /// Seconds in this association (used to invalidate reconnect history).
    pub connected_seconds: u32,
    /// Kernel time since activity; absent if the driver does not report it.
    pub inactive_ms: Option<u32>,
    /// Phone to client, most recent transmitted frame PHY rate in kbps.
    pub tx_kbps: Option<u32>,
    /// Client to phone, most recent received frame PHY rate in kbps.
    pub rx_kbps: Option<u32>,
    /// Firmware transmitted packet counter, used to distinguish idle samples.
    pub tx_packets: Option<u32>,
    /// Firmware received packet counter, used to distinguish idle samples.
    pub rx_packets: Option<u32>,
    /// Confirmed protocol evidence, or unknown. Never derived from AP configuration.
    pub protocol: Option<ClientProtocol>,
    /// How the protocol was identified.
    pub protocol_evidence: Option<ProtocolEvidence>,
    /// Machine-readable source of the measured rate.
    pub rate_source: &'static str,
    /// Collection failure for this peer; independent peers can still have valid samples.
    pub error: Option<String>,
}

/// One bounded collection result. A failed collection contains no retained measurements.
#[derive(Debug, Serialize)]
pub struct ClientSnapshot {
    /// JSON schema version; clients must reject incompatible versions.
    pub schema_version: u8,
    /// `ready`, `no_ap`, `root_required`, or `unavailable`.
    pub status: &'static str,
    /// Wall-clock milliseconds at collection start; bounds the age of every sample.
    pub sampled_at_ms: u128,
    /// Total duration of the synchronous collection.
    pub collection_ms: u128,
    /// All currently associated peers, with no aggregate rates.
    pub clients: Vec<ClientLink>,
    /// Diagnostic cause if collection failed.
    pub error: Option<String>,
}
