//! `ColorOS` wide-channel correction after firmware ACS selection.
//! 中文：`ColorOS` 固件 ACS 选信道后的宽频宽信道修正。
//!
//! PHY120's HAL replaces caller ACS ranges with `oplus.softap.band` ranges.
//! A fixed-channel startup also loses the requested wide bandwidth. Start with
//! ACS, then use `hostapd` CSA with an explicit center and secondary offset.

use std::io::Write;
use std::time::{Duration, Instant};

use crate::domain::{Band, Bandwidth, RadioProfile, channel};
use crate::exec::PrivilegeExecutor;
use crate::status::{DUMPSYS_STATUS_CMD, HotspotState};

use super::VendorError;

const AP_READY_TIMEOUT: Duration = Duration::from_secs(20);
const CSA_DFS_TIMEOUT: Duration = Duration::from_secs(75);
const CSA_NON_DFS_TIMEOUT: Duration = Duration::from_secs(15);
const STABLE_WIDTH_MISMATCH_SAMPLES: usize = 6;

pub(super) fn settle(profile: RadioProfile, executor: &dyn PrivilegeExecutor) -> Result<(), VendorError> {
    let csa_timeout = if profile.bandwidth == Bandwidth::W160 {
        CSA_DFS_TIMEOUT
    } else {
        CSA_NON_DFS_TIMEOUT
    };
    settle_with_wait(
        profile,
        executor,
        || std::thread::sleep(Duration::from_secs(1)),
        || std::thread::sleep(Duration::from_secs(2)),
        AP_READY_TIMEOUT,
        csa_timeout,
    )
}

fn wait_for_target_width(
    profile: RadioProfile,
    executor: &dyn PrivilegeExecutor,
    mut wait_ready: impl FnMut(),
    ready_timeout: Duration,
) -> Result<(HotspotState, String), VendorError> {
    let ready_deadline = Instant::now() + ready_timeout;
    let mut previous_mismatch = None;
    let mut mismatch_streak = 0usize;
    loop {
        let output = executor.exec_checked(DUMPSYS_STATUS_CMD)?;
        let state = HotspotState::parse(&output.stdout);
        if state.is_running
            && state.ap_instance_count == 1
            && state.band == Some(profile.band)
            && state.bandwidth_mhz == Some(profile.bandwidth.mhz())
        {
            return Ok((state, interface_name(&output.stdout)?));
        }
        if state.is_running && state.ap_instance_count == 1 && state.frequency > 0 {
            let observed = (state.band, state.frequency, state.bandwidth_mhz);
            if previous_mismatch == Some(observed) {
                mismatch_streak += 1;
            } else {
                previous_mismatch = Some(observed);
                mismatch_streak = 1;
            }
            if mismatch_streak >= STABLE_WIDTH_MISMATCH_SAMPLES {
                let actual_width = state
                    .bandwidth_mhz
                    .map_or_else(|| "?".to_string(), |w| format!("{w} MHz"));
                let message = if profile.bandwidth == Bandwidth::W160
                    && state.bandwidth_mhz.is_some_and(|w| w < 160)
                {
                    if state.sta_connected {
                        let sta_band = state
                            .sta_frequency
                            .and_then(Band::from_frequency)
                            .map_or("Wi-Fi", Band::display_name);
                        format!(
                            "Phone Wi-Fi ({sta_band}) is connected; driver STA+AP concurrency limits 5 GHz hotspot to {actual_width} (ch {}, requested 160 MHz). Turn off phone Wi-Fi and retry. | 手机正连接 {sta_band} Wi-Fi，驱动 STA+AP 并发已将 5 GHz 热点限制为 {actual_width}（信道 {}，请求 160 MHz）。请关闭手机 Wi-Fi 后重试。",
                            state.channel, state.channel,
                        )
                    } else {
                        format!(
                            "Firmware started at {actual_width} (ch {}, requested 160 MHz) with phone Wi-Fi disconnected; check country code or DFS channel policy. | 手机未连接 Wi-Fi，但固件仍以 {actual_width}（信道 {}）启动，未达到请求的 160 MHz，请检查国家码或 DFS 信道策略。",
                            state.channel, state.channel,
                        )
                    }
                } else {
                    format!(
                        "Firmware started at {actual_width} (ch {}) instead of requested {} MHz | 固件实际以 {actual_width}（信道 {}）启动，未达到请求的 {} MHz",
                        state.channel,
                        profile.bandwidth.mhz(),
                        state.channel,
                        profile.bandwidth.mhz(),
                    )
                };
                return Err(VendorError::RfPostConfigure(message));
            }
        } else {
            previous_mismatch = None;
            mismatch_streak = 0;
        }
        if Instant::now() >= ready_deadline {
            return Err(VendorError::RfPostConfigure(
                "Hotspot has not reached the requested width / 热点尚未达到请求带宽".into(),
            ));
        }
        wait_ready();
    }
}

fn settle_with_wait(
    profile: RadioProfile,
    executor: &dyn PrivilegeExecutor,
    wait_ready: impl FnMut(),
    mut wait_csa: impl FnMut(),
    ready_timeout: Duration,
    csa_timeout: Duration,
) -> Result<(), VendorError> {
    let Some(primary) = profile.channel else {
        return Ok(());
    };
    if profile.band != Band::B5G || !matches!(profile.bandwidth, Bandwidth::W80 | Bandwidth::W160) {
        return Ok(());
    }
    let (state, interface) = wait_for_target_width(profile, executor, wait_ready, ready_timeout)?;
    if state.channel == primary {
        return Ok(());
    }
    if executor.exec_checked("id -u")?.stdout.trim() != "0" {
        return Err(VendorError::Unsupported(format!(
            "Firmware selected channel {} instead of {primary}; this firmware's hostapd correction requires Root. ADB cannot access its control socket / 固件忽略指定信道；当前固件的修正接口需要 Root，ADB 无权访问",
            state.channel,
        )));
    }
    let (center, offset) = channel::bonded_layout_5g(primary, profile.bandwidth).ok_or_else(|| {
        VendorError::RfPostConfigure("No bonded channel layout / 无有效捆绑信道布局".into())
    })?;
    let modulation = if profile.wifi7 {
        "eht"
    } else if profile.wifi6 {
        "he"
    } else {
        "vht"
    };
    let command = format!(
        "CHAN_SWITCH 6 {} bandwidth={} center_freq1={center} sec_channel_offset={offset} {modulation}",
        profile.band.frequency_of(primary),
        profile.bandwidth.mhz(),
    );
    let path = format!("/data/vendor/wifi/hostapd/ctrl/{interface}");
    println!(
        "[*] Waiting for CSA channel switch {} -> {primary} ({} MHz)... | 正在等待主信道切换 {} -> {primary}（{} MHz）...",
        state.channel,
        profile.bandwidth.mhz(),
        state.channel,
        profile.bandwidth.mhz(),
    );
    let _ = std::io::stdout().flush();
    let csa_deadline = Instant::now() + csa_timeout;
    loop {
        // Framework info appears before the driver completes DFS CAC. While
        // CAC is running the driver rejects CSA; retry within one deadline.
        // An unbound datagram needs no reply permission or temporary socket file.
        executor.send_datagram(&path, command.as_bytes())?;
        if Instant::now() >= csa_deadline {
            return Err(VendorError::RfPostConfigure(
                "Channel correction was not observed before the startup deadline / 启动等待期内未检测到指定信道生效".into(),
            ));
        }
        wait_csa();
        let state = HotspotState::query(executor)?;
        if state.is_running
            && state.ap_instance_count == 1
            && state.band == Some(profile.band)
            && state.bandwidth_mhz == Some(profile.bandwidth.mhz())
            && state.channel == primary
        {
            return Ok(());
        }
    }
}

fn interface_name(raw: &str) -> Result<String, VendorError> {
    let interface = raw
        .lines()
        .find_map(|line| {
            let (_, map) = line.split_once("mCurrentSoftApInfoMap")?;
            let (_, body) = map.split_once('{')?;
            Some(body.split_once('=')?.0.trim())
        })
        .filter(|name| {
            !name.is_empty()
                && name.len() <= 15
                && name
                    .bytes()
                    .all(|byte| byte.is_ascii_alphanumeric() || byte == b'_')
        });
    interface.map(str::to_owned).ok_or_else(|| {
        VendorError::RfPostConfigure(
            "Cannot identify the active hotspot interface / 无法识别当前热点接口".into(),
        )
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::exec::mock::MockExecutor;

    #[test]
    fn correction_preserves_width_and_uses_the_upper_primary_offset() {
        let exec = MockExecutor::new()
            .on_ok(
                DUMPSYS_STATUS_CMD,
                include_str!("../../tests/fixtures/phy120-channel-44-status.txt"),
            )
            .on_ok("id -u", "0\n")
            .on_ok("unix-dgram", "");
        let profile = RadioProfile {
            channel: Some(40),
            ..RadioProfile::default()
        };
        assert!(settle_with_wait(profile, &exec, || {}, || {}, Duration::ZERO, Duration::ZERO).is_err());
        assert!(exec.commands().last().expect("command").contains(
            "/ctrl/wlan2 CHAN_SWITCH 6 5200 bandwidth=160 center_freq1=5250 sec_channel_offset=-1 eht"
        ));
    }

    #[test]
    fn stable_width_downgrade_fails_fast_during_settle() {
        let exec = MockExecutor::new().on_ok(
            DUMPSYS_STATUS_CMD,
            "mCurrentSoftApInfoMap {wlan2=SoftApInfo{bandwidth= 4, frequency= 5200, wifiStandard= 6}}",
        );
        let profile = RadioProfile {
            channel: Some(40),
            ..RadioProfile::default()
        };
        let err = settle_with_wait(
            profile,
            &exec,
            || {},
            || {},
            Duration::from_secs(60),
            Duration::from_secs(60),
        )
        .expect_err("must fail fast on stable width downgrade");
        assert!(matches!(err, VendorError::RfPostConfigure(_)));
        assert_eq!(exec.commands().len(), STABLE_WIDTH_MISMATCH_SAMPLES);
    }

    #[test]
    fn shell_failure_is_explicit_and_does_not_attempt_root() {
        let exec = MockExecutor::new()
            .on_ok(
                DUMPSYS_STATUS_CMD,
                include_str!("../../tests/fixtures/phy120-channel-44-status.txt"),
            )
            .on_ok("id -u", "2000\n");
        assert!(
            settle(
                RadioProfile {
                    channel: Some(40),
                    ..RadioProfile::default()
                },
                &exec
            )
            .is_err()
        );
        assert!(
            !exec
                .commands()
                .iter()
                .any(|command| command.starts_with("unix-dgram") || command.starts_with("su"))
        );
    }
    #[test]
    fn cac_rejection_is_retried_until_the_radio_actually_changes() {
        use std::sync::atomic::{AtomicUsize, Ordering};
        struct DfsExecutor {
            reads: AtomicUsize,
            sends: AtomicUsize,
        }
        impl PrivilegeExecutor for DfsExecutor {
            fn exec(&self, command: &str) -> Result<crate::exec::Output, crate::exec::ExecError> {
                let stdout = if command == "id -u" {
                    "0".to_owned()
                } else {
                    let channel = if self.reads.fetch_add(1, Ordering::Relaxed) < 2 {
                        5220
                    } else {
                        5200
                    };
                    format!(
                        "mCurrentSoftApInfoMap {{wlan2=SoftApInfo{{bandwidth= 6, frequency= {channel}, wifiStandard= 6}}}}"
                    )
                };
                Ok(crate::exec::Output {
                    stdout,
                    ..Default::default()
                })
            }
            fn send_datagram(&self, _path: &str, _message: &[u8]) -> Result<(), crate::exec::ExecError> {
                self.sends.fetch_add(1, Ordering::Relaxed);
                Ok(())
            }
            fn name(&self) -> &'static str {
                "dfs-test"
            }
        }
        let executor = DfsExecutor {
            reads: AtomicUsize::new(0),
            sends: AtomicUsize::new(0),
        };
        let profile = RadioProfile {
            channel: Some(40),
            ..RadioProfile::default()
        };
        settle_with_wait(
            profile,
            &executor,
            || {},
            || {},
            Duration::from_secs(1),
            Duration::from_secs(1),
        )
        .expect("observed correction");
        assert_eq!(executor.sends.load(Ordering::Relaxed), 2);
    }
}
