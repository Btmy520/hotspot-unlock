//! Measured client telemetry. PHY samples are never theoretical maxima or throughput.
//! 中文：实测客户端遥测模型；PHY 采样值绝不代表理论极值或实测吞吐量。

use serde::Serialize;

/// Observed modulation family for this association.
/// 中文：当前关联客户端实测的无线调制代际。
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum ClientProtocol {
    /// IEEE 802.11ac / VHT.
    /// 中文：IEEE 802.11ac / VHT (Wi-Fi 5)。
    Wifi5,
    /// IEEE 802.11ax / HE.
    /// 中文：IEEE 802.11ax / HE (Wi-Fi 6)。
    Wifi6,
    /// IEEE 802.11be / EHT.
    /// 中文：IEEE 802.11be / EHT (Wi-Fi 7)。
    Wifi7,
}

/// Evidence used for protocol identification so inference is distinct from direct reports.
/// 中文：协议识别所依据的证据来源，防止消费方将推断结果误认为内核直接上报。
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum ProtocolEvidence {
    /// Explicit modulation marker in the kernel's current rate information.
    /// 中文：内核当前速率信息中明确给出的调制标识。
    KernelRate,
    /// Accepted EHT association IE corroborated by this peer's MCS 12/13 frame counters.
    /// 中文：已接受的 EHT 关联 IE 并由该对端 MCS 12/13 帧计数交叉佐证。
    EhtAssociationAndFrames,
}

/// One associated peer, always identified by AP interface and MAC together.
/// 中文：单个已关联对端客户端（始终由 AP 接口名与 MAC 联合唯一标识）。
#[derive(Debug, Clone, Serialize)]
pub struct ClientLink {
    /// AP interface name, discovered dynamically.
    /// 中文：动态发现的 AP 网络接口名称。
    pub interface: String,
    /// Current peer MAC, not an IP or a lease-cache entry.
    /// 中文：当前关联对端的 MAC 地址（非 IP 或租约缓存项）。
    pub mac: String,
    /// Seconds in this association (used to invalidate reconnect history).
    /// 中文：本次关联持续秒数（用于剔除重连前的历史采样）。
    pub connected_seconds: u32,
    /// Kernel time since activity; absent if the driver does not report it.
    /// 中文：内核记录的无活动时长 (ms)；驱动未上报时为空。
    pub inactive_ms: Option<u32>,
    /// Phone to client, most recent transmitted frame PHY rate in kbps.
    /// 中文：手机至客户端方向最近发送帧的 PHY 速率 (kbps)。
    pub tx_kbps: Option<u32>,
    /// Client to phone, most recent received frame PHY rate in kbps.
    /// 中文：客户端至手机方向最近接收帧的 PHY 速率 (kbps)。
    pub rx_kbps: Option<u32>,
    /// Firmware transmitted packet counter, used to distinguish idle samples.
    /// 中文：固件发送数据包计数，用于区分空闲采样。
    pub tx_packets: Option<u32>,
    /// Firmware received packet counter, used to distinguish idle samples.
    /// 中文：固件接收数据包计数，用于区分空闲采样。
    pub rx_packets: Option<u32>,
    /// Confirmed protocol evidence, or unknown. Never derived from AP configuration.
    /// 中文：经证据确认的协议代际（未知则为空，绝不从 AP 配置反推）。
    pub protocol: Option<ClientProtocol>,
    /// How the protocol was identified.
    /// 中文：协议识别的证据方式。
    pub protocol_evidence: Option<ProtocolEvidence>,
    /// Machine-readable source of the measured rate.
    /// 中文：实测速率的机器可读数据来源标识。
    pub rate_source: &'static str,
    /// Collection failure for this peer; independent peers can still have valid samples.
    /// 中文：该对端的单点采集错误信息（不影响其他对端的有效采样）。
    pub error: Option<String>,
}

/// One bounded collection result. A failed collection contains no retained measurements.
/// 中文：单次受限采集快照；采集失败时不保留任何历史实测数据。
#[derive(Debug, Serialize)]
pub struct ClientSnapshot {
    /// JSON schema version; clients must reject incompatible versions.
    /// 中文：JSON 协议版本号；消费端须拒绝不兼容版本。
    pub schema_version: u8,
    /// `ready`, `no_ap`, `root_required`, or `unavailable`.
    /// 中文：快照状态：`ready`、`no_ap`、`root_required` 或 `unavailable`。
    pub status: &'static str,
    /// Wall-clock milliseconds at collection start; bounds the age of every sample.
    /// 中文：采集起始时的墙钟毫秒时间戳，用于限定每条采样的时效。
    pub sampled_at_ms: u128,
    /// Total duration of the synchronous collection.
    /// 中文：本次同步采集的总耗时 (ms)。
    pub collection_ms: u128,
    /// All currently associated peers, with no aggregate rates.
    /// 中文：当前所有已关联对端列表（不做聚合速率计算）。
    pub clients: Vec<ClientLink>,
    /// Diagnostic cause if collection failed.
    /// 中文：采集失败时的诊断原因。
    pub error: Option<String>,
}
