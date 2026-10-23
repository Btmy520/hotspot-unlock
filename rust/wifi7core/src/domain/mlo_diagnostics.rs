//! Root-only AP MLO prerequisites and AP observations; no activation claims.

use serde::{Deserialize, Deserializer, Serialize};

use super::capabilities::{CapabilityState, ControlState};
use super::links::{LinksState, MultiLinkRuntime, ObservedApInterface};

/// Sanitized outcome of a bounded read-only source.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum SourceStatus {
    /// A complete recognized response was parsed.
    Ok,
    /// A complete resource cache omitted one or both selected keys.
    Incomplete,
    /// A known deadline expired, without relying on error-message text.
    TimedOut,
    /// Transport, exit status, stderr or response-size checks failed.
    CommandFailed,
    /// A successful process returned a malformed or contradictory response.
    InvalidResponse,
    /// Query skipped because the executor was not UID 0.
    RootRequired,
    /// Query skipped because executor identity could not be established.
    NotQueried,
}

/// One of the two fixed standard HAL metadata targets.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Deserialize, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum HalTarget {
    /// Standard `android.hardware.wifi.IWifi/default` service.
    Wifi,
    /// Standard `android.hardware.wifi.hostapd.IHostapd/default` service.
    Hostapd,
}

/// HAL metadata outcome, independent of radio capability or activation.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum HalStatus {
    /// The service returned a positive stable AIDL interface version.
    Observed,
    /// Query skipped because the executor was not UID 0.
    RootRequired,
    /// The fixed service was unavailable without starting it.
    ServiceUnavailable,
    /// The fixed version transaction is unsupported.
    Unsupported,
    /// The bridge explicitly reported a permission failure.
    PermissionDenied,
    /// Response shape, target, identity or values were invalid.
    InvalidResponse,
    /// The bridge explicitly reported a remote exception.
    RemoteError,
    /// A known command deadline expired.
    TimedOut,
    /// Process execution or bounded-output validation failed.
    CommandFailed,
    /// Query skipped because identity was unavailable.
    NotQueried,
}

/// Known standard `usesMlo` entry version prerequisite, not hardware support.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum StandardWifiMloApi {
    /// The observed standard `IWifi` interface version is at least 3.
    VersionRequirementMet,
    /// The observed standard `IWifi` interface version is below 3.
    VersionRequirementUnmet,
    /// A standard `IWifi` version was not observed.
    Unknown,
    /// Query requires verified UID 0.
    RootRequired,
}

/// Actual Framework hotspot gate from its dedicated feature command.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct FrameworkGate {
    /// Explicit token observation; not the general Wi-Fi feature bit.
    pub state: CapabilityState,
    /// Source completion or sanitized failure reason.
    pub status: SourceStatus,
}

/// Selected current Framework resource-cache observations.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct FrameworkResources {
    /// Complete, incomplete, failed or skipped observation.
    pub status: SourceStatus,
    /// Nonnegative current cached AP MLD budget; null if missing or failed.
    pub max_mlds: Option<i32>,
    /// Current cached bridged-AP setting; null if missing or failed.
    pub bridged_supported: Option<bool>,
}

/// One standard HAL's read-only stable interface metadata.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct HalObservation {
    /// Completion or sanitized failure reason.
    pub status: HalStatus,
    /// Positive standard interface version only when observed.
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
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct ApSnapshot {
    /// AP-role observation state.
    pub state: LinksState,
    /// Source completion or sanitized failure reason.
    pub status: SourceStatus,
    /// Number of AP interfaces, not a count of MLO links.
    pub ap_interface_count: Option<usize>,
    /// Sanitized interfaces from one `iw dev` snapshot.
    pub interfaces: Vec<ObservedApInterface>,
}

/// Independent versioned Root diagnostic, leaving legacy reports unchanged.
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct MloDiagnosticsReport {
    /// Schema version, exactly 1.
    pub schema_version: u8,
    /// Actual executor UID, or null when identity could not be verified.
    pub executor_uid: Option<u32>,
    /// Identity query result.
    pub identity_status: SourceStatus,
    /// Dedicated Framework hotspot gate.
    pub framework_gate: FrameworkGate,
    /// Selected current cache observations, never APK defaults.
    pub framework_resources: FrameworkResources,
    /// Standard `IWifi` metadata; never an OEM interface version.
    pub wifi_hal: HalObservation,
    /// Standard `IHostapd` metadata; does not imply AP MLO capability.
    pub hostapd_hal: HalObservation,
    /// Version prerequisite derived solely from standard `IWifi` metadata.
    pub standard_wifi_mlo_api: StandardWifiMloApi,
    /// Independent current AP-interface snapshot.
    pub ap_snapshot: ApSnapshot,
    /// Product activation implementation status.
    pub ap_mlo_control: ControlState,
    /// Product HBS activation implementation status.
    pub hbs_control: ControlState,
    /// Direct AP MLO runtime evidence is not collected by this command.
    pub ap_mlo_runtime: MultiLinkRuntime,
    /// Simultaneous high-band transmission evidence is not collected.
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
