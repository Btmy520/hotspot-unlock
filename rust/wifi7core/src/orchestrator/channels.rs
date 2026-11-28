//! Intersect standard channel/width rules with the device's current SAP capabilities.
//! 中文：将标准信道/频宽规则与设备当前 SAP 可用信道能力取交集。

use crate::domain::{Band, ChannelPlanner, RadioProfile, channel};
use crate::exec::PrivilegeExecutor;

use super::{BridgeRequest, OrchestratorError, bridge};

#[derive(serde::Deserialize)]
#[serde(untagged)]
enum ChannelReply {
    Frequencies(Vec<u32>),
    Unsupported { unsupported: bool },
}

/// Query usable hotspot primaries. Only an explicitly unsupported Binder API
/// permits a fallback to the current `SoftAP` capability in `dumpsys wifi`.
/// An empty capability remains empty; failures never become a static channel list.
/// 中文：查询当前可用热点主信道；仅当 Binder 接口明确不支持时才回退至 `dumpsys wifi` 的当前能力。
///
/// # Errors
/// Returns Binder, permission, decoding or ambiguous/missing capability failures.
/// No query changes device configuration.
pub fn query_channels(
    profile: &RadioProfile,
    bridge_path: &str,
    executor: &dyn PrivilegeExecutor,
) -> Result<Vec<u8>, OrchestratorError> {
    query_channels_inner(*profile, bridge_path, executor, true)
}

// Diagnostics must not collect a full system dump when the Binder API is absent.
pub(super) fn query_channels_without_fallback(
    profile: RadioProfile,
    bridge_path: &str,
    executor: &dyn PrivilegeExecutor,
) -> Result<Vec<u8>, OrchestratorError> {
    query_channels_inner(profile, bridge_path, executor, false)
}

fn query_channels_inner(
    profile: RadioProfile,
    bridge_path: &str,
    executor: &dyn PrivilegeExecutor,
    allow_dump_fallback: bool,
) -> Result<Vec<u8>, OrchestratorError> {
    let scanner_band = match profile.band {
        Band::B2G4 => 1,
        Band::B5G => 6,
        Band::B6G => 8,
    };
    let command = bridge::bridge_command(bridge_path, &BridgeRequest::Channels { scanner_band })?;
    let output = executor.exec_checked(&command)?;
    bridge::check_bridge_output(&output)?;
    let frequencies = match serde_json::from_str(output.stdout.trim())? {
        ChannelReply::Frequencies(frequencies) => frequencies,
        ChannelReply::Unsupported { unsupported: true } if allow_dump_fallback => {
            let dump = executor.exec_checked("dumpsys wifi")?;
            current_sap_frequencies(&dump.stdout, profile.band)?
        }
        ChannelReply::Unsupported { .. } => {
            return Err(OrchestratorError::ChannelCapability(
                "SAP channel API unavailable or invalid bridge response".into(),
            ));
        }
    };
    Ok(filter_channels(profile, &frequencies))
}

// Read only current manager capability lines, never historical events or scanner
// frequencies. Multiple manager snapshots must agree, including the driver country.
fn current_sap_frequencies(dump: &str, band: Band) -> Result<Vec<u32>, OrchestratorError> {
    let unavailable =
        || OrchestratorError::ChannelCapability("missing or inconsistent current SAP capability".into());
    let field = match band {
        Band::B2G4 => "SupportedChannelListIn24g[",
        Band::B5G => "SupportedChannelListIn5g[",
        Band::B6G => "SupportedChannelListIn6g[",
    };
    let mut current = None;
    for line in dump
        .lines()
        .filter_map(|line| line.trim().strip_prefix("mCurrentSoftApCapability:"))
    {
        let (_, country) = line
            .split_once("mCountryCodeFromDriver")
            .ok_or_else(unavailable)?;
        let country = country.trim();
        if country.len() != 2 || !country.bytes().all(|byte| byte.is_ascii_uppercase()) {
            return Err(unavailable());
        }
        let (_, rest) = line.split_once(field).ok_or_else(unavailable)?;
        let (list, _) = rest.split_once(']').ok_or_else(unavailable)?;
        let mut channels = Vec::new();
        if !list.trim().is_empty() {
            for token in list.split(',') {
                let primary = token.trim().parse::<u8>().map_err(|_| unavailable())?;
                if !band.is_valid_channel(primary) {
                    return Err(unavailable());
                }
                channels.push(primary);
            }
        }
        channels.sort_unstable();
        channels.dedup();
        let snapshot = (country, channels);
        if let Some(previous) = &current {
            if previous != &snapshot {
                return Err(unavailable());
            }
        } else {
            current = Some(snapshot);
        }
    }
    let (_, channels) = current.ok_or_else(unavailable)?;
    Ok(channels
        .into_iter()
        .map(|primary| band.frequency_of(primary))
        .collect())
}

fn filter_channels(profile: RadioProfile, frequencies: &[u32]) -> Vec<u8> {
    let candidates = ChannelPlanner::plan(&profile);
    let available: Vec<u8> = candidates
        .iter()
        .copied()
        .filter(|primary| frequencies.contains(&profile.band.frequency_of(*primary)))
        .collect();
    if profile.band != Band::B6G {
        return available;
    }
    available
        .iter()
        .copied()
        .filter(|primary| channel::has_complete_6g_block(*primary, profile.bandwidth, &available))
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::domain::Bandwidth;

    // PHY120, CN, getUsableChannels(scannerBand=6, operationMode=SAP, filter=0).
    const PHY120_SAP: &[u32] = include!("../../tests/fixtures/phy120-sap-frequencies.rs");

    #[test]
    fn device_capability_and_width_both_limit_the_list() {
        let mut profile = RadioProfile::default();
        assert_eq!(filter_channels(profile, PHY120_SAP), [36, 40, 44, 48]);
        profile.bandwidth = Bandwidth::W80;
        assert_eq!(
            filter_channels(profile, PHY120_SAP),
            [36, 40, 44, 48, 149, 153, 157, 161]
        );
        profile.bandwidth = Bandwidth::W20;
        assert!(filter_channels(profile, PHY120_SAP).contains(&165));
        assert_eq!(filter_channels(profile, &[]), [] as [u8; 0]);
    }

    #[test]
    fn dfs_primaries_appear_only_when_reported_usable_for_sap() {
        assert_eq!(
            filter_channels(RadioProfile::default(), &[5260, 5280, 5300, 5320]),
            [52, 56, 60, 64]
        );
    }

    #[test]
    fn binder_query_transports_the_sap_band_and_rejects_errors() {
        let exec = crate::exec::mock::MockExecutor::new().on_ok("app_process", "[5180,5200]");
        assert_eq!(
            query_channels(&RadioProfile::default(), "/test.dex", &exec).expect("channels"),
            [36, 40]
        );
        assert!(exec.commands()[0].contains(r#""op":"channels","scanner_band":6"#));
        let invalid = crate::exec::mock::MockExecutor::new().on_ok("app_process", "Permission is required.");
        assert!(query_channels(&RadioProfile::default(), "/test.dex", &invalid).is_err());
    }

    fn unsupported_api() -> crate::exec::mock::MockExecutor {
        crate::exec::mock::MockExecutor::new().on_ok("app_process", r#"{"unsupported":true}"#)
    }

    #[test]
    fn unsupported_api_falls_back_to_real_current_capability_without_inventing_channels() {
        let dump = include_str!("../../tests/fixtures/phy120-current-sap-cn.txt");
        let profile = RadioProfile {
            band: Band::B6G,
            bandwidth: Bandwidth::W20,
            ..Default::default()
        };
        let exec = unsupported_api().on_ok("dumpsys wifi", dump);
        assert_eq!(
            query_channels(&profile, "/test.dex", &exec).expect("authoritative empty"),
            [] as [u8; 0]
        );
        assert_eq!(exec.commands().len(), 2);
        let profile5 = RadioProfile {
            bandwidth: Bandwidth::W80,
            ..Default::default()
        };
        assert_eq!(
            query_channels(&profile5, "/test.dex", &exec).expect("5g fallback"),
            [36, 40, 44, 48, 52, 56, 60, 64, 149, 153, 157, 161]
        );
    }

    #[test]
    fn fallback_rejects_history_missing_malformed_or_conflicting_snapshots() {
        for dump in [
            "rec[1]: mCurrentSoftApCapability: SupportedChannelListIn6g[5] mCountryCodeFromDriverCN",
            "mCurrentSoftApCapability: SupportedChannelListIn5g[] mCountryCodeFromDriverCN",
            "mCurrentSoftApCapability: SupportedChannelListIn6g[5] mCountryCodeFromDrivernull",
            "mCurrentSoftApCapability: SupportedChannelListIn6g[5,] mCountryCodeFromDriverCN",
            "mCurrentSoftApCapability: SupportedChannelListIn6g[3] mCountryCodeFromDriverCN",
            "mCurrentSoftApCapability: SupportedChannelListIn6g[] mCountryCodeFromDriverCN\nmCurrentSoftApCapability: SupportedChannelListIn6g[5] mCountryCodeFromDriverCN",
            "mCurrentSoftApCapability: SupportedChannelListIn6g[] mCountryCodeFromDriverCN\nmCurrentSoftApCapability: SupportedChannelListIn6g[] mCountryCodeFromDriverUS",
        ] {
            assert!(current_sap_frequencies(dump, Band::B6G).is_err(), "{dump}");
        }
    }

    #[test]
    fn empty_api_permission_error_and_bad_reply_do_not_trigger_fallback() {
        use crate::exec::{Output, mock::MockExecutor};
        let profile = RadioProfile {
            band: Band::B6G,
            ..Default::default()
        };
        let empty = MockExecutor::new().on_ok("app_process", "[]");
        assert_eq!(
            query_channels(&profile, "/test.dex", &empty).expect("empty"),
            [] as [u8; 0]
        );
        assert_eq!(empty.commands().len(), 1);
        for output in [
            Output {
                status: 1,
                stderr: "SecurityException: permission required".into(),
                stdout: String::new(),
            },
            Output {
                stdout: "not JSON".into(),
                ..Output::default()
            },
            Output {
                stdout: r#"{"unsupported":false}"#.into(),
                ..Output::default()
            },
        ] {
            let exec = MockExecutor::new().on("app_process", output);
            assert!(query_channels(&profile, "/test.dex", &exec).is_err());
            assert_eq!(exec.commands().len(), 1);
        }
    }

    #[test]
    fn six_ghz_queries_include_non_psc_but_reject_incomplete_device_blocks() {
        let mut profile = RadioProfile {
            band: Band::B6G,
            bandwidth: Bandwidth::W20,
            ..Default::default()
        };
        assert_eq!(
            filter_channels(profile, &[5935, 5955, 5975, 7115, 5976]),
            [1, 2, 5, 233]
        );
        profile.bandwidth = Bandwidth::W80;
        assert_eq!(
            filter_channels(profile, &[5955, 5975, 5995, 6015, 7115]),
            [1, 5, 9, 13]
        );
        assert_eq!(filter_channels(profile, &[5955, 5975, 6015]), [] as [u8; 0]);
        assert_eq!(
            current_sap_frequencies(
                "mCurrentSoftApCapability: SupportedChannelListIn6g[1, 2, 5] mCountryCodeFromDriverCN",
                Band::B6G
            )
            .expect("fallback"),
            [5955, 5935, 5975]
        );
    }
}
