//! Pure two-link 5 GHz geometry and the versioned, read-only AP MLO experiment report.
//!
//! A valid plan describes intent only: it neither authorizes transmission nor proves
//! that a driver can create both links in one MLD. Request IDs are not runtime link IDs.
//!
//! 中文：纯双链路 5 GHz 信道几何规划与版本化只读 AP MLO 实验报告；合法规划仅表示意图，
//! 既不授予发射许可，也不证明驱动能在同一 MLD 中拉起双链路。

use serde::Serialize;

use super::channel::{BAND5_ALL, bonded_layout_5g};
use super::{Band, Bandwidth};

/// Read-only experiment operation; there is deliberately no activation variant.
/// 中文：只读实验操作枚举（刻意不提供任何激活变体）。
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum MloExperimentOperation {
    /// Validate and describe the requested geometry without device queries.
    /// 中文：不查询设备，仅校验并生成所请求的双链路信道几何规划。
    Plan,
    /// Plan first, then attempt independent read-only device observations.
    /// 中文：先校验规划，再尝试执行独立的只读设备前置观测。
    Preflight,
}

/// Explicit primary and exact width for one independently modelled link.
/// 中文：单条独立建模链路的显式主信道与精确频宽请求。
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct MloLinkRequest {
    /// Explicit 5 GHz primary; zero/ACS is not supported in this experiment.
    /// 中文：显式 5 GHz 主信道号（本实验不支持 0 / ACS 自动选择）。
    pub primary_channel: u16,
    /// Exact width in MHz; no rounding or fallback is performed.
    /// 中文：精确信道频宽 (MHz)，不做取整或回退。
    pub width_mhz: u16,
}

/// Exactly two links; neither is keyed or deduplicated by band.
/// 中文：包含两条独立链路的实验请求（不按频段去重或作为键）。
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct MloExperimentRequest {
    /// First link's independent geometry.
    /// 中文：第一条链路的独立几何参数。
    pub link_a: MloLinkRequest,
    /// Second link's independent geometry.
    /// 中文：第二条链路的独立几何参数。
    pub link_b: MloLinkRequest,
}

/// Stable, sanitized reason why no plan or observations were produced.
/// 中文：未能生成规划或观测结果的稳定脱敏错误码。
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, thiserror::Error)]
#[serde(rename_all = "snake_case")]
pub enum MloExperimentError {
    /// Local process effective UID is not zero.
    /// 中文：本地进程有效 UID 非 0 (Root)。
    #[error("root_required")]
    RootRequired,
    /// Primary is absent from a complete standard block for the requested width.
    /// 中文：所选主信道不在请求频宽对应的完整标准信道块内。
    #[error("invalid_channel")]
    InvalidChannel,
    /// Width is not exactly 20, 40, 80 or 160 MHz.
    /// 中文：频宽不是精确的 20、40、80 或 160 MHz。
    #[error("invalid_width")]
    InvalidWidth,
    /// Requested occupied frequency intervals intersect.
    /// 中文：两条请求链路占用的频率区间存在重叠。
    #[error("overlapping_links")]
    OverlappingLinks,
    /// Host ADB execution could mix host netlink with device Binder observations.
    /// 中文：主机 ADB 执行会混淆宿主机 netlink 与设备端 Binder 观测，要求本地执行。
    #[error("local_execution_required")]
    LocalExecutionRequired,
}

/// Completion state; `PreflightComplete` means attempted, not passed or supported.
/// 中文：实验完成状态；`PreflightComplete` 仅表示已尝试观测，不代表通过或支持。
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum MloExperimentStatus {
    /// Pure requested geometry is valid.
    /// 中文：请求的纯信道几何参数校验通过。
    Planned,
    /// Independent read attempts finished, possibly with unavailable sources.
    /// 中文：独立只读观测尝试已完成（部分数据源可能不可用）。
    PreflightComplete,
    /// No plan or device observations because effective UID is not zero.
    /// 中文：因有效 UID 非 0，未生成规划或设备观测。
    RootRequired,
    /// No observations because the request's geometry is invalid.
    /// 中文：因请求信道几何非法，未执行设备观测。
    InvalidRequest,
    /// No observations because the caller selected a remote executor.
    /// 中文：因调用方选择了远程执行器，未执行设备观测。
    LocalExecutionRequired,
}

/// One planned link, including all its constituent 20 MHz primaries.
/// 中文：单条已规划链路详情，包含全部组成 20 MHz 子信道。
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct MloExperimentLink {
    /// Stable request label (`link_a` or `link_b`), never a claimed runtime link ID.
    /// 中文：稳定的请求标签（`link_a` 或 `link_b`），绝非运行时链路 ID。
    pub request_id: &'static str,
    /// Requested band; both independent records use `5g` in schema 1.
    /// 中文：请求频段（schema 1 中两条独立记录均为 `5g`）。
    pub band: &'static str,
    /// Selected standard 5 GHz primary.
    /// 中文：选定的标准 5 GHz 主信道号。
    pub primary_channel: u8,
    /// Exact requested channel width.
    /// 中文：精确请求的信道频宽 (MHz)。
    pub width_mhz: u16,
    /// Geometric center of the entire requested block.
    /// 中文：整个请求信道块的几何中心频率 (MHz)。
    pub center_frequency_mhz: u32,
    /// Every constituent 20 MHz primary, in ascending order.
    /// 中文：按升序排列的全部组成 20 MHz 子信道列表。
    pub subchannels: Vec<u8>,
}

/// Planned topology and proposed implementation order, with no executable backend.
/// 中文：已规划拓扑与拟定执行顺序描述（不包含可执行后端）。
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct MloExperimentPlan {
    /// Exactly two independent 5 GHz records, in request order.
    /// 中文：按请求顺序排列的两条独立 5 GHz 链路规划记录。
    pub links: Vec<MloExperimentLink>,
    /// Security intent; credentials are neither read nor exported.
    /// 中文：安全认证意图（不读取也不导出凭据）。
    pub security: &'static str,
    /// EHT is required by the proposed experiment.
    /// 中文：拟定实验是否强制要求 EHT (802.11be)。
    pub eht_required: bool,
    /// Both runtime links would have to belong to a single common MLD.
    /// 中文：两条运行时链路是否必须归属同一共享 MLD。
    pub shared_mld_required: bool,
    /// Proposed future order, not actions performed by this command.
    /// 中文：拟定的未来启动步骤顺序（本命令不会执行）。
    pub startup_steps: [&'static str; 6],
    /// Proposed recovery requirements; no rollback implementation is claimed.
    /// 中文：拟定的恢复步骤要求（不代表已实现回滚）。
    pub recovery_steps: [&'static str; 4],
    /// Always `not_implemented` in this report version.
    /// 中文：本报告版本恒为 `not_implemented`。
    pub execution_backend: &'static str,
    /// Always `not_implemented` in this report version.
    /// 中文：本报告版本恒为 `not_implemented`。
    pub recovery_backend: &'static str,
}

/// Availability of an independent read-only source.
/// 中文：单个独立只读观测数据源的可用状态。
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum MloObservationStatus {
    /// The complete bounded response parsed successfully.
    /// 中文：完整受限响应解析成功。
    Observed,
    /// Source could not be queried, without inferring lack of support.
    /// 中文：无法查询数据源（不据此推断设备不支持）。
    Unavailable,
    /// Response was malformed, inconsistent or exceeded its bound.
    /// 中文：响应格式错误、不一致或超出长度限制。
    InvalidResponse,
    /// The read exceeded its deadline.
    /// 中文：读取超出截止时间。
    TimedOut,
}

/// Independent nl80211 observations for one PHY; none proves an AP link can start.
/// 中文：单个 PHY 的独立 nl80211 观测项（均不能证明 AP 链路可以拉起）。
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct MloPhyObservation {
    /// Kernel PHY index; not an AP interface index or runtime link ID.
    /// 中文：内核 PHY 索引（非 AP 接口索引或运行时链路 ID）。
    pub index: u32,
    /// Presence of `NL80211_ATTR_MLO_SUPPORT` (315).
    /// 中文：是否上报 `NL80211_ATTR_MLO_SUPPORT` (315) 属性。
    pub mlo_support: bool,
    /// Presence of command 148 in supported commands, separately from attribute 315.
    /// 中文：支持命令集中是否包含 148 (`ADD_LINK`)，与属性 315 独立记录。
    pub add_link_command: bool,
    /// Presence of command 149 in supported commands, separately from attribute 315.
    /// 中文：支持命令集中是否包含 149 (`REMOVE_LINK`)，与属性 315 独立记录。
    pub remove_link_command: bool,
}

/// Membership of the entire requested geometry in the observed SAP primary list.
/// 中文：所请求完整信道几何在实测 SAP 主信道列表中的覆盖状态。
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum MloRequestedChannels {
    /// All constituent primaries were listed; concurrency/DFS/CAC remain unverified.
    /// 中文：全部组成主信道均在列表中（并发、DFS 与 CAC 仍未验证）。
    AllListed,
    /// Some, but not all, constituent primaries were listed.
    /// 中文：仅部分组成主信道出现在列表中。
    PartlyListed,
    /// No constituent primary was listed in a successfully observed SAP list.
    /// 中文：在成功观测的 SAP 列表中未出现任何组成主信道。
    NoneListed,
    /// SAP observation was unavailable or invalid.
    /// 中文：SAP 观测不可用或响应非法。
    Unknown,
}

/// Independent driver and SAP observations; not a combined activation decision.
/// 中文：独立的驱动与 SAP 前置观测结果（非综合激活决策）。
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct MloPreflight {
    /// Status of the complete `GET_WIPHY` read.
    /// 中文：完整 `GET_WIPHY` 读取状态。
    pub wiphy_status: MloObservationStatus,
    /// Sanitized PHY observations; empty unless `GET_WIPHY` parsed successfully.
    /// 中文：脱敏后的 PHY 观测列表（仅 `GET_WIPHY` 解析成功时非空）。
    pub phys: Vec<MloPhyObservation>,
    /// Status of the bounded SAP channel read.
    /// 中文：受限 SAP 信道读取状态。
    pub sap_status: MloObservationStatus,
    /// Observed standard 5 GHz primaries, empty when the source failed.
    /// 中文：实测标准 5 GHz 主信道列表（数据源失败时为空）。
    pub sap_channels: Vec<u8>,
    /// List membership only, never a bandwidth or concurrent-transmission permit.
    /// 中文：仅表示列表成员关系，不构成频宽或并发发射许可。
    pub requested_channels: MloRequestedChannels,
}

/// Schema 1 report with explicit nulls and permanent read-only/nonactivation flags.
/// 中文：包含显式 null 字段与永久只读/非激活标记的 Schema 1 实验报告。
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct MloExperimentReport {
    /// Stable schema version for the App parser.
    /// 中文：供 App 解析使用的稳定协议版本号。
    pub schema_version: u8,
    /// Requested read-only operation.
    /// 中文：所请求的只读实验操作类型。
    pub operation: MloExperimentOperation,
    /// Completion or gate result.
    /// 中文：执行完成或门禁拦截状态。
    pub status: MloExperimentStatus,
    /// Always true; even successful preflight never configures a device.
    /// 中文：恒为 true：即使 preflight 成功也绝不修改设备配置。
    pub read_only: bool,
    /// Always false; no runtime experiment backend exists yet.
    /// 中文：恒为 false：当前尚未实现运行时实验后端。
    pub activation_supported: bool,
    /// Sanitized gate/validation failure, otherwise null.
    /// 中文：脱敏门禁或校验失败原因；无错误时为 null。
    pub error: Option<MloExperimentError>,
    /// Pure validated geometry, otherwise null.
    /// 中文：经校验的纯信道几何规划；未通过时为 null。
    pub plan: Option<MloExperimentPlan>,
    /// Independent observations only for a valid Root preflight, otherwise null.
    /// 中文：仅有效 Root preflight 填充的独立观测数据；其余情况为 null。
    pub preflight: Option<MloPreflight>,
}

/// Build a proposed two-link topology from exact 5 GHz channel geometry.
/// 中文：依据精确的 5 GHz 信道几何参数构建拟定双链路拓扑规划。
///
/// # Errors
/// Rejects unsupported widths, incomplete/unknown primary blocks and overlapping
/// occupied intervals. Device support and regulatory availability are not inferred.
/// 中文：拒绝不支持的频宽、不完整或未知主信道块以及频段重叠；不推断设备支持或法规可用性。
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
