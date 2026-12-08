//! Verify the running radio after the framework accepts a start request.
//! 中文：在系统框架受理热点启动请求后，经连续采样核对实测运行射频状态。

use std::time::{Duration, Instant};

use crate::domain::RadioProfile;
use crate::exec::PrivilegeExecutor;
use crate::status::HotspotState;

use super::OrchestratorError;

// Fits inside the Android command deadline while allowing asynchronous AP startup
// without stalling 90 s when firmware has already settled on a downgraded radio.
const STARTUP_TIMEOUT: Duration = Duration::from_secs(35);
const SAMPLE_INTERVAL: Duration = Duration::from_millis(500);
// 12 consecutive identical mismatched running snapshots (~6 s) indicate firmware
// has settled on a fallback width/channel rather than still booting.
const STABLE_MISMATCH_SAMPLES: usize = 12;

fn wifi7_stripped(profile: RadioProfile, state: &HotspotState) -> bool {
    profile.wifi7 && (state.wifi7_explicitly_disabled || state.hostapd_11be_enabled == Some(false))
}

fn matches_request(profile: RadioProfile, state: &HotspotState) -> bool {
    state.is_running
        && state.ap_instance_count == 1
        && state.band == Some(profile.band)
        && state.bandwidth_mhz == Some(profile.bandwidth.mhz())
        && profile.channel.is_none_or(|channel| state.channel == channel)
        && !wifi7_stripped(profile, state)
}

pub(super) fn verify_radio(
    profile: RadioProfile,
    executor: &dyn PrivilegeExecutor,
) -> Result<HotspotState, OrchestratorError> {
    verify_samples(
        profile,
        || HotspotState::query(executor).map_err(Into::into),
        || {
            std::thread::sleep(SAMPLE_INTERVAL);
        },
        STARTUP_TIMEOUT,
    )
}

#[inline]
fn timeout_error(profile: RadioProfile, state: &HotspotState) -> OrchestratorError {
    let req_b = profile.band.key();
    let req_w = profile.bandwidth.mhz();
    let req_ch = profile.channel.unwrap_or(0);
    let obs_b = state.band.map_or("--", crate::domain::Band::key);
    let obs_w = state.bandwidth_mhz.unwrap_or(0);
    let dfs = profile.band == crate::domain::Band::B5G && (52..=144).contains(&req_ch) && !state.is_running;
    let hint_en = if dfs { " (DFS)" } else { "" };
    let hint_zh = if dfs { "（DFS 信道）" } else { "" };
    OrchestratorError::RadioVerification(format!(
        "requested {req_b} ch {req_ch} ({req_w} MHz); observed running={}, {obs_b} ch {}, {obs_w} MHz{hint_en} | 请求 {req_b} 信道 {req_ch}（{req_w} MHz），实测 running={} / {obs_b} 信道 {} / {obs_w} MHz{hint_zh}",
        state.is_running, state.channel, state.is_running, state.channel,
    ))
}

fn mismatch_message(profile: RadioProfile, state: &HotspotState) -> String {
    let actual_band = state.band.map_or("?", crate::domain::Band::key);
    let actual_width = state
        .bandwidth_mhz
        .map_or_else(|| "?".to_string(), |w| format!("{w} MHz"));
    if wifi7_stripped(profile, state) {
        "System disabled 802.11be (Wi-Fi 7) for this SoftAP configuration; hotspot fell back to Wi-Fi 6. Verify WPA3 / WPA2+WPA3 security and 11be overlay support. | 系统在启动时禁用了 802.11be（Wi-Fi 7），热点已回落为 Wi-Fi 6；请确认安全模式为 WPA3 或 WPA2/WPA3 混合并检查 11be 覆盖开关。"
            .to_string()
    } else if profile.band == crate::domain::Band::B5G
        && profile.bandwidth == crate::domain::Bandwidth::W160
        && state.bandwidth_mhz.is_some_and(|w| w < 160)
    {
        if state.sta_connected {
            let sta_band = state
                .sta_frequency
                .and_then(crate::domain::Band::from_frequency)
                .map_or("Wi-Fi", crate::domain::Band::display_name);
            format!(
                "Phone Wi-Fi ({sta_band}) is connected; driver STA+AP concurrency limits 5 GHz hotspot to {actual_width} (ch {}, requested 160 MHz). Turn off phone Wi-Fi and retry. | 手机正连接 {sta_band} Wi-Fi，驱动 STA+AP 并发已将 5 GHz 热点限制为 {actual_width}（信道 {}，请求 160 MHz）。请关闭手机 Wi-Fi 后重试。",
                state.channel, state.channel,
            )
        } else {
            format!(
                "Firmware settled on {actual_band} ch {} ({actual_width}, requested 160 MHz) with phone Wi-Fi disconnected; check country code or DFS channel policy. | 手机未连接 Wi-Fi，但固件仍运行于 {actual_band} 信道 {}（{actual_width}，请求 160 MHz），请检查国家码或 DFS 信道策略。",
                state.channel, state.channel,
            )
        }
    } else if profile.band == crate::domain::Band::B2G4
        && profile.bandwidth == crate::domain::Bandwidth::W40
        && state.bandwidth_mhz.is_some_and(|w| w < 40)
    {
        let sta_on_2g4 = state.sta_connected
            && state.sta_frequency.and_then(crate::domain::Band::from_frequency)
                == Some(crate::domain::Band::B2G4);
        if sta_on_2g4 {
            format!(
                "2.4 GHz hotspot settled on {actual_width} (ch {}, requested 40 MHz) with 2.4 GHz phone Wi-Fi connected; driver concurrency or 802.11n OBSS coexistence limited bandwidth. | 2.4 GHz 热点稳定运行于 {actual_width}（信道 {}，请求 40 MHz），当前手机正连接 2.4 GHz Wi-Fi，驱动并发或 802.11n OBSS 共存已限制频宽。",
                state.channel, state.channel,
            )
        } else {
            format!(
                "2.4 GHz hotspot settled on {actual_width} (ch {}, requested 40 MHz) due to 802.11n OBSS coexistence or driver 2.4 GHz channel-bonding limit (check gChannelBondingMode24GHz=1). | 2.4 GHz 热点因 802.11n OBSS 邻区共存扫描或驱动 2.4 GHz 信道捆绑限制稳定于 {actual_width}（信道 {}，请求 40 MHz；请检查 gChannelBondingMode24GHz=1）。",
                state.channel, state.channel,
            )
        }
    } else if profile.channel.is_some_and(|ch| state.channel != ch)
        && state.sta_connected
        && state.sta_frequency == Some(state.frequency)
    {
        let req_ch = profile.channel.unwrap_or(0);
        format!(
            "Phone Wi-Fi is connected on {actual_band} ch {}; driver SCC forced hotspot to ch {} (requested ch {req_ch}). Turn off phone Wi-Fi and retry. | 手机正连接 {actual_band} 信道 {} Wi-Fi，驱动同频并发（SCC）已将热点锁在信道 {}（请求信道 {req_ch}）。请关闭手机 Wi-Fi 后重试。",
            state.channel, state.channel, state.channel, state.channel,
        )
    } else {
        let req_ch_en = profile
            .channel
            .map_or_else(|| "ACS".to_string(), |c| format!("ch {c}"));
        let req_ch_zh = profile
            .channel
            .map_or_else(|| "自动信道".to_string(), |c| format!("信道 {c}"));
        format!(
            "Firmware settled on {actual_band} ch {} ({actual_width}), requested {} {req_ch_en} ({} MHz) | 固件实际稳定运行于 {actual_band} 信道 {}（{actual_width}），与请求的 {} {req_ch_zh}（{} MHz）不符",
            state.channel,
            profile.band.key(),
            profile.bandwidth.mhz(),
            state.channel,
            profile.band.key(),
            profile.bandwidth.mhz(),
        )
    }
}

fn verify_samples(
    profile: RadioProfile,
    mut query: impl FnMut() -> Result<HotspotState, OrchestratorError>,
    mut wait: impl FnMut(),
    timeout: Duration,
) -> Result<HotspotState, OrchestratorError> {
    let deadline = Instant::now() + timeout;
    let mut previous_match = None;
    let mut previous_mismatch = None;
    let mut mismatch_streak = 0usize;
    loop {
        let state = query()?;
        if matches_request(profile, &state) {
            let radio = (state.frequency, state.bandwidth_mhz);
            if previous_match == Some(radio) {
                return Ok(state);
            }
            previous_match = Some(radio);
            previous_mismatch = None;
            mismatch_streak = 0;
        } else {
            previous_match = None;
            if state.is_running && state.ap_instance_count == 1 && state.frequency > 0 {
                let observed = (state.band, state.frequency, state.bandwidth_mhz);
                if previous_mismatch == Some(observed) {
                    mismatch_streak += 1;
                } else {
                    previous_mismatch = Some(observed);
                    mismatch_streak = 1;
                }
                if mismatch_streak >= STABLE_MISMATCH_SAMPLES {
                    return Err(OrchestratorError::RadioVerification(mismatch_message(
                        profile, &state,
                    )));
                }
            } else {
                previous_mismatch = None;
                mismatch_streak = 0;
            }
        }
        if Instant::now() >= deadline {
            return Err(timeout_error(profile, &state));
        }
        wait();
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::domain::Band;

    fn running(channel: u8, width: u16) -> HotspotState {
        HotspotState {
            is_running: true,
            ap_instance_count: 1,
            band: Some(Band::B5G),
            channel,
            frequency: 5000 + u32::from(channel) * 5,
            bandwidth_mhz: Some(width),
            ..HotspotState::default()
        }
    }

    #[test]
    fn explicit_channel_rejects_fallback_and_width_downgrade() {
        let profile = RadioProfile {
            channel: Some(40),
            ..RadioProfile::default()
        };
        assert!(!matches_request(profile, &running(44, 160)));
        assert!(!matches_request(profile, &running(40, 80)));
        assert!(matches_request(profile, &running(40, 160)));
        assert!(matches_request(RadioProfile::default(), &running(44, 160)));
    }

    #[test]
    fn startup_requires_two_consecutive_matching_samples() {
        let profile = RadioProfile {
            channel: Some(40),
            ..RadioProfile::default()
        };
        let mut samples = [
            running(44, 160),
            running(40, 160),
            running(40, 80),
            running(40, 160),
            running(40, 160),
        ]
        .into_iter();
        let mut count = 0;
        let result = verify_samples(
            profile,
            || {
                count += 1;
                Ok(samples.next().expect("bounded samples"))
            },
            || {},
            Duration::from_secs(1),
        )
        .expect("verified");
        assert_eq!(result.channel, 40);
        assert_eq!(count, 5);
    }

    #[test]
    fn timeout_never_reports_success_for_a_fallback() {
        let profile = RadioProfile {
            channel: Some(40),
            ..RadioProfile::default()
        };
        let result = verify_samples(profile, || Ok(running(44, 160)), || {}, Duration::ZERO);
        assert!(matches!(result, Err(OrchestratorError::RadioVerification(_))));

        let dfs_profile = RadioProfile {
            channel: Some(64),
            ..RadioProfile::default()
        };
        let dfs_err = verify_samples(dfs_profile, || Ok(HotspotState::default()), || {}, Duration::ZERO)
            .expect_err("dfs timeout must fail");
        let msg = dfs_err.to_string();
        assert!(
            !msg.contains("Some(") && !msg.contains("None"),
            "raw Debug leak: {msg}"
        );
        assert!(msg.contains("DFS"), "expected DFS hint in: {msg}");
    }

    #[test]
    fn stable_width_downgrade_fails_fast_without_waiting_for_full_timeout() {
        let mut samples = 0usize;
        let result = verify_samples(
            RadioProfile::default(),
            || {
                samples += 1;
                Ok(running(40, 80))
            },
            || {},
            Duration::from_secs(60),
        );
        assert!(matches!(result, Err(OrchestratorError::RadioVerification(_))));
        assert_eq!(samples, STABLE_MISMATCH_SAMPLES);
    }

    #[test]
    fn width_downgrade_distinguishes_verified_sta_concurrency_from_disconnected_wifi() {
        let mut with_sta = running(36, 80);
        with_sta.sta_connected = true;
        with_sta.sta_frequency = Some(2412);
        let sta_err = verify_samples(
            RadioProfile::default(),
            || Ok(with_sta.clone()),
            || {},
            Duration::from_secs(60),
        )
        .expect_err("must report STA+AP concurrency");
        let sta_msg = sta_err.to_string();
        assert!(sta_msg.contains("2.4 GHz"), "expected STA band in {sta_msg}");
        assert!(sta_msg.contains("STA+AP"), "expected STA+AP note in {sta_msg}");

        let no_sta_err = verify_samples(
            RadioProfile::default(),
            || Ok(running(36, 80)),
            || {},
            Duration::from_secs(60),
        )
        .expect_err("must report non-STA downgrade honestly");
        let no_sta_msg = no_sta_err.to_string();
        assert!(
            no_sta_msg.contains("phone Wi-Fi disconnected"),
            "must not blame STA when disconnected: {no_sta_msg}"
        );
    }

    #[test]
    fn rejects_real_system_11be_downgrade_when_wifi7_requested() {
        let mut stripped_cfg = running(44, 160);
        stripped_cfg.wifi7_explicitly_disabled = true;
        let err = verify_samples(
            RadioProfile::default(),
            || Ok(stripped_cfg.clone()),
            || {},
            Duration::from_secs(60),
        )
        .expect_err("must reject explicit Ieee80211beEnabled=false");
        assert!(err.to_string().contains("802.11be"));

        let mut hostapd_off = running(44, 160);
        hostapd_off.wifi7_requested = true;
        hostapd_off.hostapd_11be_enabled = Some(false);
        let err2 = verify_samples(
            RadioProfile::default(),
            || Ok(hostapd_off.clone()),
            || {},
            Duration::from_secs(60),
        )
        .expect_err("must reject hostapd ieee80211be=0");
        assert!(err2.to_string().contains("Wi-Fi 6"));
    }

    #[test]
    fn explicit_channel_scc_lock_reports_verified_sta_concurrency() {
        let mut scc_locked = HotspotState {
            is_running: true,
            ap_instance_count: 1,
            band: Some(Band::B2G4),
            channel: 1,
            frequency: 2412,
            bandwidth_mhz: Some(20),
            sta_connected: true,
            sta_frequency: Some(2412),
            ..HotspotState::default()
        };
        let profile = RadioProfile {
            band: Band::B2G4,
            bandwidth: crate::domain::Bandwidth::W20,
            channel: Some(6),
            ..RadioProfile::default()
        };
        let scc_err = verify_samples(profile, || Ok(scc_locked.clone()), || {}, Duration::from_secs(60))
            .expect_err("must report STA SCC channel lock");
        let scc_msg = scc_err.to_string();
        assert!(scc_msg.contains("SCC"), "expected SCC explanation in {scc_msg}");
        assert!(
            scc_msg.contains("ch 6"),
            "expected requested channel in {scc_msg}"
        );

        // Different STA frequency must not be blamed as same-channel SCC lock.
        scc_locked.sta_frequency = Some(5745);
        let non_scc_err = verify_samples(profile, || Ok(scc_locked.clone()), || {}, Duration::from_secs(60))
            .expect_err("must still reject mismatched channel");
        assert!(!non_scc_err.to_string().contains("SCC"));
    }

    #[test]
    fn two_four_ghz_40m_fallback_reports_obss_and_distinguishes_2g4_sta() {
        let profile = RadioProfile {
            band: Band::B2G4,
            bandwidth: crate::domain::Bandwidth::W40,
            channel: None,
            ..RadioProfile::default()
        };
        let mut fallback = HotspotState {
            is_running: true,
            ap_instance_count: 1,
            band: Some(Band::B2G4),
            channel: 11,
            frequency: 2462,
            bandwidth_mhz: Some(20),
            ..HotspotState::default()
        };
        let obss_err = verify_samples(profile, || Ok(fallback.clone()), || {}, Duration::from_secs(60))
            .expect_err("must report 2.4 GHz OBSS/bonding fallback");
        let obss_msg = obss_err.to_string();
        assert!(obss_msg.contains("OBSS"), "expected OBSS hint in {obss_msg}");
        assert!(
            obss_msg.contains("gChannelBondingMode24GHz=1"),
            "expected INI hint in {obss_msg}"
        );

        fallback.sta_connected = true;
        fallback.sta_frequency = Some(2412);
        let sta_err = verify_samples(profile, || Ok(fallback.clone()), || {}, Duration::from_secs(60))
            .expect_err("must mention 2.4 GHz STA concurrency");
        assert!(sta_err.to_string().contains("2.4 GHz phone Wi-Fi connected"));
    }
}
