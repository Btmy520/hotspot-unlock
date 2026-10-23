//! `ColorOS` wide-channel correction after firmware ACS selection.
//!
//! PHY120's HAL replaces caller ACS ranges with `oplus.softap.band` ranges.
//! A fixed-channel startup also loses the requested wide bandwidth. Start with
//! ACS, then use hostapd CSA with an explicit center and secondary offset.

use std::time::{Duration, Instant};

use crate::domain::{channel, Band, Bandwidth, RadioProfile};
use crate::exec::PrivilegeExecutor;
use crate::status::{HotspotState, DUMPSYS_STATUS_CMD};

use super::VendorError;

pub(super) fn settle(profile: RadioProfile, executor: &dyn PrivilegeExecutor) -> Result<(), VendorError> {
    settle_with_wait(
        profile,
        executor,
        || std::thread::sleep(Duration::from_secs(3)),
        Duration::from_secs(90),
    )
}

fn settle_with_wait(
    profile: RadioProfile,
    executor: &dyn PrivilegeExecutor,
    mut wait: impl FnMut(),
    timeout: Duration,
) -> Result<(), VendorError> {
    let Some(primary) = profile.channel else {
        return Ok(());
    };
    if profile.band != Band::B5G || !matches!(profile.bandwidth, Bandwidth::W80 | Bandwidth::W160) {
        return Ok(());
    }
    let deadline = Instant::now() + timeout;
    let (state, interface) = loop {
        let output = executor.exec_checked(DUMPSYS_STATUS_CMD)?;
        let state = HotspotState::parse(&output.stdout);
        if state.is_running
            && state.ap_instance_count == 1
            && state.band == Some(profile.band)
            && state.bandwidth_mhz == Some(profile.bandwidth.mhz())
        {
            break (state, interface_name(&output.stdout)?);
        }
        if Instant::now() >= deadline {
            return Err(VendorError::RfPostConfigure(
                "Hotspot has not reached the requested width / 热点尚未达到请求带宽".into(),
            ));
        }
        wait();
    };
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
    let modulation = if profile.wifi7 { "eht" } else { "he" };
    let command = format!(
        "CHAN_SWITCH 6 {} bandwidth={} center_freq1={center} sec_channel_offset={offset} {modulation}",
        profile.band.frequency_of(primary),
        profile.bandwidth.mhz(),
    );
    let path = format!("/data/vendor/wifi/hostapd/ctrl/{interface}");
    loop {
        // Framework info appears before the driver completes DFS CAC. While
        // CAC is running the driver rejects CSA; retry within one deadline.
        // An unbound datagram needs no reply permission or temporary socket file.
        executor.send_datagram(&path, command.as_bytes())?;
        if Instant::now() >= deadline {
            return Err(VendorError::RfPostConfigure(
                "Channel correction was not observed before the startup deadline / 启动等待期内未检测到指定信道生效".into(),
            ));
        }
        wait();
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
        assert!(settle_with_wait(profile, &exec, || {}, Duration::ZERO).is_err());
        assert!(exec.commands().last().expect("command").contains(
            "/ctrl/wlan2 CHAN_SWITCH 6 5200 bandwidth=160 center_freq1=5250 sec_channel_offset=-1 eht"
        ));
    }

    #[test]
    fn shell_failure_is_explicit_and_does_not_attempt_root() {
        let exec = MockExecutor::new()
            .on_ok(
                DUMPSYS_STATUS_CMD,
                include_str!("../../tests/fixtures/phy120-channel-44-status.txt"),
            )
            .on_ok("id -u", "2000\n");
        assert!(settle(
            RadioProfile {
                channel: Some(40),
                ..RadioProfile::default()
            },
            &exec
        )
        .is_err());
        assert!(!exec
            .commands()
            .iter()
            .any(|command| command.starts_with("unix-dgram") || command.starts_with("su")));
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
                    format!("mCurrentSoftApInfoMap {{wlan2=SoftApInfo{{bandwidth= 6, frequency= {channel}, wifiStandard= 6}}}}")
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
        settle_with_wait(profile, &executor, || {}, Duration::from_secs(1)).expect("observed correction");
        assert_eq!(executor.sends.load(Ordering::Relaxed), 2);
    }
}
