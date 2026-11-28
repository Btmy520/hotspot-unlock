//! Read-only capability evidence, separate from implemented controls and live radio state.
//! 中文：只读能力证据模型，与已实现控制能力和实时射频状态严格分离。

use serde::Serialize;

/// What a successfully queried capability source reports, not a hardware guarantee.
/// 中文：已成功查询的能力来源所上报的状态（不构成硬件保证）。
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum CapabilityState {
    /// The source explicitly reports the capability.
    /// 中文：来源明确上报支持该能力。
    Reported,
    /// A valid source response does not report this capability.
    /// 中文：有效来源响应未上报该能力。
    NotReported,
    /// The source could not be queried or its response was not recognized.
    /// 中文：无法查询来源或其响应无法识别。
    Unknown,
    /// The query is deliberately restricted to verified UID 0.
    /// 中文：该查询显式限制为已验证的 UID 0 (Root)。
    RootRequired,
}

/// Availability of currently usable 20 MHz SAP primaries in the 6 GHz band.
/// 中文：当前 6 GHz 频段可用 20 MHz SAP 主信道的可用状态。
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum SixGhzState {
    /// The current SAP query returned one or more usable primary channels.
    /// 中文：当前 SAP 查询返回了一个或多个可用主信道。
    ChannelsReported,
    /// The current SAP query returned no usable primary channels.
    /// 中文：当前 SAP 查询未返回可用主信道。
    NoChannels,
    /// The query failed or the current capability is unavailable.
    /// 中文：查询失败或当前能力信息不可用。
    Unknown,
    /// This query requires verified UID 0.
    /// 中文：该查询要求已验证的 UID 0 (Root)。
    RootRequired,
}

/// Current 6 GHz SAP evidence; this does not guarantee hotspot startup succeeds.
/// 中文：当前 6 GHz SAP 能力证据（不保证热点一定能启动成功）。
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct SixGhzCapability {
    /// Whether channel evidence was available.
    /// 中文：信道证据是否可用。
    pub state: SixGhzState,
    /// Currently usable 20 MHz SAP primary channels, never a static fallback list.
    /// 中文：当前可用的 20 MHz SAP 主信道列表（绝不使用静态回退列表）。
    pub channels: Vec<u8>,
}

/// Product implementation status, independent of hardware capability evidence.
/// 中文：产品层控制实现状态，独立于底层硬件能力证据。
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum ControlState {
    /// No product backend exists to activate this mode.
    /// 中文：当前产品尚未实现激活该模式的后端能力。
    NotImplemented,
}

/// Bounded, read-only source used for this diagnostic.
/// 中文：本次诊断所使用的受限只读数据源。
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum CapabilitySource {
    /// Executor identity from `id -u`.
    /// 中文：来自 `id -u` 的执行器身份检查。
    Identity,
    /// `cmd wifi get-softap-supported-features`.
    /// 中文：来自 `cmd wifi get-softap-supported-features` 的查询。
    SoftapFeatures,
    /// `cmd wifi get-wifi-supported-features`.
    /// 中文：来自 `cmd wifi get-wifi-supported-features` 的查询。
    WifiFeatures,
    /// `iw phy` valid interface combinations.
    /// 中文：来自 `iw phy` 合法接口组合的查询。
    DriverInterfaces,
    /// Existing Binder SAP channel query, without a full `dumpsys` fallback.
    /// 中文：既有 Binder SAP 信道查询（不做全量 `dumpsys` 回退）。
    SixGhzSap,
}

/// Sanitized check result; raw command output is never serialized.
/// 中文：脱敏后的单项检查结果（绝不序列化原始命令输出）。
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum CheckStatus {
    /// The response was successfully parsed.
    /// 中文：响应解析成功。
    Ok,
    /// Process launch, timeout, exit status or stderr indicated failure.
    /// 中文：进程启动失败、超时、非零退出码或 stderr 报错。
    CommandFailed,
    /// A successful process returned an unrecognized or unavailable response.
    /// 中文：进程正常退出但返回了无法识别或不可用的响应。
    InvalidResponse,
    /// Query skipped because the executor is not UID 0.
    /// 中文：因执行器非 UID 0 而跳过查询。
    RootRequired,
    /// Query skipped because executor identity was not established.
    /// 中文：因未能确认执行器身份而跳过查询。
    NotQueried,
}

/// One sanitized diagnostic result.
/// 中文：单条脱敏后的能力诊断记录。
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct CapabilityCheck {
    /// Source that was queried, or deliberately skipped.
    /// 中文：被查询或被主动跳过的数据源。
    pub source: CapabilitySource,
    /// Machine-readable reason; contains no device identifiers or raw output.
    /// 中文：机器可读状态码（不含设备标识或原始输出）。
    pub status: CheckStatus,
}

/// Versioned capability report used by the app's read-only diagnostics.
/// 中文：供应用只读诊断使用的版本化能力报告。
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct CapabilityReport {
    /// Wire schema version, currently 1.
    /// 中文：协议版本号，当前为 1。
    pub schema_version: u8,
    /// Verified executor UID, or null when identity could not be established.
    /// 中文：已核验的执行器 UID；无法确认身份时为 null。
    pub executor_uid: Option<u32>,
    /// Standard framework `SoftAP` MLO report, not activation success.
    /// 中文：标准框架上报的 `SoftAP` MLO 能力（不代表可激活成功）。
    pub softap_mlo: CapabilityState,
    /// Standard framework bridged-AP report, not MLO.
    /// 中文：标准框架上报的桥接 AP 能力（并非 MLO）。
    pub bridged_ap: CapabilityState,
    /// General dual-band simultaneous report, not HBS or AP MLO.
    /// 中文：通用双频并发 (DBS) 上报（并非 HBS 或 AP MLO）。
    pub dbs: CapabilityState,
    /// At least one driver's single valid combination permits 2 APs / 2 channels.
    ///
    /// It does not identify the band pair or prove simultaneous transmission.
    /// 中文：至少存在一个驱动合法组合允许双 AP / 双信道（不说明频段组合或证明并发发射）。
    pub driver_dual_ap: CapabilityState,
    /// Current Root-only 6 GHz SAP channel evidence.
    /// 中文：当前仅 Root 可查的 6 GHz SAP 信道证据。
    pub six_ghz: SixGhzCapability,
    /// Whether this product implements AP MLO activation.
    /// 中文：当前产品是否实现了 AP MLO 激活控制。
    pub ap_mlo_control: ControlState,
    /// Whether this product implements HBS activation.
    /// 中文：当前产品是否实现了 HBS 激活控制。
    pub hbs_control: ControlState,
    /// Sanitized, per-source diagnostic results.
    /// 中文：按数据源记录的脱敏诊断明细。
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
