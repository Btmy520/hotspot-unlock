//! Verify the running radio after the framework accepts a start request.

use std::time::{Duration, Instant};

use crate::domain::RadioProfile;
use crate::exec::PrivilegeExecutor;
use crate::status::HotspotState;

use super::OrchestratorError;

// Fits inside the Android command deadline, while allowing asynchronous AP startup.
const STARTUP_TIMEOUT: Duration = Duration::from_secs(90);
const SAMPLE_INTERVAL: Duration = Duration::from_secs(1);

fn matches_request(profile: RadioProfile, state: &HotspotState) -> bool {
    state.is_running
        && state.ap_instance_count == 1
        && state.band == Some(profile.band)
        && state.bandwidth_mhz == Some(profile.bandwidth.mhz())
        && profile.channel.is_none_or(|channel| state.channel == channel)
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

fn verify_samples(
    profile: RadioProfile,
    mut query: impl FnMut() -> Result<HotspotState, OrchestratorError>,
    mut wait: impl FnMut(),
    timeout: Duration,
) -> Result<HotspotState, OrchestratorError> {
    let deadline = Instant::now() + timeout;
    let mut previous_match = None;
    loop {
        let state = query()?;
        if matches_request(profile, &state) {
            let radio = (state.frequency, state.bandwidth_mhz);
            if previous_match == Some(radio) {
                return Ok(state);
            }
            previous_match = Some(radio);
        } else {
            previous_match = None;
        }
        if Instant::now() >= deadline {
            return Err(OrchestratorError::RadioVerification(format!(
                "requested {} / channel {:?} / {} MHz; observed running={}, band={:?}, channel={}, width={:?} MHz. Startup may still be pending; refresh status. / 请求与实测不符或启动尚未完成，请刷新状态；未确认应用成功",
                profile.band.key(), profile.channel, profile.bandwidth.mhz(),
                state.is_running, state.band, state.channel, state.bandwidth_mhz,
            )));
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
    }
}
