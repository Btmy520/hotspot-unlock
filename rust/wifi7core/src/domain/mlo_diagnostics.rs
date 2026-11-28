//! Root-only AP MLO prerequisites and AP observations; no activation claims.
//! 中文：仅 Root 可用的 AP MLO 前置条件与 AP 接口观测诊断模型（不含激活断言）。

use serde::{Deserialize, Deserializer, Serialize};

use super::capabilities::{CapabilityState, ControlState};
use super::links::{LinksState, MultiLinkRuntime, ObservedApInterface};

/// Sanitized outcome of a bounded read-only source.
/// 中文：受限只读数据源的脱敏查询结果状态。
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum SourceStatus {
    /// A complete recognized response was parsed.
    /// 中文：已解析完整且可识别的响应。
    Ok,
    /// A complete resource cache omitted one or both selected keys.
    /// 中文：完整的资源缓存中缺少一个或全部目标键值。
    Incomplete,
    /// A known deadline expired, without relying on error-message text.
    /// 中文：达到预定超时截止时间（不依赖报错文案判断）。
    TimedOut,
    /// Transport, exit status, stderr or response-size checks failed.
    /// 中文：传输、退出码、stderr 或响应大小限制检查失败。
    CommandFailed,
    /// A successful process returned a malformed or contradictory response.
    /// 中文：进程正常退出但返回了格式错误或自相矛盾的响应。
    InvalidResponse,
    /// Query skipped because the executor was not UID 0.
    /// 中文：因执行器非 UID 0 而跳过查询。
    RootRequired,
    /// Query skipped because executor identity could not be established.
    /// 中文：因无法确认执行器身份而跳过查询。
    NotQueried,
}

/// One of the two fixed standard HAL metadata targets.
/// 中文：两个固定的标准 HAL 元数据查询目标之一。
#[derive(Debug, Clone, Copy, PartialEq, Eq, Deserialize, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum HalTarget {
    /// Standard `android.hardware.wifi.IWifi/default` service.
    /// 中文：标准 `android.hardware.wifi.IWifi/default` 服务。
    Wifi,
    /// Standard `android.hardware.wifi.hostapd.IHostapd/default` service.
    /// 中文：标准 `android.hardware.wifi.hostapd.IHostapd/default` 服务。
    Hostapd,
}

/// HAL metadata outcome, independent of radio capability or activation.
/// 中文：HAL 元数据观测结果状态（独立于射频能力或激活状态）。
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum HalStatus {
    /// The service returned a positive stable AIDL interface version.
    /// 中文：服务返回了正整数稳定版 AIDL 接口版本号。
    Observed,
    /// Query skipped because the executor was not UID 0.
    /// 中文：因执行器非 UID 0 而跳过查询。
    RootRequired,
    /// The fixed service was unavailable without starting it.
    /// 中文：目标固定服务当前不可用（不会主动拉起该服务）。
    ServiceUnavailable,
    /// The fixed version transaction is unsupported.
    /// 中文：不支持该固定版本查询事务。
    Unsupported,
    /// The bridge explicitly reported a permission failure.
    /// 中文：桥接层明确上报权限不足错误。
    PermissionDenied,
    /// Response shape, target, identity or values were invalid.
    /// 中文：响应结构、目标、身份或字段值非法。
    InvalidResponse,
    /// The bridge explicitly reported a remote exception.
    /// 中文：桥接层明确上报远程调用异常。
    RemoteError,
    /// A known command deadline expired.
    /// 中文：达到预定命令超时截止时间。
    TimedOut,
    /// Process execution or bounded-output validation failed.
    /// 中文：进程执行或受限输出校验失败。
    CommandFailed,
    /// Query skipped because identity was unavailable.
    /// 中文：因身份不可用而跳过查询。
    NotQueried,
}

/// Known standard `usesMlo` entry version prerequisite, not hardware support.
/// 中文：标准 `usesMlo` 接口版本前置条件判定（不代表硬件支持）。
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum StandardWifiMloApi {
    /// The observed standard `IWifi` interface version is at least 3.
    /// 中文：观测到的标准 `IWifi` 接口版本不低于 3。
    VersionRequirementMet,
    /// The observed standard `IWifi` interface version is below 3.
    /// 中文：观测到的标准 `IWifi` 接口版本低于 3。
    VersionRequirementUnmet,
    /// A standard `IWifi` version was not observed.
    /// 中文：未能观测到标准 `IWifi` 接口版本。
    Unknown,
    /// Query requires verified UID 0.
    /// 中文：查询要求已核验的 UID 0 (Root)。
    RootRequired,
}

/// Actual Framework hotspot gate from its dedicated feature command.
/// 中文：来自专用特性命令的框架层热点能力门控观测。
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct FrameworkGate {
    /// Explicit token observation; not the general Wi-Fi feature bit.
    /// 中文：明确的特性标识观测（非通用 Wi-Fi 特性位）。
    pub state: CapabilityState,
    /// Source completion or sanitized failure reason.
    /// 中文：数据源完成状态或脱敏失败原因。
    pub status: SourceStatus,
}

/// Selected current Framework resource-cache observations.
/// 中文：选定的当前框架层资源缓存观测项。
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct FrameworkResources {
    /// Complete, incomplete, failed or skipped observation.
    /// 中文：完整、缺失、失败或跳过等观测状态。
    pub status: SourceStatus,
    /// Nonnegative current cached AP MLD budget; null if missing or failed.
    /// 中文：当前缓存的非负 AP MLD 预算上限；缺失或失败时为 null。
    pub max_mlds: Option<i32>,
    /// Current cached bridged-AP setting; null if missing or failed.
    /// 中文：当前缓存的桥接 AP 支持配置；缺失或失败时为 null。
    pub bridged_supported: Option<bool>,
}

/// One standard HAL's read-only stable interface metadata.
/// 中文：单个标准 HAL 的只读稳定接口元数据观测结果。
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct HalObservation {
    /// Completion or sanitized failure reason.
    /// 中文：查询完成状态或脱敏失败原因。
    pub status: HalStatus,
    /// Positive standard interface version only when observed.
    /// 中文：仅观测成功时填充的正整数标准接口版本号。
    pub interface_version: Option<i32>,
}

impl HalObservation {
    pub(crate) const fn unavailable(status: HalStatus) -> Self {
        Self {
            status,
            interface_version: None,
        }
    }
}

/// Current AP interfaces, without inferred MLD identities or link IDs.
/// 中文：当前 AP 接口快照（不推断 MLD 标识或链路 ID）。
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct ApSnapshot {
    /// AP-role observation state.
    /// 中文：AP 角色接口观测状态。
    pub state: LinksState,
    /// Source completion or sanitized failure reason.
    /// 中文：数据源完成状态或脱敏失败原因。
    pub status: SourceStatus,
    /// Number of AP interfaces, not a count of MLO links.
    /// 中文：AP 接口数量（非 MLO 链路数量）。
    pub ap_interface_count: Option<usize>,
    /// Sanitized interfaces from one `iw dev` snapshot.
    /// 中文：来自单次 `iw dev` 快照的脱敏接口列表。
    pub interfaces: Vec<ObservedApInterface>,
}

/// Independent versioned Root diagnostic, leaving legacy reports unchanged.
/// 中文：独立版本化的 Root MLO 诊断报告（不影响既有报告协议）。
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct MloDiagnosticsReport {
    /// Schema version, exactly 1.
    /// 中文：协议版本号（固定为 1）。
    pub schema_version: u8,
    /// Actual executor UID, or null when identity could not be verified.
    /// 中文：实际执行器 UID；身份无法核验时为 null。
    pub executor_uid: Option<u32>,
    /// Identity query result.
    /// 中文：身份查询结果状态。
    pub identity_status: SourceStatus,
    /// Dedicated Framework hotspot gate.
    /// 中文：框架层专用热点特性门控观测。
    pub framework_gate: FrameworkGate,
    /// Selected current cache observations, never APK defaults.
    /// 中文：选定的当前资源缓存观测（绝非 APK 默认值）。
    pub framework_resources: FrameworkResources,
    /// Standard `IWifi` metadata; never an OEM interface version.
    /// 中文：标准 `IWifi` 接口元数据（绝非 OEM 私有接口版本）。
    pub wifi_hal: HalObservation,
    /// Standard `IHostapd` metadata; does not imply AP MLO capability.
    /// 中文：标准 `IHostapd` 接口元数据（不代表支持 AP MLO）。
    pub hostapd_hal: HalObservation,
    /// Version prerequisite derived solely from standard `IWifi` metadata.
    /// 中文：仅依据标准 `IWifi` 元数据推导的版本前置判定。
    pub standard_wifi_mlo_api: StandardWifiMloApi,
    /// Independent current AP-interface snapshot.
    /// 中文：独立的当前 AP 接口快照。
    pub ap_snapshot: ApSnapshot,
    /// Product activation implementation status.
    /// 中文：产品层 AP MLO 激活能力实现状态。
    pub ap_mlo_control: ControlState,
    /// Product HBS activation implementation status.
    /// 中文：产品层 HBS 激活能力实现状态。
    pub hbs_control: ControlState,
    /// Direct AP MLO runtime evidence is not collected by this command.
    /// 中文：本命令不采集直接的 AP MLO 运行时证据。
    pub ap_mlo_runtime: MultiLinkRuntime,
    /// Simultaneous high-band transmission evidence is not collected.
    /// 中文：本命令不采集高双频并发发射证据。
    pub hbs_runtime: MultiLinkRuntime,
}

impl Default for MloDiagnosticsReport {
    fn default() -> Self {
        Self {
            schema_version: 1,
            executor_uid: None,
            identity_status: SourceStatus::NotQueried,
            framework_gate: FrameworkGate {
                state: CapabilityState::Unknown,
                status: SourceStatus::NotQueried,
            },
            framework_resources: FrameworkResources {
                status: SourceStatus::NotQueried,
                max_mlds: None,
                bridged_supported: None,
            },
            wifi_hal: HalObservation::unavailable(HalStatus::NotQueried),
            hostapd_hal: HalObservation::unavailable(HalStatus::NotQueried),
            standard_wifi_mlo_api: StandardWifiMloApi::Unknown,
            ap_snapshot: ApSnapshot {
                state: LinksState::Unknown,
                status: SourceStatus::NotQueried,
                ap_interface_count: None,
                interfaces: Vec::new(),
            },
            ap_mlo_control: ControlState::NotImplemented,
            hbs_control: ControlState::NotImplemented,
            ap_mlo_runtime: MultiLinkRuntime::Unknown,
            hbs_runtime: MultiLinkRuntime::Unknown,
        }
    }
}

fn required_nullable<'de, D, T>(deserializer: D) -> Result<Option<T>, D::Error>
where
    D: Deserializer<'de>,
    T: Deserialize<'de>,
{
    Option::deserialize(deserializer)
}

#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
struct HalResponse {
    schema_version: u8,
    executor_uid: u32,
    #[serde(deserialize_with = "required_nullable")]
    target: Option<HalTarget>,
    status: String,
    #[serde(deserialize_with = "required_nullable")]
    interface_version: Option<i32>,
}

pub(crate) fn decode_hal_response(text: &str, target: HalTarget, uid: u32) -> HalObservation {
    let invalid = HalObservation::unavailable(HalStatus::InvalidResponse);
    let Ok(response) = serde_json::from_str::<HalResponse>(text) else {
        return invalid;
    };
    if response.schema_version != 1 || response.executor_uid != uid || response.target != Some(target) {
        return invalid;
    }
    if response.status == "observed" {
        return if uid == 0 && response.interface_version.is_some_and(|value| value > 0) {
            HalObservation {
                status: HalStatus::Observed,
                interface_version: response.interface_version,
            }
        } else {
            invalid
        };
    }
    if response.interface_version.is_some() {
        return invalid;
    }
    let status = match response.status.as_str() {
        "root_required" if uid != 0 => HalStatus::RootRequired,
        "service_unavailable" => HalStatus::ServiceUnavailable,
        "unsupported" => HalStatus::Unsupported,
        "permission_denied" => HalStatus::PermissionDenied,
        "invalid_response" | "invalid_request" => HalStatus::InvalidResponse,
        "remote_error" => HalStatus::RemoteError,
        _ => return invalid,
    };
    HalObservation::unavailable(status)
}

#[cfg(test)]
mod tests {
    use super::*;

    const OBSERVED: &str =
        r#"{"schema_version":1,"executor_uid":0,"target":"wifi","status":"observed","interface_version":1}"#;

    #[test]
    fn metadata_versions_are_positive_and_target_identity_bound() {
        for target in [HalTarget::Wifi, HalTarget::Hostapd] {
            for version in [1, 2, 3, i32::MAX] {
                let name = if target == HalTarget::Wifi {
                    "wifi"
                } else {
                    "hostapd"
                };
                let text = OBSERVED.replace("\"wifi\"", &format!("\"{name}\"")).replace(
                    "\"interface_version\":1",
                    &format!("\"interface_version\":{version}"),
                );
                let observed = decode_hal_response(&text, target, 0);
                assert_eq!(observed.status, HalStatus::Observed);
                assert_eq!(observed.interface_version, Some(version));
                assert_eq!(
                    decode_hal_response(&text, target, 2000).status,
                    HalStatus::InvalidResponse
                );
            }
        }
        assert_eq!(
            decode_hal_response(OBSERVED, HalTarget::Hostapd, 0).status,
            HalStatus::InvalidResponse
        );
    }

    #[test]
    fn exact_wire_fields_reject_missing_duplicates_unknown_coercions_and_bad_states() {
        let mut variants = vec![
            String::new(),
            "[]".into(),
            "null".into(),
            format!("{OBSERVED}\n{OBSERVED}"),
        ];
        for (from, to) in [
            ("\"schema_version\":1", "\"schema_version\":2"),
            ("\"schema_version\":1", "\"schema_version\":1.0"),
            ("\"schema_version\":1,", ""),
            ("\"executor_uid\":0", "\"executor_uid\":null"),
            ("\"executor_uid\":0", "\"executor_uid\":2000"),
            ("\"executor_uid\":0", "\"executor_uid\":-1"),
            ("\"executor_uid\":0", "\"executor_uid\":4294967296"),
            ("\"executor_uid\":0", "\"executor_uid\":\"0\""),
            ("\"executor_uid\":0", "\"executor_uid\":false"),
            ("\"executor_uid\":0,", ""),
            ("\"target\":\"wifi\"", "\"target\":null"),
            ("\"target\":\"wifi\"", "\"target\":\"oem\""),
            ("\"target\":\"wifi\",", ""),
            ("\"status\":\"observed\"", "\"status\":\"unsupported\""),
            ("\"status\":\"observed\"", "\"status\":\"future\""),
            ("\"status\":\"observed\",", ""),
            ("\"interface_version\":1", "\"interface_version\":null"),
            ("\"interface_version\":1", "\"interface_version\":0"),
            ("\"interface_version\":1", "\"interface_version\":-1"),
            ("\"interface_version\":1", "\"interface_version\":2147483648"),
            ("\"interface_version\":1", "\"interface_version\":1.0"),
            ("\"interface_version\":1", "\"interface_version\":\"1\""),
            ("\"interface_version\":1", "\"interface_version\":true"),
            (",\"interface_version\":1", ""),
            (
                "\"schema_version\":1",
                "\"schema_version\":1,\"schema_version\":1",
            ),
            ("\"executor_uid\":0", "\"executor_uid\":0,\"executor_uid\":0"),
            ("\"target\":\"wifi\"", "\"target\":\"wifi\",\"target\":\"wifi\""),
            (
                "\"status\":\"observed\"",
                "\"status\":\"observed\",\"status\":\"observed\"",
            ),
            (
                "\"interface_version\":1",
                "\"interface_version\":1,\"interface_version\":1",
            ),
            (
                "\"schema_version\":1",
                "\"schema_version\":1,\"private_ssid\":\"secret\"",
            ),
        ] {
            variants.push(OBSERVED.replace(from, to));
        }
        for text in variants {
            assert_eq!(
                decode_hal_response(&text, HalTarget::Wifi, 0),
                HalObservation::unavailable(HalStatus::InvalidResponse),
                "{text}"
            );
        }
    }

    #[test]
    fn explicit_bridge_errors_remain_distinct_without_value_or_invented_support() {
        for (wire, status) in [
            ("service_unavailable", HalStatus::ServiceUnavailable),
            ("unsupported", HalStatus::Unsupported),
            ("permission_denied", HalStatus::PermissionDenied),
            ("invalid_response", HalStatus::InvalidResponse),
            ("remote_error", HalStatus::RemoteError),
            ("invalid_request", HalStatus::InvalidResponse),
            ("root_required", HalStatus::InvalidResponse),
            ("timed_out", HalStatus::InvalidResponse),
            ("not_queried", HalStatus::InvalidResponse),
            ("command_failed", HalStatus::InvalidResponse),
        ] {
            let text = OBSERVED
                .replace("\"observed\"", &format!("\"{wire}\""))
                .replace("\"interface_version\":1", "\"interface_version\":null");
            assert_eq!(
                decode_hal_response(&text, HalTarget::Wifi, 0),
                HalObservation::unavailable(status),
                "{wire}"
            );
        }
        let nonroot = OBSERVED
            .replace("\"observed\"", "\"root_required\"")
            .replace("\"executor_uid\":0", "\"executor_uid\":2000")
            .replace("\"interface_version\":1", "\"interface_version\":null");
        assert_eq!(
            decode_hal_response(&nonroot, HalTarget::Wifi, 2000).status,
            HalStatus::RootRequired
        );
    }

    #[test]
    fn java_bridge_fixtures_obey_core_identity_target_and_failure_contract() {
        let mut cases = 0;
        for line in include_str!("../../tests/fixtures/mlo-hal-bridge-responses.jsonl").lines() {
            let raw: serde_json::Value = serde_json::from_str(line).expect("Java fixture JSON");
            let target = if raw["target"] == "hostapd" {
                HalTarget::Hostapd
            } else {
                HalTarget::Wifi
            };
            let observed = decode_hal_response(line, target, 0);
            let expected = if raw["executor_uid"] != 0 || raw["target"].is_null() {
                HalStatus::InvalidResponse
            } else {
                match raw["status"].as_str().expect("status") {
                    "observed" => HalStatus::Observed,
                    "service_unavailable" => HalStatus::ServiceUnavailable,
                    "unsupported" => HalStatus::Unsupported,
                    "permission_denied" => HalStatus::PermissionDenied,
                    "remote_error" => HalStatus::RemoteError,
                    "invalid_request" | "invalid_response" => HalStatus::InvalidResponse,
                    unexpected => panic!("unexpected Root bridge state {unexpected}"),
                }
            };
            assert_eq!(observed.status, expected, "{line}");
            assert_eq!(
                observed.interface_version.is_some(),
                expected == HalStatus::Observed
            );
            cases += 1;
        }
        assert_eq!(cases, 119);
    }
}
