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
const WIDEN_2G4_TIMEOUT: Duration = Duration::from_secs(12);
const STABLE_WIDTH_MISMATCH_SAMPLES: usize = 6;
const STABLE_2G4_FALLBACK_SAMPLES: usize = 2;
const HOSTAPD_CTRL_DIRS: &[&str] = &[
    "/data/vendor/wifi/hostapd/ctrl",
    "/data/vendor/wifi/hostapd/sockets",
    "/data/misc/wifi/hostapd",
];

pub(super) fn settle_2g4_40mhz(
    profile: RadioProfile,
    executor: &dyn PrivilegeExecutor,
) -> Result<(), VendorError> {
    settle_2g4_with_wait(
        profile,
        executor,
        || std::thread::sleep(Duration::from_millis(500)),
        || std::thread::sleep(Duration::from_millis(200)),
        AP_READY_TIMEOUT,
        WIDEN_2G4_TIMEOUT,
    )
}

fn wait_for_2g4_fallback(
    executor: &dyn PrivilegeExecutor,
    mut wait_poll: impl FnMut(),
    ready_timeout: Duration,
) -> Result<Option<(HotspotState, String)>, VendorError> {
    let deadline = Instant::now() + ready_timeout;
    let mut fallback_streak = 0usize;
    loop {
        let output = executor.exec_checked(DUMPSYS_STATUS_CMD)?;
        let state = HotspotState::parse(&output.stdout);
        if state.is_running
            && state.ap_instance_count == 1
            && state.band == Some(Band::B2G4)
            && state.frequency > 0
        {
            if state.bandwidth_mhz == Some(Bandwidth::W40.mhz()) {
                return Ok(None);
            }
            if state.bandwidth_mhz.is_some_and(|w| w < Bandwidth::W40.mhz()) {
                fallback_streak += 1;
                if fallback_streak >= STABLE_2G4_FALLBACK_SAMPLES {
                    return Ok(Some((state, interface_name(&output.stdout)?)));
                }
            } else {
                fallback_streak = 0;
            }
        } else {
            fallback_streak = 0;
        }
        if Instant::now() >= deadline {
            return Ok(None);
        }
        wait_poll();
    }
}

fn resolve_hostapd_ctrl_socket(
    interface: &str,
    executor: &dyn PrivilegeExecutor,
) -> Result<String, VendorError> {
    let mut last_err = None;
    for dir in HOSTAPD_CTRL_DIRS {
        let path = format!("{dir}/{interface}");
        match executor.send_datagram(&path, b"SET obss_interval 0") {
            Ok(()) => return Ok(path),
            Err(err) => last_err = Some(err),
        }
    }
    let detail = last_err.map_or_else(|| "socket not found".to_owned(), |e| e.to_string());
    Err(VendorError::RfPostConfigure(format!(
        "Unable to reach hostapd control socket for {interface} ({detail}) | 无法连接 {interface} 的 hostapd 控制套接字（{detail}）"
    )))
}

fn settle_2g4_with_wait(
    profile: RadioProfile,
    executor: &dyn PrivilegeExecutor,
    mut wait_poll: impl FnMut(),
    mut wait_stop: impl FnMut(),
    ready_timeout: Duration,
    widen_timeout: Duration,
) -> Result<(), VendorError> {
    if profile.band != Band::B2G4 || profile.bandwidth != Bandwidth::W40 {
        return Ok(());
    }
    let Some((state, interface)) = wait_for_2g4_fallback(executor, &mut wait_poll, ready_timeout)? else {
        return Ok(());
    };
    if executor.exec_checked("id -u")?.stdout.trim() != "0" {
        return Err(VendorError::Unsupported(
            "2.4 GHz 40 MHz fell back to 20 MHz due to 802.11n OBSS coexistence scan; bypassing OBSS via hostapd requires Root (Shizuku/ADB cannot access its control socket) | 2.4 GHz 40 MHz 因 802.11n OBSS 邻区共存扫描回落至 20 MHz；通过 hostapd 绕过 OBSS 升宽需要 Root 权限，Shizuku/ADB 无权访问".into(),
        ));
    }
    let (_, offset) = channel::bonded_layout_2g4(state.channel).ok_or_else(|| {
        VendorError::RfPostConfigure(
            "Unsupported 2.4 GHz primary channel for 40 MHz / 当前 2.4 GHz 主信道不支持 40 MHz".into(),
        )
    })?;
    let (ht_label, ht_cmd) = if offset > 0 {
        ("HT40+", "SET ht_capab [HT40+]")
    } else {
        ("HT40-", "SET ht_capab [HT40-]")
    };
    // Probe candidate OEM sockets with a harmless SET before issuing STOP_AP so an
    // unreachable socket never tears down the running 20 MHz beacon.
    let ctrl_path = resolve_hostapd_ctrl_socket(&interface, executor)?;
    println!(
        "[*] Widening 2.4 GHz ch {} from 20 MHz -> 40 MHz ({ht_label})... | 正在绕过 OBSS 将 2.4 GHz 信道 {} 从 20 MHz 升宽至 40 MHz（{ht_label}）...",
        state.channel, state.channel,
    );
    let _ = std::io::stdout().flush();
    for cmd in [
        "SET vht_oper_chwidth 0",
        "SET he_oper_chwidth 0",
        "SET eht_oper_chwidth 0",
        "SET vht_oper_centr_freq_seg0_idx 0",
        "SET he_oper_centr_freq_seg0_idx 0",
        "SET eht_oper_centr_freq_seg0_idx 0",
        ht_cmd,
        "STOP_AP",
    ] {
        executor.send_datagram(&ctrl_path, cmd.as_bytes())?;
    }
    wait_stop();
    executor.send_datagram(&ctrl_path, b"UPDATE_BEACON")?;

    let widen_deadline = Instant::now() + widen_timeout;
    let mut ok_streak = 0usize;
    loop {
        let current = HotspotState::query(executor)?;
        if current.is_running
            && current.ap_instance_count == 1
            && current.band == Some(Band::B2G4)
            && current.bandwidth_mhz == Some(Bandwidth::W40.mhz())
        {
            ok_streak += 1;
            if ok_streak >= 2 {
                return Ok(());
            }
        } else {
            ok_streak = 0;
        }
        if Instant::now() >= widen_deadline {
            return Err(VendorError::RfPostConfigure(
                "Driver/firmware kept 2.4 GHz at 20 MHz after hostapd beacon restart (check gChannelBondingMode24GHz=1 via diag-ini or 2.4 GHz HT40/HE40 support) | 重启 hostapd 信标后驱动/固件仍将 2.4 GHz 限制在 20 MHz（请通过 diag-ini 检查 gChannelBondingMode24GHz=1 或确认驱动支持 2.4 GHz 40 MHz）".into(),
            ));
        }
        wait_poll();
    }
}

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

    #[test]
    fn settle_2g4_40mhz_widens_acs_ch11_via_ht40_minus_and_stops_ap_after_set() {
        use std::sync::Mutex;
        use std::sync::atomic::{AtomicUsize, Ordering};

        struct WidenExecutor {
            queries: AtomicUsize,
            datagrams: Mutex<Vec<(String, String)>>,
        }
        impl PrivilegeExecutor for WidenExecutor {
            fn exec(&self, command: &str) -> Result<crate::exec::Output, crate::exec::ExecError> {
                let stdout = if command == "id -u" {
                    "0\n".to_owned()
                } else {
                    let bw = if self.queries.fetch_add(1, Ordering::Relaxed) < 2 {
                        2 // 20 MHz OBSS fallback
                    } else {
                        3 // 40 MHz after STOP_AP + UPDATE_BEACON
                    };
                    format!(
                        "mCurrentSoftApInfoMap {{wlan2=SoftApInfo{{bandwidth= {bw}, frequency= 2462, wifiStandard= 4}}}}"
                    )
                };
                Ok(crate::exec::Output {
                    stdout,
                    ..Default::default()
                })
            }
            fn send_datagram(&self, path: &str, message: &[u8]) -> Result<(), crate::exec::ExecError> {
                self.datagrams
                    .lock()
                    .expect("lock")
                    .push((path.to_owned(), String::from_utf8_lossy(message).into_owned()));
                Ok(())
            }
            fn name(&self) -> &'static str {
                "widen-2g4-test"
            }
        }

        let exec = WidenExecutor {
            queries: AtomicUsize::new(0),
            datagrams: Mutex::new(Vec::new()),
        };
        let profile = RadioProfile {
            band: Band::B2G4,
            bandwidth: Bandwidth::W40,
            channel: None, // ACS
            ..RadioProfile::default()
        };
        settle_2g4_with_wait(
            profile,
            &exec,
            || {},
            || {},
            Duration::from_secs(1),
            Duration::from_secs(1),
        )
        .expect("widened 2.4G ACS ch11 to 40 MHz");

        let sent = exec.datagrams.lock().expect("lock");
        let cmds: Vec<&str> = sent.iter().map(|(_, c)| c.as_str()).collect();
        assert_eq!(sent[0].0, "/data/vendor/wifi/hostapd/ctrl/wlan2");
        assert_eq!(cmds.first().copied(), Some("SET obss_interval 0"));
        assert!(cmds.contains(&"SET ht_capab [HT40-]"));
        assert!(cmds.contains(&"SET he_oper_centr_freq_seg0_idx 0"));
        assert_eq!(cmds[cmds.len() - 2], "STOP_AP");
        assert_eq!(cmds[cmds.len() - 1], "UPDATE_BEACON");
    }

    #[test]
    fn settle_2g4_40mhz_uses_ht40_plus_for_ch6_and_skips_when_already_40m() {
        let already_40 = MockExecutor::new().on_ok(
            DUMPSYS_STATUS_CMD,
            "mCurrentSoftApInfoMap {wlan2=SoftApInfo{bandwidth= 3, frequency= 2437, wifiStandard= 4}}",
        );
        let profile = RadioProfile {
            band: Band::B2G4,
            bandwidth: Bandwidth::W40,
            channel: Some(6),
            ..RadioProfile::default()
        };
        settle_2g4_with_wait(
            profile,
            &already_40,
            || {},
            || {},
            Duration::from_secs(1),
            Duration::from_secs(1),
        )
        .expect("already 40 MHz must no-op");
        assert!(
            !already_40
                .commands()
                .iter()
                .any(|c| c.starts_with("unix-dgram") || c == "id -u")
        );

        let fallback_ch6 = MockExecutor::new()
            .on_ok(
                DUMPSYS_STATUS_CMD,
                "mCurrentSoftApInfoMap {wlan2=SoftApInfo{bandwidth= 2, frequency= 2437, wifiStandard= 4}}",
            )
            .on_ok("id -u", "0\n")
            .on_ok("unix-dgram", "");
        assert!(
            settle_2g4_with_wait(
                profile,
                &fallback_ch6,
                || {},
                || {},
                Duration::from_secs(1),
                Duration::ZERO,
            )
            .is_err()
        );
        assert!(
            fallback_ch6
                .commands()
                .iter()
                .any(|c| c.contains("SET ht_capab [HT40+]"))
        );
    }

    #[test]
    fn settle_2g4_40mhz_rejects_non_root_and_never_sends_stop_ap_on_missing_socket() {
        struct NoSocketExecutor;
        impl PrivilegeExecutor for NoSocketExecutor {
            fn exec(&self, command: &str) -> Result<crate::exec::Output, crate::exec::ExecError> {
                let stdout = if command == "id -u" {
                    "0\n".to_owned()
                } else {
                    "mCurrentSoftApInfoMap {wlan2=SoftApInfo{bandwidth= 2, frequency= 2462, wifiStandard= 4}}"
                        .to_owned()
                };
                Ok(crate::exec::Output {
                    stdout,
                    ..Default::default()
                })
            }
            fn send_datagram(&self, _path: &str, message: &[u8]) -> Result<(), crate::exec::ExecError> {
                assert_ne!(message, b"STOP_AP", "must never send STOP_AP when probe fails");
                Err(std::io::Error::new(std::io::ErrorKind::NotFound, "no socket").into())
            }
            fn name(&self) -> &'static str {
                "no-socket"
            }
        }

        let non_root = MockExecutor::new()
            .on_ok(
                DUMPSYS_STATUS_CMD,
                "mCurrentSoftApInfoMap {wlan2=SoftApInfo{bandwidth= 2, frequency= 2462, wifiStandard= 4}}",
            )
            .on_ok("id -u", "2000\n");
        let profile = RadioProfile {
            band: Band::B2G4,
            bandwidth: Bandwidth::W40,
            channel: None,
            ..RadioProfile::default()
        };
        let err = settle_2g4_with_wait(
            profile,
            &non_root,
            || {},
            || {},
            Duration::from_secs(1),
            Duration::from_secs(1),
        )
        .expect_err("non-root must fail explicitly");
        assert!(matches!(err, VendorError::Unsupported(_)));
        assert!(
            !non_root
                .commands()
                .iter()
                .any(|c| c.starts_with("unix-dgram") || c.starts_with("su"))
        );

        let err = settle_2g4_with_wait(
            profile,
            &NoSocketExecutor,
            || {},
            || {},
            Duration::from_secs(1),
            Duration::from_secs(1),
        )
        .expect_err("missing socket must abort before STOP_AP");
        assert!(matches!(err, VendorError::RfPostConfigure(_)));
    }
}
