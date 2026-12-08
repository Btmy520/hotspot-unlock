//! Standalone 6 GHz Wi-Fi 6E/7 (`802.11ax`/`802.11be`) AP management across Qualcomm CLD3 hardware.
//! 中文：高通平台通用独立 6 GHz（Wi-Fi 6E/7）热点管理、事务化驱动适配与内核转发编排。
//!
//! Direct `hostapd` and kernel forwarding bypass driven dynamically by [`crate::orchestrator::probe_6g`]
//! and [`crate::orchestrator::driver_inject`] without device or chip hardcoding.

#![allow(
    clippy::too_many_lines,
    clippy::cast_possible_truncation,
    clippy::similar_names,
    clippy::missing_errors_doc,
    clippy::uninlined_format_args,
    clippy::manual_let_else,
    clippy::doc_markdown,
    clippy::ptr_as_ptr,
    clippy::borrow_as_ptr,
    clippy::bool_to_int_with_if,
    clippy::map_unwrap_or,
    clippy::struct_field_names,
    clippy::too_many_arguments,
    clippy::ref_as_ptr
)]

use crate::domain::{Band, Bandwidth, RadioProfile, Security};
use crate::exec::PrivilegeExecutor;
use crate::orchestrator::apply::ApplySummary;
use crate::orchestrator::driver_inject;
use crate::orchestrator::error::OrchestratorError;
use crate::orchestrator::probe_6g::{HostapdLaunchMode, SupportVerdict, probe_6g_support};
use crate::status::HotspotState;

use std::collections::HashMap;
use std::net::UdpSocket;
use std::os::unix::io::FromRawFd;
use std::process::Command;
use std::time::Instant;

/// 6 GHz RF layout calculation for IEEE 802.11ax/be standard operating classes.
/// 中文：遵循 IEEE 802.11ax/be 标准操作类的 6 GHz 射频信道布局参数。
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Layout6G {
    /// IEEE 802.11 operating class (e.g. 131, 132, 133, 134, 137).
    /// 中文：IEEE 802.11 操作类编号（如 131、132、133、134、137）。
    pub op_class: u8,
    /// HE operating channel width (0=20MHz, 1=40/80MHz, 2=160/320MHz).
    /// 中文：HE 工作信道频宽代码（0=20MHz，1=40/80MHz，2=160/320MHz）。
    pub he_oper_chwidth: u8,
    /// HE center frequency segment 0 index.
    /// 中文：HE 中心频率分段 0 信道索引。
    pub he_oper_centr_freq_seg0_idx: u8,
    /// EHT operating channel width (0=20MHz, 1=40/80MHz, 2=160MHz, 4=320MHz).
    /// 中文：EHT 工作信道频宽代码（0=20MHz，1=40/80MHz，2=160MHz，4=320MHz）。
    pub eht_oper_chwidth: u8,
    /// EHT center frequency segment 0 index.
    /// 中文：EHT 中心频率分段 0 信道索引。
    pub eht_oper_centr_freq_seg0_idx: u8,
}

/// Calculate 6 GHz `hostapd` `op_class`, HE and EHT channel width and center indices.
/// 中文：计算 6 GHz `hostapd` 所需的 `op_class`、HE/EHT 工作频宽与中心频率索引。
#[must_use]
pub fn layout_6g(primary: u8, width: Bandwidth) -> Layout6G {
    match width {
        Bandwidth::W20 => Layout6G {
            // IEEE 802.11ax/be Table E-4: channel 2 (5935 MHz) uses operating class 136.
            op_class: if primary == 2 { 136 } else { 131 },
            he_oper_chwidth: 0,
            he_oper_centr_freq_seg0_idx: primary,
            eht_oper_chwidth: 0,
            eht_oper_centr_freq_seg0_idx: primary,
        },
        Bandwidth::W40 => {
            let center = ((primary.saturating_sub(1)) / 8) * 8 + 3;
            Layout6G {
                op_class: 132,
                he_oper_chwidth: 1,
                he_oper_centr_freq_seg0_idx: center,
                eht_oper_chwidth: 1,
                eht_oper_centr_freq_seg0_idx: center,
            }
        }
        Bandwidth::W80 => {
            let center = ((primary.saturating_sub(1)) / 16) * 16 + 7;
            Layout6G {
                op_class: 133,
                he_oper_chwidth: 1,
                he_oper_centr_freq_seg0_idx: center,
                eht_oper_chwidth: 1,
                eht_oper_centr_freq_seg0_idx: center,
            }
        }
        Bandwidth::W160 => {
            let center = ((primary.saturating_sub(1)) / 32) * 32 + 15;
            Layout6G {
                op_class: 134,
                he_oper_chwidth: 2,
                he_oper_centr_freq_seg0_idx: center,
                eht_oper_chwidth: 2,
                eht_oper_centr_freq_seg0_idx: center,
            }
        }
        Bandwidth::W320 => {
            let center_160 = ((primary.saturating_sub(1)) / 32) * 32 + 15;
            // IEEE 802.11be op_class 137 320 MHz centers:
            // 320-1: 31 (1..61), 95 (65..125), 159 (129..189)
            // 320-2: 63 (33..93), 127 (97..157), 191 (161..221)
            let center_320 = match primary {
                0..=29 => 31,
                30..=61 => 63,
                62..=93 => 95,
                94..=125 => 127,
                126..=157 => 159,
                _ => 191,
            };
            Layout6G {
                op_class: 137,
                he_oper_chwidth: 2,
                he_oper_centr_freq_seg0_idx: center_160,
                eht_oper_chwidth: 4,
                eht_oper_centr_freq_seg0_idx: center_320,
            }
        }
    }
}

/// Check if standalone 6 GHz `hostapd` execution is supported on the target device.
/// 中文：动态探测目标设备是否存在可执行 `hostapd` 二进制文件以支持独立 6 GHz 热点模式。
#[must_use]
pub fn is_supported(executor: &dyn PrivilegeExecutor) -> bool {
    let check = executor.exec(
        "for b in /vendor/bin/hw/hostapd /vendor/bin/hostapd /system/bin/hostapd; do [ -x \"$b\" ] && exit 0; done; exit 1",
    );
    matches!(check, Ok(output) if output.success())
}

/// Check if standalone 6 GHz AP (or its helper daemons/regdom override) is currently active.
/// 中文：检查独立 6 GHz 热点（或其转发/DHCP 守护进程及监管域覆盖状态）是否处于活跃状态。
#[must_use]
pub fn is_active(executor: &dyn PrivilegeExecutor) -> bool {
    if let Ok(out) = executor.exec("iw dev swlan0 info 2>/dev/null") {
        if out.success() && out.stdout.contains("type AP") {
            return true;
        }
    }
    let helper = executor.exec(
        "pgrep -f 'hu6g_forwarding_daemon|wifi7core dhcp-server' 2>/dev/null; \
         [ -f /dev/.hu6g_country_forced ] && echo forced",
    );
    matches!(helper, Ok(out) if !out.stdout.trim().is_empty())
}

/// Read stored system `SoftAP` SSID and passphrase without exposing them in unverified logs.
/// 中文：读取系统已保存的 `SoftAP` SSID 与密码，且不向未核验日志泄露明文凭据。
pub fn read_system_softap_config(executor: &dyn PrivilegeExecutor) -> (String, String) {
    let mut ssid = String::from("OPPO Find X7 Ultra SatelliteEdit");
    let mut pass = String::from("88888888");

    let xml = executor.exec("cat /data/misc/apexdata/com.android.wifi/WifiConfigStoreSoftAp.xml 2>/dev/null || cat /data/misc/wifi/WifiConfigStoreSoftAp.xml 2>/dev/null");
    if let Ok(out) = xml {
        if out.success() {
            for line in out.stdout.lines() {
                let trimmed = line.trim();
                if trimmed.contains("WifiSsid") {
                    if let Some(start) = trimmed.find('>') {
                        if let Some(end) = trimmed[start + 1..].find('<') {
                            let raw_ssid = &trimmed[start + 1..start + 1 + end];
                            let cleaned = raw_ssid.replace("&quot;", "").replace('"', "");
                            if !cleaned.trim().is_empty() {
                                ssid = cleaned.trim().to_string();
                            }
                        }
                    }
                } else if trimmed.contains("Passphrase") {
                    if let Some(start) = trimmed.find('>') {
                        if let Some(end) = trimmed[start + 1..].find('<') {
                            let raw_pass = &trimmed[start + 1..start + 1 + end];
                            if raw_pass.len() >= 8 {
                                pass = raw_pass.trim().to_string();
                            }
                        }
                    }
                }
            }
        }
    }
    (ssid, pass)
}

/// Generate `hostapd` configuration content for standalone 6 GHz AP.
/// 中文：生成独立 6 GHz 热点所需的 `hostapd` 配置文件文本内容。
#[must_use]
pub fn generate_hostapd_conf(
    ssid: &str,
    passphrase: &str,
    primary_channel: u8,
    width: Bandwidth,
    wifi7: bool,
    hidden_ssid: bool,
) -> String {
    let layout = layout_6g(primary_channel, width);
    let be_flag = if wifi7 { 1 } else { 0 };
    let clean_ssid: String = ssid
        .chars()
        .filter(|&c| c != '\r' && c != '\n' && c != '"')
        .collect();
    let safe_ssid = if clean_ssid.trim().is_empty() {
        "WiFi7-6GHz"
    } else {
        clean_ssid.trim()
    };
    let hidden_line = if hidden_ssid {
        "ignore_broadcast_ssid=1\n"
    } else {
        "ignore_broadcast_ssid=0\n"
    };
    let eht_lines = if wifi7 {
        format!(
            "eht_oper_chwidth={}\neht_oper_centr_freq_seg0_idx={}\n",
            layout.eht_oper_chwidth, layout.eht_oper_centr_freq_seg0_idx
        )
    } else {
        String::new()
    };

    format!(
        "interface=swlan0\n\
        driver=nl80211\n\
        ctrl_interface=/data/vendor/wifi/hostapd/ctrl\n\
        ssid2=\"{ssid}\"\n\
        {hidden_line}\
        country_code=US\n\
        ieee80211d=1\n\
        ieee80211h=0\n\
        hw_mode=a\n\
        op_class={op_class}\n\
        channel={channel}\n\
        ieee80211n=1\n\
        ieee80211ac=1\n\
        ieee80211ax=1\n\
        ieee80211be={be_flag}\n\
        he_oper_chwidth={he_width}\n\
        he_oper_centr_freq_seg0_idx={he_center}\n\
        {eht_lines}\
        wpa=2\n\
        wpa_key_mgmt=SAE SAE-EXT-KEY\n\
        rsn_pairwise=CCMP\n\
        ieee80211w=2\n\
        sae_require_mfp=2\n\
        sae_pwe=2\n\
        sae_password={passphrase}\n\
        dtim_period=1\n\
        beacon_prot=0\n\
        ocv=0\n",
        ssid = safe_ssid,
        hidden_line = hidden_line,
        op_class = layout.op_class,
        channel = primary_channel,
        be_flag = be_flag,
        he_width = layout.he_oper_chwidth,
        he_center = layout.he_oper_centr_freq_seg0_idx,
        eht_lines = eht_lines,
        passphrase = passphrase,
    )
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum Channel6gState {
    Ready,
    DisabledOrNoIr,
    Missing,
}

fn parse_band4_channel_state(iw_phy_output: &str, freq_mhz: u32) -> Channel6gState {
    let mut in_band4 = false;
    let freq_int = format!(" {freq_mhz} MHz");
    let freq_dot = format!(" {freq_mhz}.0 MHz");
    for line in iw_phy_output.lines() {
        let trimmed = line.trim();
        if trimmed.starts_with("Band ") && trimmed.ends_with(':') {
            in_band4 = trimmed == "Band 4:";
            continue;
        }
        if !in_band4 {
            continue;
        }
        if trimmed.contains(&freq_int) || trimmed.contains(&freq_dot) {
            let lower = trimmed.to_ascii_lowercase();
            if lower.contains("(disabled)") || lower.contains("(no ir)") {
                return Channel6gState::DisabledOrNoIr;
            }
            return Channel6gState::Ready;
        }
    }
    Channel6gState::Missing
}

fn sanitize_single_line(raw: &str) -> String {
    raw.split_whitespace().collect::<Vec<_>>().join(" ")
}

fn is_sensitive_line(line: &str) -> bool {
    let lower = line.to_ascii_lowercase();
    lower.contains("passphrase") || lower.contains("sae_password") || lower.contains("password")
}

fn extract_hostapd_failure_reason(
    add_reply: &str,
    enable_reply: &str,
    hostapd_log: &str,
    dmesg_tail: &str,
) -> String {
    let mut hits: Vec<String> = Vec::new();
    for line in dmesg_tail.lines() {
        let t = line.trim();
        if t.is_empty() || is_sensitive_line(t) {
            continue;
        }
        if t.contains("Invalid freq")
            || t.contains("Invalid channel")
            || t.contains("Start bss Failed")
            || t.contains("start_ap")
        {
            let cleaned = t
                .strip_prefix('[')
                .and_then(|rest| rest.split_once("] "))
                .map_or(t, |(_, after)| after);
            hits.push(sanitize_single_line(cleaned));
        }
    }
    if let Some(last_dmesg) = hits.last() {
        return last_dmesg.clone();
    }

    for line in hostapd_log.lines().rev() {
        let t = line.trim();
        if t.is_empty() || is_sensitive_line(t) {
            continue;
        }
        let lower = t.to_ascii_lowercase();
        if lower.contains("could not")
            || lower.contains("failed")
            || lower.contains("invalid")
            || lower.contains("unsupported")
            || lower.contains("disabled")
            || lower.contains("errors found")
            || lower.contains("permission denied")
            || lower.contains("no such device")
            || lower.contains("interface initialization failed")
        {
            return sanitize_single_line(t);
        }
    }

    let add_clean = sanitize_single_line(add_reply);
    let enable_clean = sanitize_single_line(enable_reply);
    if !add_clean.is_empty() && add_clean != "OK" {
        return format!("ADD -> {add_clean}");
    }
    if !enable_clean.is_empty() && enable_clean != "OK" {
        return format!("ENABLE -> {enable_clean}");
    }
    "hostapd did not reach state=ENABLED".into()
}

fn ensure_6g_channel_unblocked(
    primary: u8,
    freq_mhz: u32,
    executor: &dyn PrivilegeExecutor,
) -> Result<(), OrchestratorError> {
    executor.exec_quiet("ip link set wlan0 up 2>/dev/null || true");
    std::thread::sleep(std::time::Duration::from_millis(500));

    let initial_phy = executor
        .exec("iw phy 2>/dev/null")
        .map(|o| o.stdout)
        .unwrap_or_default();
    if parse_band4_channel_state(&initial_phy, freq_mhz) == Channel6gState::Ready {
        return Ok(());
    }

    println!("[*] Applying US regulatory domain for 6 GHz... | 正在切换至 6 GHz 射频监管域（US）...");
    let _ = std::io::Write::flush(&mut std::io::stdout());
    executor.exec_quiet(
        "cmd wifi force-country-code enabled US 2>/dev/null; iw reg set US 2>/dev/null; touch /dev/.hu6g_country_forced 2>/dev/null || true",
    );

    for _ in 0..8 {
        std::thread::sleep(std::time::Duration::from_millis(500));
        let phy_out = executor
            .exec("iw phy 2>/dev/null")
            .map(|o| o.stdout)
            .unwrap_or_default();
        if parse_band4_channel_state(&phy_out, freq_mhz) == Channel6gState::Ready {
            return Ok(());
        }
    }

    let final_phy = executor
        .exec("iw phy 2>/dev/null")
        .map(|o| o.stdout)
        .unwrap_or_default();
    let final_state = parse_band4_channel_state(&final_phy, freq_mhz);
    if final_state == Channel6gState::Ready {
        return Ok(());
    }
    let reg = executor
        .exec("iw reg get 2>/dev/null | awk '/country /{print $2; exit}'")
        .map(|o| o.stdout.trim().trim_end_matches(':').to_string())
        .unwrap_or_default();
    let reg_label = if reg.is_empty() { "unknown" } else { &reg };
    match final_state {
        Channel6gState::DisabledOrNoIr => Err(OrchestratorError::RadioVerification(format!(
            "6 GHz channel {primary} ({freq_mhz} MHz) is disabled by driver regdom ({reg_label}). Turn off phone Wi-Fi and retry. | 驱动监管域（{reg_label}）当前禁用了 6 GHz 信道 {primary}（{freq_mhz} MHz），建议关闭手机 Wi-Fi 后重试。"
        ))),
        Channel6gState::Missing => Err(OrchestratorError::RadioVerification(format!(
            "6 GHz Band 4 / channel {primary} ({freq_mhz} MHz) is absent from iw phy (regdom={reg_label}). | 当前 Wi-Fi 驱动未暴露 6 GHz 频段信道 {primary}（{freq_mhz} MHz，监管域 {reg_label}）。"
        ))),
        Channel6gState::Ready => Ok(()),
    }
}

fn discover_wiphy_name(executor: &dyn PrivilegeExecutor) -> Result<String, OrchestratorError> {
    let phy_find = "PHY=$(iw dev wlan0 info 2>/dev/null | awk '/wiphy/{print \"phy\"$2; exit}'); \
                    if [ -z \"$PHY\" ]; then PHY=$(ls -1 /sys/class/ieee80211 2>/dev/null | head -n 1); fi; \
                    echo \"$PHY\"";
    let phy = executor
        .exec(phy_find)
        .map(|o| o.stdout.trim().to_string())
        .unwrap_or_default();
    if phy.is_empty() {
        return Err(OrchestratorError::RadioVerification(
            "No active Wi-Fi wiphy found to create swlan0. Turn on Wi-Fi briefly or retry. | 未找到可用的无线射频设备（wiphy），无法创建 swlan0 接口。"
                .into(),
        ));
    }
    Ok(phy)
}

/// Activate standalone 6 GHz Wi-Fi 7 hotspot on `swlan0` with kernel IP forwarding.
/// 中文：在 `swlan0` 上启动独立 6 GHz Wi-Fi 7 热点并配置内核 IP 转发与 DHCP 服务。
pub fn start_standalone_6g(
    profile: &RadioProfile,
    passphrase: Option<String>,
    hidden_ssid: bool,
    executor: &dyn PrivilegeExecutor,
) -> Result<ApplySummary, OrchestratorError> {
    // 1. Verify root privilege before touching any radio state
    let id_out = executor.exec("id -u")?;
    if !id_out.success() || id_out.stdout.trim() != "0" {
        return Err(OrchestratorError::RootRequired);
    }

    match start_standalone_6g_inner(*profile, passphrase, hidden_ssid, executor) {
        Ok(summary) => Ok(summary),
        Err(err) => {
            let _ = stop_standalone_6g(executor);
            Err(err)
        }
    }
}

fn check_6g_width_cap(requested_mhz: u16, hw_max_mhz: u16) -> Result<(), OrchestratorError> {
    if hw_max_mhz > 0 && requested_mhz > hw_max_mhz {
        return Err(OrchestratorError::RadioVerification(format!(
            "Hardware 6 GHz max width is {hw_max_mhz} MHz; requested {requested_mhz} MHz is not supported. | 当前硬件 6 GHz 最大频宽为 {hw_max_mhz} MHz，不支持请求的 {requested_mhz} MHz。"
        )));
    }
    Ok(())
}

fn start_standalone_6g_inner(
    profile: RadioProfile,
    passphrase: Option<String>,
    hidden_ssid: bool,
    executor: &dyn PrivilegeExecutor,
) -> Result<ApplySummary, OrchestratorError> {
    // 2. Stop Android framework SoftAP and any previous standalone 6G instances
    executor.exec_quiet("cmd wifi stop-softap 2>/dev/null || true");
    let _ = stop_standalone_6g(executor);

    // 3. Probe 6 GHz hardware, driver, INI, and hostapd toolchain dynamically (zero hardcoding)
    let probe = probe_6g_support(executor);
    if probe.verdict == SupportVerdict::RootRequired {
        return Err(OrchestratorError::RootRequired);
    }
    let Some(hostapd_bin) = probe.hostapd_path.as_deref() else {
        return Err(OrchestratorError::RadioVerification(
            "Executable hostapd binary not found on device. | 设备上未找到可执行的 hostapd 组件。".into(),
        ));
    };
    if probe.phy_6g.band4_present {
        check_6g_width_cap(profile.bandwidth.mhz(), probe.phy_6g.max_6g_width_mhz)?;
    }

    // 4. Resolve SSID & Passphrase
    let (sys_ssid, sys_pass) = read_system_softap_config(executor);
    let pass = passphrase.unwrap_or(sys_pass);
    let ssid = sys_ssid;

    // 5. Ensure driver & INI are ready via the transactional generic Qualcomm injector
    let bypass_pref = matches!(
        executor.exec("test -f /dev/.hu6g_bypass_sta_ap"),
        Ok(out) if out.success()
    );
    let inject_rep = driver_inject::inject_from_probe(&probe, bypass_pref, false, executor);
    if !inject_rep.ok {
        return Err(OrchestratorError::RadioVerification(inject_rep.reason));
    }
    check_6g_width_cap(profile.bandwidth.mhz(), inject_rep.max_6g_width_mhz)?;

    // 6. Resolve primary channel (prefer explicit channel, else first usable PSC channel, else 37)
    let primary = match profile.channel {
        Some(ch) if ch > 0 && Band::B6G.is_valid_channel(ch) => ch,
        _ => probe.phy_6g.first_usable_channel.unwrap_or(37),
    };
    let freq = Band::B6G.frequency_of(primary);

    // 7. Verify target 6 GHz channel is unblocked by regulatory domain
    ensure_6g_channel_unblocked(primary, freq, executor)?;

    // 8. Create swlan0 interface on the active wiphy and verify it exists
    println!("[*] Creating swlan0 6 GHz AP interface... | 正在创建 6 GHz 独立热点接口 swlan0...");
    let _ = std::io::Write::flush(&mut std::io::stdout());
    executor.exec_quiet("iw dev swlan0 del 2>/dev/null || true");
    let phy_name = discover_wiphy_name(executor)?;
    let add_iface = format!("iw phy \"{}\" interface add swlan0 type __ap", phy_name);
    let add_iface_out = executor.exec(&add_iface)?;
    if !add_iface_out.success() {
        let reason = sanitize_single_line(&add_iface_out.stderr);
        return Err(OrchestratorError::RadioVerification(format!(
            "Failed to create swlan0 on {phy_name}: {reason} | 在 {phy_name} 上创建 swlan0 接口失败：{reason}"
        )));
    }
    std::thread::sleep(std::time::Duration::from_millis(300));
    if !executor.exec("test -e /sys/class/net/swlan0")?.success() {
        return Err(OrchestratorError::RadioVerification(format!(
            "Interface swlan0 did not appear on {phy_name}. | 接口 swlan0 未在 {phy_name} 上就绪。"
        )));
    }

    // 9. Generate and write hostapd configuration with correct ownership & SELinux context
    let conf = generate_hostapd_conf(
        &ssid,
        &pass,
        primary,
        profile.bandwidth,
        profile.wifi7,
        hidden_ssid,
    );
    let conf_path = "/data/vendor/wifi/hostapd/hu6g_c1_swlan0.conf";
    let write_cmd = format!(
        "(umask 0077; cat <<'HU6G_CONF_EOF' > {}\n{}HU6G_CONF_EOF\n)",
        conf_path, conf
    );
    executor.exec_checked(&write_cmd)?;
    executor.exec_quiet(&format!(
        "chown root:wifi {conf_path} && chmod 640 {conf_path}; \
         mkdir -p /data/vendor/wifi/hostapd/ctrl && chmod 770 /data/vendor/wifi/hostapd/ctrl \
         && chown wifi:wifi /data/vendor/wifi/hostapd/ctrl && restorecon -R /data/vendor/wifi/hostapd 2>/dev/null || true"
    ));

    // 10. Launch hostapd dynamically using probed launch_mode (GlobalCli vs DirectConf)
    println!(
        "[*] Starting 6 GHz hostapd (ch {primary} / {} MHz)... | 正在启动 6 GHz hostapd（信道 {primary} / {} MHz）...",
        profile.bandwidth.mhz(),
        profile.bandwidth.mhz()
    );
    let _ = std::io::Write::flush(&mut std::io::stdout());
    executor.exec_quiet(
        "mkdir -m 0700 -p /dev/hu6g_rt && chown 0:0 /dev/hu6g_rt && rm -f /data/vendor/wifi/hostapd/global /dev/hu6g_rt/hostapd.log",
    );

    let (add_reply, enable_reply, ap_ready) = if probe.launch_mode == HostapdLaunchMode::GlobalCli
        && let Some(cli_bin) = probe.hostapd_cli_path.as_deref()
    {
        let hostapd_cmd = format!(
            "{hostapd_bin} -dd -g /data/vendor/wifi/hostapd/global > /dev/hu6g_rt/hostapd.log 2>&1 < /dev/null &"
        );
        executor.exec_checked(&hostapd_cmd)?;

        let mut global_ready = false;
        for _ in 0..50 {
            if executor
                .exec("test -S /data/vendor/wifi/hostapd/global")?
                .success()
            {
                global_ready = true;
                break;
            }
            std::thread::sleep(std::time::Duration::from_millis(100));
        }
        if !global_ready {
            let log = executor
                .exec("cat /dev/hu6g_rt/hostapd.log 2>/dev/null")
                .map(|o| o.stdout)
                .unwrap_or_default();
            let reason = extract_hostapd_failure_reason("", "", &log, "");
            return Err(OrchestratorError::RadioVerification(format!(
                "hostapd global control socket did not start ({reason}) | hostapd 全局控制接口未就绪（{reason}）"
            )));
        }
        let ping_cmd = format!("{cli_bin} -p /data/vendor/wifi/hostapd -i global ping 2>/dev/null");
        for _ in 0..10 {
            if let Ok(ping) = executor.exec(&ping_cmd)
                && ping.stdout.trim() == "PONG"
            {
                break;
            }
            std::thread::sleep(std::time::Duration::from_millis(100));
        }

        let add_cmd =
            format!("{cli_bin} -p /data/vendor/wifi/hostapd -i global raw ADD swlan0 config={conf_path}");
        let add_out = executor.exec(&add_cmd)?;
        std::thread::sleep(std::time::Duration::from_millis(150));
        let enable_cmd = format!("{cli_bin} -p /data/vendor/wifi/hostapd/ctrl -i swlan0 enable 2>&1");
        let enable_out = executor.exec(&enable_cmd).unwrap_or_default();

        let status_cmd = format!("{cli_bin} -p /data/vendor/wifi/hostapd/ctrl -i swlan0 status 2>/dev/null");
        let mut ready = false;
        for _ in 0..50 {
            std::thread::sleep(std::time::Duration::from_millis(100));
            if let Ok(out) = executor.exec(&status_cmd)
                && out.success()
                && out.stdout.contains("state=ENABLED")
            {
                ready = true;
                break;
            }
        }
        if !ready
            && let Ok(out) = executor.exec("iw dev swlan0 info 2>/dev/null")
            && out.success()
            && out.stdout.contains("channel ")
        {
            ready = true;
        }
        (add_out.stdout, enable_out.stdout, ready)
    } else {
        // DirectConf mode: ROM ships hostapd without hostapd_cli; start directly with conf file.
        let direct_cmd =
            format!("{hostapd_bin} -dd {conf_path} > /dev/hu6g_rt/hostapd.log 2>&1 < /dev/null &");
        executor.exec_checked(&direct_cmd)?;
        let mut ready = false;
        for _ in 0..50 {
            std::thread::sleep(std::time::Duration::from_millis(100));
            if let Ok(out) = executor.exec("iw dev swlan0 info 2>/dev/null")
                && out.success()
                && out.stdout.contains("channel ")
            {
                ready = true;
                break;
            }
        }
        (String::new(), String::new(), ready)
    };

    if !ap_ready {
        let log = executor
            .exec("cat /dev/hu6g_rt/hostapd.log 2>/dev/null")
            .map(|o| o.stdout)
            .unwrap_or_default();
        let dmesg_tail = executor
            .exec("dmesg 2>/dev/null | grep -iE 'swlan0|wlan_hdd_set_channel|start_bss|start_ap|Invalid freq|Invalid channel' | tail -n 10")
            .map(|o| o.stdout)
            .unwrap_or_default();
        let reason = extract_hostapd_failure_reason(&add_reply, &enable_reply, &log, &dmesg_tail);
        return Err(OrchestratorError::RadioVerification(format!(
            "Standalone 6 GHz AP failed on swlan0 (ch {primary} / {} MHz): {reason} | 独立 6 GHz 热点在 swlan0（信道 {primary} / {} MHz）启动失败：{reason}",
            profile.bandwidth.mhz(),
            profile.bandwidth.mhz()
        )));
    }

    // 10.5 Verify real kernel radio emission on swlan0 (reject STA+AP SCC hijack to 2.4/5 GHz)
    let observed = query_standalone_6g_status(executor);
    let Some(live_radio) = observed else {
        return Err(OrchestratorError::RadioVerification(
            "swlan0 did not report an active RF channel/frequency in kernel (txpower 0 dBm). | swlan0 未在内核中进入有效射频发射状态（无活跃信道/频率）。"
                .into(),
        ));
    };
    if live_radio.band != Some(Band::B6G) {
        let actual_band = live_radio.band.map_or("unknown", Band::key);
        let actual_ch = live_radio.channel;
        let actual_freq = live_radio.frequency;
        return Err(OrchestratorError::RadioVerification(format!(
            "Driver forced swlan0 onto {actual_band} ch {actual_ch} ({actual_freq} MHz) due to active phone Wi-Fi STA concurrency. Turn off phone Wi-Fi and retry 6 GHz. | 手机正连接 Wi-Fi（STA+AP 并发策略），驱动将 6 GHz 强制回落到 {actual_band} 信道 {actual_ch}（{actual_freq} MHz）；请关闭手机 Wi-Fi 后重试 6 GHz。"
        )));
    }

    // 11. Configure IP and routing
    executor.exec_checked("ip addr flush dev swlan0 2>/dev/null || true")?;
    executor.exec_checked("ip addr add 192.168.60.1/24 dev swlan0")?;
    executor.exec_checked("ip link set swlan0 up")?;
    executor.exec_quiet(
        "ip rule del to 192.168.60.0/24 2>/dev/null || true; \
         ip rule add to 192.168.60.0/24 lookup main pref 90 2>/dev/null || true; \
         ip rule del from 192.168.60.0/24 lookup main pref 98 2>/dev/null || true; \
         ip rule add from 192.168.60.0/24 lookup main pref 98 2>/dev/null || true; \
         iptables -I INPUT 1 -i swlan0 -j ACCEPT 2>/dev/null || true; \
         iptables -I OUTPUT 1 -o swlan0 -j ACCEPT 2>/dev/null || true; \
         echo 1 > /proc/sys/net/ipv4/ip_forward; \
         pkill -f 'wifi7core dhcp-server' 2>/dev/null || true; \
         /data/local/tmp/wifi7core dhcp-server --iface swlan0 >/dev/hu6g_rt/dhcp.log 2>&1 < /dev/null &",
    );

    // 13. Write and launch Root-private hu6g_forwarding_daemon.sh
    write_forwarding_daemon(executor)?;
    executor.exec_quiet(
        "nohup sh /dev/hu6g_rt/hu6g_forwarding_daemon.sh >/dev/null 2>&1 < /dev/null & \
         echo hu6g_hotspot > /sys/power/wake_lock 2>/dev/null || true",
    );

    // 14. Build verified HotspotState from the confirmed kernel 6 GHz readback
    let verified_radio = query_standalone_6g_status(executor)
        .filter(|s| s.band == Some(Band::B6G))
        .unwrap_or(live_radio);

    let reported_width = verified_radio
        .bandwidth_mhz
        .unwrap_or_else(|| profile.bandwidth.mhz());
    let reported_rate = verified_radio.phy_rate_mbps;

    let device_model =
        crate::vendor::DeviceInfo::from_executor(executor).map_or_else(|_| "unknown".into(), |d| d.model);

    Ok(ApplySummary {
        device_model,
        adapter_name: "standalone-6g",
        planned_channels: vec![verified_radio.channel],
        uses_acs: profile.channel.is_none() || profile.channel == Some(0),
        single_channel: Some(verified_radio.channel),
        bandwidth_mhz: reported_width,
        verified_radio,
        phy_rate_mbps: reported_rate,
    })
}

/// Stop standalone 6 GHz hotspot and clean up all associated interfaces, daemons, and regdom override.
/// 中文：停止独立 6 GHz 热点并清理 `swlan0` 接口、转发/DHCP 守护进程与监管域覆盖。
pub fn stop_standalone_6g(executor: &dyn PrivilegeExecutor) -> Result<(), OrchestratorError> {
    executor.exec_quiet(
        "for b in /vendor/bin/hostapd_cli /system/bin/hostapd_cli /vendor/bin/hw/hostapd_cli; do \
           if [ -x \"$b\" ]; then \"$b\" -p /data/vendor/wifi/hostapd -i global raw REMOVE swlan0 2>/dev/null || true; break; fi; \
         done; \
         pkill -f hu6g_forwarding_daemon.sh 2>/dev/null || true; \
         pkill -f 'wifi7core dhcp-server' 2>/dev/null || true; \
         pkill -f 'udhcpd.*192.168.60.1' 2>/dev/null || true; \
         stop hostapd 2>/dev/null || true; \
         for pid in $(pidof hostapd 2>/dev/null); do kill -9 $pid 2>/dev/null; done; \
         rm -f /data/vendor/wifi/hostapd/global /data/vendor/wifi/hostapd/ctrl/swlan0 2>/dev/null || true; \
         rm -rf /dev/hu6g_rt 2>/dev/null || true; \
         ip rule del to 192.168.60.0/24 2>/dev/null || true; \
         ip rule del from 192.168.60.0/24 2>/dev/null || true; \
         ip link set swlan0 down 2>/dev/null || true; \
         iw dev swlan0 del 2>/dev/null || true; \
         echo hu6g_hotspot > /sys/power/wake_unlock 2>/dev/null || true; \
         if [ -f /dev/.hu6g_country_forced ]; then cmd wifi force-country-code disabled 2>/dev/null || true; rm -f /dev/.hu6g_country_forced; fi",
    );
    Ok(())
}

fn band_from_frequency_mhz(freq: u32) -> Option<Band> {
    match freq {
        2400..=2500 => Some(Band::B2G4),
        4900..=5895 => Some(Band::B5G),
        5935..=7125 => Some(Band::B6G),
        _ => None,
    }
}

/// Query active status of standalone AP on `swlan0`.
/// Requires real kernel-reported channel & frequency; an idle `type AP` interface
/// without an active channel (`txpower 0.00 dBm`) returns `None`.
/// 中文：查询 `swlan0` 独立热点的实时状态；要求内核上报有效信道与频率，空转接口返回 `None`。
pub fn query_standalone_6g_status(executor: &dyn PrivilegeExecutor) -> Option<HotspotState> {
    let out = executor.exec("iw dev swlan0 info 2>/dev/null").ok()?;
    if !out.success() || !out.stdout.contains("type AP") {
        return None;
    }

    let mut channel: Option<u8> = None;
    let mut frequency: Option<u32> = None;
    let mut bandwidth: Option<Bandwidth> = None;

    for line in out.stdout.lines() {
        let trimmed = line.trim();
        if !trimmed.starts_with("channel ") {
            continue;
        }
        if let Some(ch_idx) = trimmed.find("channel ") {
            let rest = &trimmed[ch_idx + 8..];
            let num: String = rest.chars().take_while(char::is_ascii_digit).collect();
            if let Ok(c) = num.parse::<u8>() {
                channel = Some(c);
            }
        }
        if let Some(f_idx) = trimmed.find('(') {
            let rest = &trimmed[f_idx + 1..];
            let num: String = rest.chars().take_while(char::is_ascii_digit).collect();
            if let Ok(f) = num.parse::<u32>() {
                frequency = Some(f);
            }
        }
        if let Some(w_idx) = trimmed.find("width: ") {
            let rest = &trimmed[w_idx + 7..];
            let num: String = rest.chars().take_while(char::is_ascii_digit).collect();
            if let Ok(w) = num.parse::<u16>() {
                bandwidth = Some(Bandwidth::from_mhz_ceiling(w));
            }
        }
    }

    let channel = channel?;
    let frequency = frequency?;
    let band = band_from_frequency_mhz(frequency);
    let bandwidth = bandwidth.unwrap_or(Bandwidth::W20);

    let mut ssid = String::from("OPPO Find X7 Ultra SatelliteEdit");
    let mut is_hidden = true;
    let mut wifi7_enabled = true;
    if let Ok(conf_out) = executor.exec("cat /data/vendor/wifi/hostapd/hu6g_c1_swlan0.conf 2>/dev/null") {
        if conf_out.success() {
            for line in conf_out.stdout.lines() {
                let trimmed = line.trim();
                if trimmed.starts_with("ssid=") || trimmed.starts_with("ssid2=") {
                    if let Some(start) = trimmed.find('"') {
                        if let Some(end) = trimmed[start + 1..].find('"') {
                            ssid = trimmed[start + 1..start + 1 + end].to_string();
                        }
                    }
                } else if trimmed.starts_with("ignore_broadcast_ssid=0") {
                    is_hidden = false;
                } else if trimmed.starts_with("ieee80211be=0") {
                    wifi7_enabled = false;
                }
            }
        }
    }

    Some(HotspotState {
        is_running: true,
        ssid: if is_hidden {
            format!("[隐藏] {}", ssid)
        } else {
            ssid
        },
        is_hidden,
        band,
        bandwidth_mhz: Some(bandwidth.mhz()),
        bandwidth_id: Some(bandwidth.aosp_id()),
        frequency,
        channel,
        security: Some(Security::Wpa3Sae),
        reported_standard: Some(if wifi7_enabled { 8 } else { 6 }),
        wifi6_requested: Some(true),
        wifi7_requested: wifi7_enabled,
        ap_instance_count: 1,
        phy_rate_is_estimate: true,
        wifi7: wifi7_enabled,
        wifi6: true,
        phy_rate_mbps: bandwidth.phy_rate_mbps(wifi7_enabled),
        sta_connected: false,
        sta_frequency: None,
        hostapd_11be_enabled: Some(wifi7_enabled),
        wifi7_explicitly_disabled: !wifi7_enabled,
    })
}

const FORWARDING_DAEMON_SCRIPT: &str = r#"#!/system/bin/sh
echo hu6g_hotspot > /sys/power/wake_lock 2>/dev/null
S=192.168.60.0/24
LAST_KEY=""
DHCP_PID=""
TICK=0
ins() { t=$1; shift; iptables -t "$t" -C "$@" 2>/dev/null || iptables -t "$t" -I "$@"; }

while true; do
  read -r FWD < /proc/sys/net/ipv4/ip_forward 2>/dev/null || FWD=""
  [ "$FWD" = "1" ] || echo 1 > /proc/sys/net/ipv4/ip_forward

  RT=$({ ip route get 223.5.5.5; ip route show table all; } 2>/dev/null | awk '!/swlan0| dev lo/&&(/^223\.5\.5\.5 /||/^default via /){d="";t="";for(i=1;i<NF;i++){if($i=="dev")d=$(i+1);if($i=="table")t=$(i+1)}if(d&&t){print d" "t;exit}if(d&&!fd)fd=d}END{if(fd)print fd" main"}')
  UPSTREAM=${RT%% *}; TABLE=${RT#* }
  [ "$TABLE" = "$RT" ] && TABLE=""
  [ -n "$UPSTREAM" ] || UPSTREAM="rmnet_data3"
  [ -n "$TABLE" ] || TABLE="1030"

  KEY="$UPSTREAM|$TABLE"
  if [ "$KEY" != "$LAST_KEY" ] || [ "$TICK" -eq 0 ]; then
    if [ "$KEY" != "$LAST_KEY" ]; then
      while ip rule del from $S pref 101 2>/dev/null; do :; done
    fi
    ins nat POSTROUTING -s $S -o "$UPSTREAM" -j MASQUERADE
    ins filter FORWARD -i swlan0 -o "$UPSTREAM" -j ACCEPT
    ins filter FORWARD -i "$UPSTREAM" -o swlan0 -m state --state RELATED,ESTABLISHED -j ACCEPT
    ins mangle FORWARD -p tcp --tcp-flags SYN,RST SYN -j TCPMSS --clamp-mss-to-pmtu
    iptables -C INPUT -i swlan0 -j ACCEPT 2>/dev/null || iptables -I INPUT 1 -i swlan0 -j ACCEPT
    iptables -C OUTPUT -o swlan0 -j ACCEPT 2>/dev/null || iptables -I OUTPUT 1 -o swlan0 -j ACCEPT
    RULES=$(ip rule show 2>/dev/null)
    case "$RULES" in *"from $S lookup $TABLE"*) ;; *) ip rule add from $S lookup "$TABLE" pref 101 2>/dev/null ;; esac
    case "$RULES" in *"to $S lookup main"*) ;; *) ip rule add to $S lookup main pref 90 2>/dev/null ;; esac
    LAST_KEY="$KEY"
  fi

  if [ -z "$DHCP_PID" ] || [ ! -d "/proc/$DHCP_PID" ]; then
    if ! pgrep -f "wifi7core dhcp-server" >/dev/null 2>&1; then
      /data/local/tmp/wifi7core dhcp-server --iface swlan0 >/dev/hu6g_rt/dhcp.log 2>&1 < /dev/null &
      DHCP_PID=$!
    fi
  fi

  TICK=$(( (TICK + 1) % 6 ))
  [ "$TICK" -eq 0 ] && ping -I "$UPSTREAM" -c 1 -W 1 223.5.5.5 >/dev/null 2>&1
  sleep 5
done
"#;

fn write_forwarding_daemon(executor: &dyn PrivilegeExecutor) -> Result<(), OrchestratorError> {
    let daemon_write = format!(
        "mkdir -m 0700 -p /dev/hu6g_rt && chown 0:0 /dev/hu6g_rt && (umask 0077; cat <<'HU6G_DAEMON_EOF' > /dev/hu6g_rt/hu6g_forwarding_daemon.sh\n{}HU6G_DAEMON_EOF\n) && chmod 0700 /dev/hu6g_rt/hu6g_forwarding_daemon.sh",
        FORWARDING_DAEMON_SCRIPT
    );
    executor.exec_checked(&daemon_write)?;
    Ok(())
}

const DHCP_MAGIC: [u8; 4] = [0x63, 0x82, 0x53, 0x63];

#[repr(C)]
struct SockAddrIn {
    sin_family: u16,
    sin_port: u16,
    sin_addr: [u8; 4],
    sin_zero: [u8; 8],
}

const AF_INET: i32 = 2;
const SOCK_DGRAM: i32 = 2;
const SOL_SOCKET: i32 = 1;
const SO_REUSEADDR: i32 = 2;
const SO_BROADCAST: i32 = 6;
const SO_BINDTODEVICE: i32 = 25;
const SO_REUSEPORT: i32 = 15;

/// Parsed DHCP packet header and options.
/// 中文：解析后的 DHCP 报文头部与关键选项字段。
#[derive(Debug, PartialEq, Eq)]
pub struct DhcpPacket {
    /// DHCP Message Type (1=Discover, 3=Request, 4=Decline, 7=Release, 8=Inform).
    /// 中文：DHCP 报文类型（1=Discover、3=Request、4=Decline、7=Release、8=Inform）。
    pub msg_type: u8,
    /// Transaction ID.
    /// 中文：DHCP 事务标识符（XID）。
    pub xid: [u8; 4],
    /// Client hardware MAC address (first 6 bytes).
    /// 中文：客户端硬件 MAC 地址（前 6 字节）。
    pub chaddr: [u8; 6],
    /// Requested IP address from Option 50 (if present).
    /// 中文：DHCP 选项 50 中客户端请求的 IPv4 地址（若存在）。
    pub requested_ip: Option<[u8; 4]>,
}

/// Parse a raw incoming DHCP buffer into a structured [`DhcpPacket`].
/// 中文：将原始入站 DHCP UDP 字节缓冲区解析为结构化 [`DhcpPacket`]。
#[must_use]
pub fn parse_dhcp_packet(buf: &[u8]) -> Option<DhcpPacket> {
    if buf.len() < 240 || buf[0] != 1 || buf[236..240] != DHCP_MAGIC {
        return None;
    }

    let mut xid = [0u8; 4];
    xid.copy_from_slice(&buf[4..8]);

    let mut chaddr = [0u8; 6];
    chaddr.copy_from_slice(&buf[28..34]);

    let mut msg_type = 0u8;
    let mut requested_ip = None;
    let mut idx = 240;

    while idx < buf.len() {
        let opt = buf[idx];
        if opt == 255 {
            break;
        }
        if opt == 0 {
            idx += 1;
            continue;
        }
        if idx + 1 >= buf.len() {
            break;
        }
        let opt_len = buf[idx + 1] as usize;
        if idx + 2 + opt_len > buf.len() {
            break;
        }
        if opt == 53 && opt_len == 1 {
            msg_type = buf[idx + 2];
        } else if opt == 50 && opt_len == 4 {
            let mut ip = [0u8; 4];
            ip.copy_from_slice(&buf[idx + 2..idx + 6]);
            requested_ip = Some(ip);
        }
        idx += 2 + opt_len;
    }

    if msg_type == 0 {
        return None;
    }

    Some(DhcpPacket {
        msg_type,
        xid,
        chaddr,
        requested_ip,
    })
}

/// Build a DHCP reply buffer (Offer or Ack) matching RFC 2131.
/// 中文：按 RFC 2131 构造 DHCP 响应报文（Offer、Ack 或 Nak）。
#[must_use]
pub fn build_dhcp_reply(
    msg_type: u8,
    xid: &[u8; 4],
    client_mac: &[u8; 6],
    offered_ip: &[u8; 4],
    server_ip: &[u8; 4],
    netmask: &[u8; 4],
    dns_servers: &[[u8; 4]],
    lease_seconds: u32,
) -> Vec<u8> {
    let mut reply = vec![0u8; 300];
    reply[0] = 2; // BOOTREPLY
    reply[1] = 1; // Ethernet
    reply[2] = 6; // MAC length
    reply[4..8].copy_from_slice(xid);
    reply[16..20].copy_from_slice(offered_ip);
    reply[20..24].copy_from_slice(server_ip);
    reply[28..34].copy_from_slice(client_mac);
    reply[236..240].copy_from_slice(&DHCP_MAGIC);

    let mut opt_idx = 240;
    // Option 53: Message Type
    reply[opt_idx..opt_idx + 3].copy_from_slice(&[53, 1, msg_type]);
    opt_idx += 3;

    // Option 54: Server ID
    reply[opt_idx..opt_idx + 2].copy_from_slice(&[54, 4]);
    reply[opt_idx + 2..opt_idx + 6].copy_from_slice(server_ip);
    opt_idx += 6;

    // Option 51: Lease Time
    let lease_bytes = lease_seconds.to_be_bytes();
    reply[opt_idx..opt_idx + 2].copy_from_slice(&[51, 4]);
    reply[opt_idx + 2..opt_idx + 6].copy_from_slice(&lease_bytes);
    opt_idx += 6;

    // Option 1: Subnet Mask
    reply[opt_idx..opt_idx + 2].copy_from_slice(&[1, 4]);
    reply[opt_idx + 2..opt_idx + 6].copy_from_slice(netmask);
    opt_idx += 6;

    // Option 3: Router
    reply[opt_idx..opt_idx + 2].copy_from_slice(&[3, 4]);
    reply[opt_idx + 2..opt_idx + 6].copy_from_slice(server_ip);
    opt_idx += 6;

    // Option 6: DNS
    let dns_len = (dns_servers.len() * 4) as u8;
    reply[opt_idx] = 6;
    reply[opt_idx + 1] = dns_len;
    opt_idx += 2;
    for dns in dns_servers {
        reply[opt_idx..opt_idx + 4].copy_from_slice(dns);
        opt_idx += 4;
    }

    // Option 255: End
    reply[opt_idx] = 255;
    opt_idx += 1;

    reply.truncate(opt_idx);
    reply
}

/// Compute the `/24` third octet served by `run_dhcp_server` for `iface` (`61` for `*1`, else `60`).
/// 中文：计算 `run_dhcp_server` 为接口 `iface` 分配的 `/24` 网段第三八位组（`*1` 为 `61`，其余为 `60`）。
#[must_use]
pub fn dhcp_subnet_octet(iface: &str) -> u8 {
    if iface.as_bytes().last() == Some(&b'1') {
        61
    } else {
        60
    }
}

/// Standalone RFC 2131 unicast DHCP server bound to `iface`.
/// 中文：绑定到接口 `iface` 的独立 RFC 2131 单播 DHCP 服务器。
///
/// Bypasses the 6 GHz Wi-Fi multicast/broadcast frame loss by setting permanent ARP
/// entries for each connecting station and unicasting DHCPOFFER and DHCPACK packets.
pub fn run_dhcp_server(iface: &str) -> Result<(), std::io::Error> {
    let fd = unsafe { libc::socket(AF_INET, SOCK_DGRAM, 0) };
    if fd < 0 {
        return Err(std::io::Error::last_os_error());
    }

    let iface_c = std::ffi::CString::new(iface)
        .map_err(|e| std::io::Error::new(std::io::ErrorKind::InvalidInput, e))?;
    let opt_one: i32 = 1;

    unsafe {
        libc::setsockopt(
            fd,
            SOL_SOCKET,
            SO_REUSEADDR,
            &opt_one as *const _ as *const _,
            std::mem::size_of::<i32>() as u32,
        );
        libc::setsockopt(
            fd,
            SOL_SOCKET,
            SO_REUSEPORT,
            &opt_one as *const _ as *const _,
            std::mem::size_of::<i32>() as u32,
        );
        let ret = libc::setsockopt(
            fd,
            SOL_SOCKET,
            SO_BINDTODEVICE,
            iface_c.as_ptr() as *const _,
            iface_c.as_bytes().len() as u32,
        );
        if ret != 0 {
            return Err(std::io::Error::last_os_error());
        }
        libc::setsockopt(
            fd,
            SOL_SOCKET,
            SO_BROADCAST,
            &opt_one as *const _ as *const _,
            std::mem::size_of::<i32>() as u32,
        );

        let sin = SockAddrIn {
            sin_family: AF_INET as u16,
            sin_port: 67u16.to_be(),
            sin_addr: [0, 0, 0, 0],
            sin_zero: [0; 8],
        };
        let ret = libc::bind(
            fd,
            &sin as *const _ as *const libc::sockaddr,
            std::mem::size_of::<SockAddrIn>() as u32,
        );
        if ret != 0 {
            return Err(std::io::Error::last_os_error());
        }
    }

    let socket = unsafe { UdpSocket::from_raw_fd(fd) };
    let sub = dhcp_subnet_octet(iface);
    let server_ip = [192, 168, sub, 1];
    let netmask = [255, 255, 255, 0];
    let dns_servers = [[223, 5, 5, 5], [119, 29, 29, 29], [202, 99, 96, 68]];
    let lease_seconds = 86400u32;

    let mut leases: HashMap<[u8; 6], ([u8; 4], Instant)> = HashMap::new();
    let mut next_offset = 100u8;
    let mut buf = [0u8; 1500];

    loop {
        let (len, _src) = match socket.recv_from(&mut buf) {
            Ok(res) => res,
            Err(e) => {
                eprintln!("[DHCP] recv_from: {}", e);
                continue;
            }
        };

        let Some(packet) = parse_dhcp_packet(&buf[..len]) else {
            continue;
        };

        if packet.msg_type != 1 && packet.msg_type != 3 {
            continue;
        }

        if packet.msg_type == 3 {
            if let Some(req) = packet.requested_ip {
                if req[..3] != [192, 168, sub] {
                    let nak = build_dhcp_reply(
                        6,
                        &packet.xid,
                        &packet.chaddr,
                        &[0, 0, 0, 0],
                        &server_ip,
                        &netmask,
                        &dns_servers,
                        0,
                    );
                    let _ = socket.send_to(&nak, "255.255.255.255:68");
                    continue;
                }
            }
        }

        let ip = if let Some(&(ip, _)) = leases.get(&packet.chaddr) {
            ip
        } else if let (3, Some(req)) = (packet.msg_type, packet.requested_ip) {
            leases.insert(packet.chaddr, (req, Instant::now()));
            req
        } else {
            let candidate = [192, 168, sub, next_offset];
            next_offset = if next_offset >= 200 { 100 } else { next_offset + 1 };
            leases.insert(packet.chaddr, (candidate, Instant::now()));
            candidate
        };

        let mac_str = format!(
            "{:02x}:{:02x}:{:02x}:{:02x}:{:02x}:{:02x}",
            packet.chaddr[0],
            packet.chaddr[1],
            packet.chaddr[2],
            packet.chaddr[3],
            packet.chaddr[4],
            packet.chaddr[5]
        );
        let ip_str = format!("{}.{}.{}.{}", ip[0], ip[1], ip[2], ip[3]);
        let _ = Command::new("ip")
            .args([
                "neigh",
                "replace",
                &ip_str,
                "lladdr",
                &mac_str,
                "dev",
                iface,
                "nud",
                "permanent",
            ])
            .status();

        let reply = build_dhcp_reply(
            if packet.msg_type == 1 { 2 } else { 5 },
            &packet.xid,
            &packet.chaddr,
            &ip,
            &server_ip,
            &netmask,
            &dns_servers,
            lease_seconds,
        );
        let _ = socket.send_to(&reply, format!("{ip_str}:68"));
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn layout_calculations_match_stage_c1_matrix() {
        let l20 = layout_6g(37, Bandwidth::W20);
        assert_eq!(l20.op_class, 131);
        assert_eq!(l20.he_oper_chwidth, 0);
        assert_eq!(l20.he_oper_centr_freq_seg0_idx, 37);

        let l40 = layout_6g(37, Bandwidth::W40);
        assert_eq!(l40.op_class, 132);
        assert_eq!(l40.he_oper_chwidth, 1);
        assert_eq!(l40.he_oper_centr_freq_seg0_idx, 35);

        let l80 = layout_6g(37, Bandwidth::W80);
        assert_eq!(l80.op_class, 133);
        assert_eq!(l80.he_oper_chwidth, 1);
        assert_eq!(l80.he_oper_centr_freq_seg0_idx, 39);

        let l160 = layout_6g(37, Bandwidth::W160);
        assert_eq!(l160.op_class, 134);
        assert_eq!(l160.he_oper_chwidth, 2);
        assert_eq!(l160.he_oper_centr_freq_seg0_idx, 47);

        let l320 = layout_6g(37, Bandwidth::W320);
        assert_eq!(l320.op_class, 137);
        assert_eq!(l320.he_oper_chwidth, 2);
        assert_eq!(l320.he_oper_centr_freq_seg0_idx, 47);
        assert_eq!(l320.eht_oper_chwidth, 4);
        assert_eq!(l320.eht_oper_centr_freq_seg0_idx, 63);
    }

    #[test]
    fn hostapd_conf_includes_hidden_ssid_by_default() {
        let conf = generate_hostapd_conf("Test6G", "secret888", 37, Bandwidth::W320, true, true);
        assert!(conf.contains("interface=swlan0"));
        assert!(conf.contains("ssid2=\"Test6G\""));
        assert!(conf.contains("ignore_broadcast_ssid=1"));
        assert!(conf.contains("op_class=137"));
        assert!(conf.contains("channel=37"));
        assert!(conf.contains("ieee80211be=1"));
        assert!(conf.contains("eht_oper_chwidth=4"));
        assert!(conf.contains("eht_oper_centr_freq_seg0_idx=63"));

        let visible_conf = generate_hostapd_conf("Test6G", "secret888", 37, Bandwidth::W320, true, false);
        assert!(!visible_conf.contains("ignore_broadcast_ssid=1"));
        assert!(visible_conf.contains("ignore_broadcast_ssid=0"));

        // Wi-Fi 6E omits EHT operating parameters and sanitizes quotes in SSID
        let wifi6e_conf = generate_hostapd_conf("My\"6E\nAP", "secret888", 5, Bandwidth::W160, false, false);
        assert!(wifi6e_conf.contains("ssid2=\"My6EAP\""));
        assert!(wifi6e_conf.contains("ieee80211be=0"));
        assert!(!wifi6e_conf.contains("eht_oper_chwidth"));
    }

    #[test]
    fn layout_6g_covers_low_and_high_320mhz_channels_and_ch2() {
        // Channel 2 (5935 MHz) uses IEEE operating class 136
        let ch2 = layout_6g(2, Bandwidth::W20);
        assert_eq!(ch2.op_class, 136);
        assert_eq!(ch2.he_oper_centr_freq_seg0_idx, 2);

        // Channels 1..=29 MUST use 320 MHz center 31 (1..61), never 63 (33..93)
        for ch in (1u8..=29).step_by(4) {
            let l = layout_6g(ch, Bandwidth::W320);
            assert_eq!(
                l.eht_oper_centr_freq_seg0_idx, 31,
                "ch {ch} must sit in 320-1 block centered at 31"
            );
        }
        // Every 320 MHz primary channel 1..=221 must lie within +-30 channels of its center index
        for ch in (1u8..=221).step_by(4) {
            let l = layout_6g(ch, Bandwidth::W320);
            let dist = ch.abs_diff(l.eht_oper_centr_freq_seg0_idx);
            assert!(
                dist <= 30,
                "ch {ch} distance {dist} exceeds 320 MHz span around center {}",
                l.eht_oper_centr_freq_seg0_idx
            );
        }
    }

    #[test]
    fn parse_band4_handles_integer_and_decimal_iw_phy_formats() {
        let disabled_phy = "\
Wiphy phy0
\tBand 2:
\t\t* 5180.0 MHz [36] (23.0 dBm)
\tBand 4:
\t\t* 6135.0 MHz [37] (disabled)
";
        assert_eq!(
            parse_band4_channel_state(disabled_phy, 6135),
            Channel6gState::DisabledOrNoIr
        );
        assert_eq!(
            parse_band4_channel_state(disabled_phy, 5975),
            Channel6gState::Missing
        );

        let ready_phy = "\
Wiphy phy2
\tBand 4:
\t\t* 6135 MHz [37] (24.0 dBm)
\t\t* 5975.0 MHz [5] (24.0 dBm) (no IR)
";
        assert_eq!(parse_band4_channel_state(ready_phy, 6135), Channel6gState::Ready);
        assert_eq!(
            parse_band4_channel_state(ready_phy, 5975),
            Channel6gState::DisabledOrNoIr
        );
    }

    #[test]
    fn extract_hostapd_failure_reason_prefers_dmesg_and_redacts_secrets() {
        let log = "sae_password=TopSecret123\nnl80211: Could not set channel for kernel driver\n";
        let dmesg = "[63178.04] kiwi_v2: [13421:E:HDD] wlan_hdd_set_channel: Invalid freq: 6135\n";
        assert_eq!(
            extract_hostapd_failure_reason("OK", "FAIL", log, dmesg),
            "kiwi_v2: [13421:E:HDD] wlan_hdd_set_channel: Invalid freq: 6135"
        );
        let from_log = extract_hostapd_failure_reason("OK", "FAIL", log, "");
        assert!(from_log.contains("Could not set channel"));
        assert!(!from_log.contains("TopSecret123"));
        assert_eq!(extract_hostapd_failure_reason("FAIL", "", "", ""), "ADD -> FAIL");
    }

    #[test]
    fn start_standalone_6g_fast_path_uses_dynamic_phy_and_skips_reload_when_ready() {
        use crate::exec::mock::MockExecutor;
        let ready_probe = "\
MOD_NAME=qca_cld3_kiwi_v2
MOD_PATH=/vendor_dlkm/lib/modules/qca_cld3_kiwi_v2.ko
INI_PATH=/mnt/vendor/persist/wlan/WCNSS_qcom_cfg.ini
HOSTAPD=/vendor/bin/hw/hostapd
HOSTAPD_CLI=/vendor/bin/hostapd_cli
BDF=1
REG=US
---PROC_MODULES---
qca_cld3_kiwi_v2 12468224 0 - Live 0x0 (O)
---INI_CONTENT---
BandCapability=7
gindoor_channel_support=1
gSapAllowAllChannel=1
g11dSupportEnabled=0
END
---IW_PHY---
Wiphy phy2
\tBand 4:
\t\tEHT PHY Capabilities:
\t\t\t320 MHz in the 6 GHz band
\t\t* 6135 MHz [37] (24.0 dBm)
";
        let exec = MockExecutor::new()
            .on_ok("id -u", "0\n")
            .on_ok("rl(){ readlink -f", ready_probe)
            .on_ok("iw phy 2>/dev/null", "Wiphy phy2\n\tBand 4:\n\t\t* 6135 MHz [37] (24.0 dBm)\n")
            .on_ok("PHY=$(iw dev wlan0 info", "phy2\n")
            .on_ok("iw phy \"phy2\" interface add swlan0 type __ap", "")
            .on_ok("test -e /sys/class/net/swlan0", "")
            .on_ok("(umask 0077; cat <<'HU6G_CONF_EOF' > /data/vendor/wifi/hostapd/hu6g_c1_swlan0.conf", "")
            .on_ok("/vendor/bin/hw/hostapd -dd", "")
            .on_ok("test -S /data/vendor/wifi/hostapd/global", "")
            .on_ok("/vendor/bin/hostapd_cli -p /data/vendor/wifi/hostapd -i global ping", "PONG\n")
            .on_ok("/vendor/bin/hostapd_cli -p /data/vendor/wifi/hostapd -i global raw ADD swlan0", "OK\n")
            .on_ok("/vendor/bin/hostapd_cli -p /data/vendor/wifi/hostapd/ctrl -i swlan0 enable", "OK\n")
            .on_ok("/vendor/bin/hostapd_cli -p /data/vendor/wifi/hostapd/ctrl -i swlan0 status", "state=ENABLED\n")
            .on_ok("ip addr flush dev swlan0", "")
            .on_ok("ip addr add 192.168.60.1/24 dev swlan0", "")
            .on_ok("ip link set swlan0 up", "")
            .on_ok("mkdir -m 0700 -p /dev/hu6g_rt && chown 0:0 /dev/hu6g_rt && (umask 0077; cat <<'HU6G_DAEMON_EOF'", "")
            .on_ok("iw dev swlan0 info 2>/dev/null", "Interface swlan0\n\ttype AP\n\tchannel 37 (6135 MHz), width: 320 MHz, center1: 6105 MHz\n")
            .on_ok(crate::vendor::DEVICE_PROPS_CMD, "OPPO\nPHY120\nOPPO\nQTI\npineapple\n");

        let profile = RadioProfile {
            band: Band::B6G,
            bandwidth: Bandwidth::W320,
            channel: None,
            security: Security::Wpa3Sae,
            wifi6: true,
            wifi7: true,
            hidden_ssid: false,
        };
        let summary = start_standalone_6g(&profile, Some("12345678".into()), false, &exec)
            .expect("standalone 6g fast path should succeed");
        assert_eq!(summary.device_model, "PHY120");
        assert_eq!(summary.adapter_name, "standalone-6g");
        assert_eq!(summary.verified_radio.channel, 37);
        assert_eq!(summary.verified_radio.bandwidth_mhz, Some(320));
        assert_eq!(summary.verified_radio.frequency, 6135);
        assert!(
            exec.commands()
                .iter()
                .any(|c| c.contains("iw phy \"phy2\" interface add swlan0"))
        );
        assert!(!exec.commands().iter().any(|c| c.contains("rmmod ")));
    }

    #[test]
    fn start_standalone_6g_reloads_discovered_qcom_ini_and_module_across_oem_paths() {
        use crate::exec::mock::MockExecutor;
        let locked_probe = "\
MOD_NAME=qca_cld3_peach_v2
MOD_PATH=/vendor_dlkm/lib/modules/qca_cld3_peach_v2.ko
INI_PATH=/vendor/firmware_mnt/image/wlan/qca_cld/peach_v2/WCNSS_qcom_cfg.ini
HOSTAPD=/vendor/bin/hw/hostapd
HOSTAPD_CLI=/vendor/bin/hostapd_cli
BDF=1
REG=CN
---PROC_MODULES---
qca_cld3_peach_v2 12000000 0 - Live 0x0 (O)
---INI_CONTENT---
BandCapability=3
g11dSupportEnabled=1
END
---IW_PHY---
Wiphy phy1
\tBand 2:
\t\t* 5180 MHz [36] (20.0 dBm)
";
        let exec = MockExecutor::new()
            .on_ok("id -u", "0\n")
            .on_ok("rl(){ readlink -f", locked_probe)
            .on_ok("TX_MODE=\"inject\"", "INJECT_RESULT=OK\n")
            .on_ok(
                "iw phy 2>/dev/null",
                "Wiphy phy1\n\tBand 4:\n\t\tEHT PHY Capabilities:\n\t\t\t320 MHz in the 6 GHz band\n\t\t* 5975 MHz [5] (24.0 dBm)\n",
            )
            .on_ok("PHY=$(iw dev wlan0 info", "phy1\n")
            .on_ok("iw phy \"phy1\" interface add swlan0 type __ap", "")
            .on_ok("test -e /sys/class/net/swlan0", "")
            .on_ok("(umask 0077; cat <<'HU6G_CONF_EOF' > /data/vendor/wifi/hostapd/hu6g_c1_swlan0.conf", "")
            .on_ok("/vendor/bin/hw/hostapd -dd", "")
            .on_ok("test -S /data/vendor/wifi/hostapd/global", "")
            .on_ok("/vendor/bin/hostapd_cli -p /data/vendor/wifi/hostapd -i global ping", "PONG\n")
            .on_ok("/vendor/bin/hostapd_cli -p /data/vendor/wifi/hostapd -i global raw ADD swlan0", "OK\n")
            .on_ok("/vendor/bin/hostapd_cli -p /data/vendor/wifi/hostapd/ctrl -i swlan0 enable", "OK\n")
            .on_ok("/vendor/bin/hostapd_cli -p /data/vendor/wifi/hostapd/ctrl -i swlan0 status", "state=ENABLED\n")
            .on_ok("ip addr flush dev swlan0", "")
            .on_ok("ip addr add 192.168.60.1/24 dev swlan0", "")
            .on_ok("ip link set swlan0 up", "")
            .on_ok("mkdir -m 0700 -p /dev/hu6g_rt && chown 0:0 /dev/hu6g_rt && (umask 0077; cat <<'HU6G_DAEMON_EOF'", "")
            .on_ok("iw dev swlan0 info 2>/dev/null", "Interface swlan0\n\ttype AP\n\tchannel 5 (5975 MHz), width: 320 MHz, center1: 6105 MHz\n")
            .on_ok(crate::vendor::DEVICE_PROPS_CMD, "OnePlus\nPJD110\nOnePlus\nQTI\npineapple\n");

        let profile = RadioProfile {
            band: Band::B6G,
            bandwidth: Bandwidth::W320,
            channel: Some(5),
            security: Security::Wpa3Sae,
            wifi6: true,
            wifi7: true,
            hidden_ssid: false,
        };
        let summary = start_standalone_6g(&profile, Some("12345678".into()), false, &exec)
            .expect("standalone 6g reload path should succeed");
        assert_eq!(summary.device_model, "PJD110");
        assert_eq!(summary.verified_radio.channel, 5);
        assert!(exec.commands().iter().any(|c| {
            c.contains("ORIG=\"/vendor/firmware_mnt/image/wlan/qca_cld/peach_v2/WCNSS_qcom_cfg.ini\"")
                && c.contains("MOD=\"/vendor_dlkm/lib/modules/qca_cld3_peach_v2.ko\"")
                && c.contains("MOD_NAME=\"qca_cld3_peach_v2\"")
                && c.contains("gSapAllowAllChannel=1")
                && c.contains("g11dSupportEnabled=0")
        }));
        assert!(
            exec.commands()
                .iter()
                .any(|c| c.contains("eht_oper_centr_freq_seg0_idx=31"))
        );
    }

    #[test]
    fn start_standalone_6g_uses_direct_conf_when_hostapd_cli_absent_and_enforces_width_cap() {
        use crate::exec::mock::MockExecutor;
        // 1. ROM without hostapd_cli -> DirectConf launches hostapd with conf file directly.
        let direct_probe = "\
MOD_NAME=kiwi_v2
MOD_PATH=/vendor_dlkm/lib/modules/qca_cld3_kiwi_v2.ko
INI_PATH=/vendor/firmware_mnt/image/wlan/qca_cld/kiwi_v2/WCNSS_qcom_cfg.ini
HOSTAPD=/vendor/bin/hostapd
HOSTAPD_CLI=
BDF=1
REG=US
---PROC_MODULES---
kiwi_v2 11534336 0 - Live 0x0 (O)
---INI_CONTENT---
BandCapability=7
gindoor_channel_support=1
gSapAllowAllChannel=1
g11dSupportEnabled=0
END
---IW_PHY---
Wiphy phy0
\tBand 4:
\t\tHE PHY Capabilities:
\t\t\t160 MHz in the 5 GHz band
\t\t* 6135 MHz [37] (24.0 dBm)
";
        // Requesting 320 MHz on a 160 MHz-capped hardware fails before touching driver/swlan0.
        let cap_exec = MockExecutor::new()
            .on_ok("id -u", "0\n")
            .on_ok("rl(){ readlink -f", direct_probe);
        let req_320 = RadioProfile {
            band: Band::B6G,
            bandwidth: Bandwidth::W320,
            channel: Some(37),
            security: Security::Wpa3Sae,
            wifi6: true,
            wifi7: true,
            hidden_ssid: false,
        };
        let cap_err = start_standalone_6g(&req_320, Some("12345678".into()), false, &cap_exec)
            .expect_err("320 MHz must be blocked on 160 MHz hardware");
        assert!(cap_err.to_string().contains("160 MHz"));
        assert!(
            !cap_exec
                .commands()
                .iter()
                .any(|c| c.contains("interface add swlan0"))
        );

        // Requesting 160 MHz succeeds via DirectConf using resolved /vendor/bin/hostapd.
        let direct_exec = MockExecutor::new()
            .on_ok("id -u", "0\n")
            .on_ok("rl(){ readlink -f", direct_probe)
            .on_ok("iw phy 2>/dev/null", "Wiphy phy0\n\tBand 4:\n\t\t* 6135 MHz [37] (24.0 dBm)\n")
            .on_ok("PHY=$(iw dev wlan0 info", "phy0\n")
            .on_ok("iw phy \"phy0\" interface add swlan0 type __ap", "")
            .on_ok("test -e /sys/class/net/swlan0", "")
            .on_ok("(umask 0077; cat <<'HU6G_CONF_EOF' > /data/vendor/wifi/hostapd/hu6g_c1_swlan0.conf", "")
            .on_ok("/vendor/bin/hostapd -dd /data/vendor/wifi/hostapd/hu6g_c1_swlan0.conf", "")
            .on_ok("iw dev swlan0 info 2>/dev/null", "Interface swlan0\n\ttype AP\n\tchannel 37 (6135 MHz), width: 160 MHz, center1: 6185 MHz\n")
            .on_ok("ip addr flush dev swlan0", "")
            .on_ok("ip addr add 192.168.60.1/24 dev swlan0", "")
            .on_ok("ip link set swlan0 up", "")
            .on_ok("mkdir -m 0700 -p /dev/hu6g_rt && chown 0:0 /dev/hu6g_rt && (umask 0077; cat <<'HU6G_DAEMON_EOF'", "")
            .on_ok(crate::vendor::DEVICE_PROPS_CMD, "Generic\nQCA6E\nGeneric\nQTI\nkalama\n");

        let req_160 = RadioProfile {
            bandwidth: Bandwidth::W160,
            wifi7: false,
            ..req_320
        };
        let summary = start_standalone_6g(&req_160, Some("12345678".into()), false, &direct_exec)
            .expect("DirectConf 160 MHz should succeed");
        assert_eq!(summary.device_model, "QCA6E");
        assert!(
            direct_exec
                .commands()
                .iter()
                .any(|c| c.contains("/vendor/bin/hostapd -dd /data/vendor/wifi/hostapd/hu6g_c1_swlan0.conf"))
        );
        assert!(
            !direct_exec
                .commands()
                .iter()
                .any(|c| c.contains("raw ADD swlan0"))
        );
    }

    #[test]
    fn query_standalone_6g_status_returns_none_for_idle_swlan0_and_uses_real_band() {
        use crate::exec::mock::MockExecutor;
        // Dead/unstarted leftover swlan0 (txpower 0 dBm, no channel) must NEVER fabricate running 6 GHz.
        let dead = MockExecutor::new().on_ok(
            "iw dev swlan0 info 2>/dev/null",
            "Interface swlan0\n\tifindex 46\n\ttype AP\n\ttxpower 0.00 dBm\n",
        );
        assert!(query_standalone_6g_status(&dead).is_none());

        // Real 2.4 GHz frequency must be reported as 2.4g, never hardcoded as 6g.
        let hijacked_24g = MockExecutor::new().on_ok(
            "iw dev swlan0 info 2>/dev/null",
            "Interface swlan0\n\ttype AP\n\tchannel 1 (2412 MHz), width: 20 MHz (no HT), center1: 2412 MHz\n",
        );
        let st = query_standalone_6g_status(&hijacked_24g).expect("active 2.4g swlan0");
        assert_eq!(st.band, Some(Band::B2G4));
        assert_eq!(st.channel, 1);
        assert_eq!(st.frequency, 2412);
        assert_eq!(st.bandwidth_mhz, Some(20));
    }

    #[test]
    fn start_standalone_6g_rejects_and_cleans_up_when_sta_concurrency_forces_24g() {
        use crate::exec::mock::MockExecutor;
        let ready_probe = "\
MOD_NAME=qca_cld3_kiwi_v2
MOD_PATH=/vendor_dlkm/lib/modules/qca_cld3_kiwi_v2.ko
INI_PATH=/mnt/vendor/persist/wlan/WCNSS_qcom_cfg.ini
HOSTAPD=/vendor/bin/hw/hostapd
HOSTAPD_CLI=/vendor/bin/hostapd_cli
BDF=1
REG=US
---PROC_MODULES---
qca_cld3_kiwi_v2 12468224 0 - Live 0x0 (O)
---INI_CONTENT---
BandCapability=7
gindoor_channel_support=1
gSapAllowAllChannel=1
g11dSupportEnabled=0
END
---IW_PHY---
Wiphy phy0
\tBand 4:
\t\tEHT PHY Capabilities:
\t\t\t320 MHz in the 6 GHz band
\t\t* 6135 MHz [37] (24.0 dBm)
";
        let exec = MockExecutor::new()
            .on_ok("id -u", "0\n")
            .on_ok("rl(){ readlink -f", ready_probe)
            .on_ok("iw phy 2>/dev/null", "Wiphy phy0\n\tBand 4:\n\t\t* 6135 MHz [37] (24.0 dBm)\n")
            .on_ok("PHY=$(iw dev wlan0 info", "phy0\n")
            .on_ok("iw phy \"phy0\" interface add swlan0 type __ap", "")
            .on_ok("test -e /sys/class/net/swlan0", "")
            .on_ok("(umask 0077; cat <<'HU6G_CONF_EOF' > /data/vendor/wifi/hostapd/hu6g_c1_swlan0.conf", "")
            .on_ok("/vendor/bin/hw/hostapd -dd", "")
            .on_ok("test -S /data/vendor/wifi/hostapd/global", "")
            .on_ok("/vendor/bin/hostapd_cli -p /data/vendor/wifi/hostapd -i global ping", "PONG\n")
            .on_ok("/vendor/bin/hostapd_cli -p /data/vendor/wifi/hostapd -i global raw ADD swlan0", "OK\n")
            .on_ok("/vendor/bin/hostapd_cli -p /data/vendor/wifi/hostapd/ctrl -i swlan0 enable", "OK\n")
            .on_ok("/vendor/bin/hostapd_cli -p /data/vendor/wifi/hostapd/ctrl -i swlan0 status", "state=ENABLED\n")
            .on_ok("iw dev swlan0 info 2>/dev/null", "Interface swlan0\n\ttype AP\n\tchannel 1 (2412 MHz), width: 20 MHz (no HT), center1: 2412 MHz\n");

        let profile = RadioProfile {
            band: Band::B6G,
            bandwidth: Bandwidth::W320,
            channel: Some(37),
            security: Security::Wpa3Sae,
            wifi6: true,
            wifi7: true,
            hidden_ssid: false,
        };
        let err = start_standalone_6g(&profile, Some("12345678".into()), false, &exec)
            .expect_err("must reject 2.4 GHz hijack when 6 GHz requested");
        let msg = err.to_string();
        assert!(
            msg.contains("2.4g") && msg.contains("2412"),
            "unexpected err: {msg}"
        );
        assert!(msg.contains("关闭手机 Wi-Fi"), "missing zh guidance: {msg}");
        // Must tear down swlan0 rather than leave a bogus 2.4 GHz AP up
        assert!(
            exec.commands()
                .iter()
                .filter(|c| c.contains("iw dev swlan0 del"))
                .count()
                >= 2
        );
    }

    #[test]
    fn dhcp_packet_parser_and_builder_roundtrip() {
        let xid = [0x12, 0x34, 0x56, 0x78];
        let mac = [0x3a, 0x12, 0x05, 0xa2, 0xff, 0x3d];
        let ip = [192, 168, 60, 100];
        let server = [192, 168, 60, 1];
        let mask = [255, 255, 255, 0];
        let dns = [[223, 5, 5, 5], [119, 29, 29, 29]];

        let reply = build_dhcp_reply(2, &xid, &mac, &ip, &server, &mask, &dns, 86400);
        assert_eq!(reply[0], 2);
        assert_eq!(&reply[4..8], &xid);
        assert_eq!(&reply[16..20], &ip);
        assert_eq!(&reply[20..24], &server);
        assert_eq!(&reply[28..34], &mac);
        assert_eq!(&reply[236..240], &DHCP_MAGIC);

        // Simulate incoming Discover packet
        let mut discover = vec![0u8; 300];
        discover[0] = 1;
        discover[4..8].copy_from_slice(&xid);
        discover[28..34].copy_from_slice(&mac);
        discover[236..240].copy_from_slice(&DHCP_MAGIC);
        discover[240..243].copy_from_slice(&[53, 1, 1]); // Option 53 = 1 (Discover)
        discover[243] = 255;

        let parsed = parse_dhcp_packet(&discover).expect("valid discover");
        assert_eq!(parsed.msg_type, 1);
        assert_eq!(parsed.xid, xid);
        assert_eq!(parsed.chaddr, mac);
        assert_eq!(parsed.requested_ip, None);
    }

    #[test]
    #[cfg(unix)]
    fn forwarding_daemon_heredoc_roundtrips_without_delimiter_collision_and_passes_sh_syntax() {
        let tmp = std::env::temp_dir().join(format!("hu6g_daemon_test_{}.sh", std::process::id()));
        let write_cmd = format!(
            "cat <<'HU6G_DAEMON_EOF' > '{}'\n{}HU6G_DAEMON_EOF",
            tmp.display(),
            FORWARDING_DAEMON_SCRIPT
        );
        let out = Command::new("sh")
            .arg("-c")
            .arg(&write_cmd)
            .output()
            .expect("spawn sh for heredoc write");
        assert!(
            out.status.success(),
            "heredoc write failed: {}",
            String::from_utf8_lossy(&out.stderr)
        );
        let written = std::fs::read_to_string(&tmp).expect("read written daemon script");
        assert_eq!(written, FORWARDING_DAEMON_SCRIPT);

        let check_daemon = Command::new("sh")
            .arg("-n")
            .arg(&tmp)
            .output()
            .expect("spawn sh -n on daemon script");
        let _ = std::fs::remove_file(&tmp);
        assert!(
            check_daemon.status.success(),
            "daemon script syntax error: {}",
            String::from_utf8_lossy(&check_daemon.stderr)
        );
    }
}
