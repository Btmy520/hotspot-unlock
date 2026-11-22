//! Standalone 6 GHz Wi-Fi 7 (802.11be) AP management on Qualcomm Kiwi v2 hardware.
//!
//! Direct hostapd and kernel forwarding bypass for platforms where domestic firmware
//! (e.g. ColorOS) suppresses 6 GHz SoftAP at the Android framework level (`forbidden_6GHz`).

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
use crate::orchestrator::error::OrchestratorError;
use crate::status::HotspotState;

use std::collections::HashMap;
use std::net::UdpSocket;
use std::os::unix::io::FromRawFd;
use std::process::Command;
use std::time::Instant;

/// 6 GHz RF layout calculation for IEEE 802.11ax/be standard operating classes.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Layout6G {
    /// IEEE 802.11 operating class (e.g. 131, 132, 133, 134, 137).
    pub op_class: u8,
    /// HE operating channel width (0=20MHz, 1=40/80MHz, 2=160/320MHz).
    pub he_oper_chwidth: u8,
    /// HE center frequency segment 0 index.
    pub he_oper_centr_freq_seg0_idx: u8,
    /// EHT operating channel width (0=20MHz, 1=40/80MHz, 2=160MHz, 4=320MHz).
    pub eht_oper_chwidth: u8,
    /// EHT center frequency segment 0 index.
    pub eht_oper_centr_freq_seg0_idx: u8,
}

/// Calculate 6 GHz hostapd op_class, HE and EHT operating channel width and center frequency indices.
#[must_use]
pub fn layout_6g(primary: u8, width: Bandwidth) -> Layout6G {
    match width {
        Bandwidth::W20 => Layout6G {
            op_class: 131,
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
            let center_320 = if primary <= 61 {
                63
            } else {
                let block = (primary.saturating_sub(1)) / 32;
                (block * 32 + 31).min(191)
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

/// Check if standalone 6 GHz hostapd execution is supported on the target device.
#[must_use]
pub fn is_supported(executor: &dyn PrivilegeExecutor) -> bool {
    let check = executor.exec("test -f /vendor/bin/hw/hostapd");
    matches!(check, Ok(output) if output.success())
}

/// Check if standalone 6 GHz AP is currently active.
#[must_use]
pub fn is_active(executor: &dyn PrivilegeExecutor) -> bool {
    if let Ok(out) = executor.exec("iw dev swlan0 info 2>/dev/null") {
        if out.success() && out.stdout.contains("type AP") {
            return true;
        }
    }
    let pgrep = executor.exec("pgrep -f 'hostapd.*global'");
    matches!(pgrep, Ok(out) if out.success() && !out.stdout.trim().is_empty())
}

/// Read stored system SoftAP SSID and passphrase without exposing them in unverified logs.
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

/// Generate hostapd configuration content for standalone 6 GHz AP.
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
    let hidden_line = if hidden_ssid {
        "ignore_broadcast_ssid=1\n"
    } else {
        "ignore_broadcast_ssid=0\n"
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
        eht_oper_chwidth={eht_width}\n\
        eht_oper_centr_freq_seg0_idx={eht_center}\n\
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
        ssid = ssid,
        hidden_line = hidden_line,
        op_class = layout.op_class,
        channel = primary_channel,
        be_flag = be_flag,
        he_width = layout.he_oper_chwidth,
        he_center = layout.he_oper_centr_freq_seg0_idx,
        eht_width = layout.eht_oper_chwidth,
        eht_center = layout.eht_oper_centr_freq_seg0_idx,
        passphrase = passphrase,
    )
}

/// Activate standalone 6 GHz Wi-Fi 7 hotspot on `swlan0` with kernel IP forwarding.
pub fn start_standalone_6g(
    profile: &RadioProfile,
    passphrase: Option<String>,
    hidden_ssid: bool,
    executor: &dyn PrivilegeExecutor,
) -> Result<ApplySummary, OrchestratorError> {
    // 1. Verify root privilege
    let id_out = executor.exec("id -u")?;
    if !id_out.success() || id_out.stdout.trim() != "0" {
        return Err(OrchestratorError::RootRequired);
    }

    // 2. Stop any previous standalone 6G instances or conflicting daemons
    stop_standalone_6g(executor)?;

    // 3. Resolve SSID & Passphrase
    let (sys_ssid, sys_pass) = read_system_softap_config(executor);
    let pass = passphrase.unwrap_or(sys_pass);
    let ssid = sys_ssid;

    // 4. Resolve primary channel: Default to 37 (PSC) if not specified or ACS (0)
    let primary = match profile.channel {
        Some(ch) if ch > 0 && Band::B6G.is_valid_channel(ch) => ch,
        _ => 37,
    };

    // 5. Ensure swlan0 interface exists with dynamic phy lookup
    executor.exec_quiet("iw dev swlan0 del 2>/dev/null || true");
    let phy_find = "PHY=$(iw dev wlan0 info 2>/dev/null | grep wiphy | awk '{print $2}'); if [ -z \"$PHY\" ]; then PHY=0; fi; echo $PHY";
    let phy_num = executor
        .exec(phy_find)
        .map(|o| o.stdout.trim().to_string())
        .unwrap_or_else(|_| "0".into());
    let add_iface = format!("iw phy \"phy{}\" interface add swlan0 type __ap 2>/dev/null", phy_num);
    executor.exec_quiet(&add_iface);

    // 6. Generate and write hostapd configuration
    let conf = generate_hostapd_conf(
        &ssid,
        &pass,
        primary,
        profile.bandwidth,
        profile.wifi7,
        hidden_ssid,
    );
    let conf_path = "/data/vendor/wifi/hostapd/hu6g_c1_swlan0.conf";
    let write_cmd = format!("cat <<'EOF' > {}\n{}EOF", conf_path, conf);
    executor.exec_checked(&write_cmd)?;
    executor.exec_quiet(&format!("chmod 660 {} && chown wifi:wifi {}", conf_path, conf_path));
    executor.exec_quiet("mkdir -p /data/vendor/wifi/hostapd/ctrl && chmod 770 /data/vendor/wifi/hostapd/ctrl && chown wifi:wifi /data/vendor/wifi/hostapd/ctrl");

    // 7. Launch hostapd with global control socket
    executor.exec_quiet("rm -f /data/vendor/wifi/hostapd/global");
    let hostapd_cmd = "/vendor/bin/hw/hostapd -dd -g /data/vendor/wifi/hostapd/global > /data/local/tmp/hu6g_c1_hostapd_stdout.log 2>&1 &";
    executor.exec_checked(hostapd_cmd)?;

    for _ in 0..30 {
        if executor.exec("test -S /data/vendor/wifi/hostapd/global")?.success() {
            break;
        }
        std::thread::sleep(std::time::Duration::from_millis(100));
    }
    std::thread::sleep(std::time::Duration::from_millis(200));

    let add_cmd = format!(
        "/vendor/bin/hostapd_cli -p /data/vendor/wifi/hostapd -i global raw ADD swlan0 config={}",
        conf_path
    );
    executor.exec_checked(&add_cmd)?;
    std::thread::sleep(std::time::Duration::from_millis(100));
    executor.exec_quiet("/vendor/bin/hostapd_cli -p /data/vendor/wifi/hostapd/ctrl -i swlan0 enable 2>/dev/null || true");

    // 8. Poll for AP state ENABLED (up to 4 seconds)
    let mut ap_ready = false;
    for _ in 0..40 {
        std::thread::sleep(std::time::Duration::from_millis(100));
        let check = executor.exec("/vendor/bin/hostapd_cli -p /data/vendor/wifi/hostapd/ctrl -i swlan0 status 2>/dev/null");
        if let Ok(out) = check {
            if out.success() && out.stdout.contains("state=ENABLED") {
                ap_ready = true;
                break;
            }
        }
    }
    if !ap_ready {
        let iw_check = executor.exec("iw dev swlan0 info 2>/dev/null");
        if let Ok(out) = iw_check {
            if out.success() && out.stdout.contains("channel") {
                ap_ready = true;
            }
        }
    }
    if !ap_ready {
        let log = executor.exec("cat /data/local/tmp/hu6g_c1_hostapd_stdout.log 2>/dev/null")
            .map(|o| o.stdout)
            .unwrap_or_default();
        return Err(OrchestratorError::RadioVerification(format!(
            "Standalone 6 GHz AP failed to start on swlan0: {}",
            log.trim()
        )));
    }

    // 9. Configure IP and routing
    executor.exec_checked("ip addr flush dev swlan0 2>/dev/null || true")?;
    executor.exec_checked("ip addr add 192.168.60.1/24 dev swlan0")?;
    executor.exec_checked("ip link set swlan0 up")?;
    executor.exec_quiet("ip rule del to 192.168.60.0/24 2>/dev/null || true");
    executor.exec_quiet("ip rule add to 192.168.60.0/24 lookup main pref 90 2>/dev/null || true");
    executor.exec_quiet("ip rule del from 192.168.60.0/24 lookup main pref 98 2>/dev/null || true");
    executor.exec_quiet("ip rule add from 192.168.60.0/24 lookup main pref 98 2>/dev/null || true");
    executor.exec_quiet("iptables -I INPUT 1 -i swlan0 -j ACCEPT 2>/dev/null || true");
    executor.exec_quiet("iptables -I OUTPUT 1 -o swlan0 -j ACCEPT 2>/dev/null || true");
    executor.exec_quiet("echo 1 > /proc/sys/net/ipv4/ip_forward");

    // 10. Start built-in standalone DHCP responder
    executor.exec_quiet("pkill -f 'wifi7core dhcp-server' 2>/dev/null || true");
    let dhcp_cmd = "/data/local/tmp/wifi7core dhcp-server --iface swlan0 >/data/local/tmp/wifi7core_dhcp.log 2>&1 &";
    executor.exec_quiet(dhcp_cmd);

    // 11. Write and launch hu6g_forwarding_daemon.sh
    write_forwarding_daemon(executor)?;
    executor.exec_quiet("sh /data/local/tmp/hu6g_forwarding_daemon.sh >/dev/null 2>&1 &");
    executor.exec_quiet("echo hu6g_hotspot > /sys/power/wake_lock 2>/dev/null");

    // 12. Build verified HotspotState
    let freq = Band::B6G.frequency_of(primary);
    let verified_radio = HotspotState {
        is_running: true,
        ssid: if hidden_ssid {
            format!("[隐藏] {}", ssid)
        } else {
            ssid
        },
        is_hidden: hidden_ssid,
        band: Some(Band::B6G),
        bandwidth_mhz: Some(profile.bandwidth.mhz()),
        bandwidth_id: Some(profile.bandwidth.aosp_id()),
        frequency: freq,
        channel: primary,
        security: Some(Security::Wpa3Sae),
        reported_standard: Some(if profile.wifi7 { 8 } else { 6 }),
        wifi6_requested: Some(true),
        wifi7_requested: profile.wifi7,
        ap_instance_count: 1,
        phy_rate_is_estimate: true,
        wifi7: profile.wifi7,
        wifi6: true,
        phy_rate_mbps: profile.bandwidth.phy_rate_mbps(profile.wifi7),
    };

    Ok(ApplySummary {
        device_model: "PHY120".into(),
        adapter_name: "oplus(coloros)-standalone-6g",
        planned_channels: vec![primary],
        uses_acs: profile.channel.is_none() || profile.channel == Some(0),
        single_channel: Some(primary),
        bandwidth_mhz: profile.bandwidth.mhz(),
        verified_radio,
        phy_rate_mbps: profile.bandwidth.phy_rate_mbps(profile.wifi7),
    })
}

/// Stop standalone 6 GHz hotspot and clean up all associated interfaces and daemons.
pub fn stop_standalone_6g(executor: &dyn PrivilegeExecutor) -> Result<(), OrchestratorError> {
    executor.exec_quiet("/vendor/bin/hostapd_cli -p /data/vendor/wifi/hostapd -i global raw REMOVE swlan0 2>/dev/null || true");
    executor.exec_quiet("pkill -f hu6g_forwarding_daemon.sh 2>/dev/null || true");
    executor.exec_quiet("pkill -f 'wifi7core dhcp-server' 2>/dev/null || true");
    executor.exec_quiet("pkill -f 'udhcpd.*192.168.60.1' 2>/dev/null || true");
    executor.exec_quiet("for pid in $(pidof hostapd); do kill -9 $pid 2>/dev/null; done");
    executor.exec_quiet("rm -f /data/vendor/wifi/hostapd/global /data/vendor/wifi/hostapd/ctrl/swlan0 2>/dev/null || true");
    executor.exec_quiet("ip rule del to 192.168.60.0/24 2>/dev/null || true");
    executor.exec_quiet("ip rule del from 192.168.60.0/24 2>/dev/null || true");
    executor.exec_quiet("ip link set swlan0 down 2>/dev/null || true");
    executor.exec_quiet("iw dev swlan0 del 2>/dev/null || true");
    executor.exec_quiet("echo hu6g_hotspot > /sys/power/wake_unlock 2>/dev/null || true");
    Ok(())
}

/// Query active status of standalone 6 GHz AP on `swlan0`.
pub fn query_standalone_6g_status(executor: &dyn PrivilegeExecutor) -> Option<HotspotState> {
    let out = executor.exec("iw dev swlan0 info 2>/dev/null").ok()?;
    if !out.success() || !out.stdout.contains("type AP") {
        return None;
    }

    let mut channel = 37u8;
    let mut frequency = 6135u32;
    let mut bandwidth = Bandwidth::W320;

    for line in out.stdout.lines() {
        let trimmed = line.trim();
        if let Some(ch_idx) = trimmed.find("channel ") {
            let rest = &trimmed[ch_idx + 8..];
            let num: String = rest.chars().take_while(char::is_ascii_digit).collect();
            if let Ok(c) = num.parse::<u8>() {
                channel = c;
            }
        }
        if let Some(f_idx) = trimmed.find('(') {
            let rest = &trimmed[f_idx + 1..];
            let num: String = rest.chars().take_while(char::is_ascii_digit).collect();
            if let Ok(f) = num.parse::<u32>() {
                frequency = f;
            }
        }
        if let Some(w_idx) = trimmed.find("width: ") {
            let rest = &trimmed[w_idx + 7..];
            let num: String = rest.chars().take_while(char::is_ascii_digit).collect();
            if let Ok(w) = num.parse::<u16>() {
                bandwidth = Bandwidth::from_mhz_ceiling(w);
            }
        }
    }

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
        ssid: if is_hidden { format!("[隐藏] {}", ssid) } else { ssid },
        is_hidden,
        band: Some(Band::B6G),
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
    })
}

fn write_forwarding_daemon(executor: &dyn PrivilegeExecutor) -> Result<(), OrchestratorError> {
    let script = r#"#!/system/bin/sh
echo hu6g_hotspot > /sys/power/wake_lock 2>/dev/null

while true; do
    FWD=$(cat /proc/sys/net/ipv4/ip_forward 2>/dev/null)
    if [ "$FWD" != "1" ]; then
        echo 1 > /proc/sys/net/ipv4/ip_forward
    fi

    UPSTREAM=$(ip route show table all | grep 'default via' | grep rmnet | head -n1 | awk '{print $5}')
    TABLE=$(ip route show table all | grep 'default via' | grep rmnet | head -n1 | awk '{print $7}')
    
    if [ -z "$UPSTREAM" ]; then
        UPSTREAM="rmnet_data3"
    fi
    if [ -z "$TABLE" ]; then
        TABLE="1030"
    fi

    iptables -t nat -C POSTROUTING -s 192.168.60.0/24 -o "$UPSTREAM" -j MASQUERADE 2>/dev/null
    if [ $? -ne 0 ]; then
        iptables -t nat -I POSTROUTING -s 192.168.60.0/24 -o "$UPSTREAM" -j MASQUERADE
    fi

    iptables -C FORWARD -i swlan0 -o "$UPSTREAM" -j ACCEPT 2>/dev/null
    if [ $? -ne 0 ]; then
        iptables -I FORWARD -i swlan0 -o "$UPSTREAM" -j ACCEPT
    fi
    iptables -C FORWARD -i "$UPSTREAM" -o swlan0 -m state --state RELATED,ESTABLISHED -j ACCEPT 2>/dev/null
    if [ $? -ne 0 ]; then
        iptables -I FORWARD -i "$UPSTREAM" -o swlan0 -m state --state RELATED,ESTABLISHED -j ACCEPT
    fi

    iptables -t mangle -C FORWARD -p tcp --tcp-flags SYN,RST SYN -j TCPMSS --clamp-mss-to-pmtu 2>/dev/null
    if [ $? -ne 0 ]; then
        iptables -t mangle -I FORWARD -p tcp --tcp-flags SYN,RST SYN -j TCPMSS --clamp-mss-to-pmtu
    fi

    ip rule show | grep -q "from 192.168.60.0/24 lookup $TABLE" 2>/dev/null
    if [ $? -ne 0 ]; then
        ip rule add from 192.168.60.0/24 lookup "$TABLE" pref 101 2>/dev/null
    fi

    ip rule show | grep -q "to 192.168.60.0/24 lookup main" 2>/dev/null
    if [ $? -ne 0 ]; then
        ip rule add to 192.168.60.0/24 lookup main pref 90 2>/dev/null
    fi

    iptables -C INPUT -i swlan0 -j ACCEPT 2>/dev/null
    if [ $? -ne 0 ]; then
        iptables -I INPUT 1 -i swlan0 -j ACCEPT
    fi

    iptables -C OUTPUT -o swlan0 -j ACCEPT 2>/dev/null
    if [ $? -ne 0 ]; then
        iptables -I OUTPUT 1 -o swlan0 -j ACCEPT
    fi

    if ! ps -ef | grep -v grep | grep -q "wifi7core dhcp-server"; then
        /data/local/tmp/wifi7core dhcp-server --iface swlan0 >/data/local/tmp/wifi7core_dhcp.log 2>&1 &
    fi

    COUNT=$(( (COUNT + 1) % 5 ))
    if [ "$COUNT" -eq 0 ]; then
        ping -I "$UPSTREAM" -c 1 -W 1 223.5.5.5 >/dev/null 2>&1
    fi

    sleep 2
done
"#;

    let daemon_write = format!("cat <<'EOF' > /data/local/tmp/hu6g_forwarding_daemon.sh\n{}EOF", script);
    executor.exec_checked(&daemon_write)?;
    executor.exec_quiet("chmod 755 /data/local/tmp/hu6g_forwarding_daemon.sh");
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
#[derive(Debug, PartialEq, Eq)]
pub struct DhcpPacket {
    /// DHCP Message Type (1=Discover, 3=Request, 4=Decline, 7=Release, 8=Inform).
    pub msg_type: u8,
    /// Transaction ID.
    pub xid: [u8; 4],
    /// Client hardware MAC address (first 6 bytes).
    pub chaddr: [u8; 6],
    /// Requested IP address from Option 50 (if present).
    pub requested_ip: Option<[u8; 4]>,
}

/// Parse a raw incoming DHCP buffer into a structured [`DhcpPacket`].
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

/// Standalone RFC 2131 unicast DHCP server bound to `iface`.
///
/// Bypasses the 6 GHz Wi-Fi multicast/broadcast frame loss by setting permanent ARP
/// entries for each connecting station and unicasting DHCPOFFER and DHCPACK packets.
pub fn run_dhcp_server(iface: &str) -> Result<(), std::io::Error> {
    let fd = unsafe { libc::socket(AF_INET, SOCK_DGRAM, 0) };
    if fd < 0 {
        return Err(std::io::Error::last_os_error());
    }

    let iface_c = std::ffi::CString::new(iface).map_err(|e| std::io::Error::new(std::io::ErrorKind::InvalidInput, e))?;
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
    let server_ip = [192, 168, 60, 1];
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

        let packet = match parse_dhcp_packet(&buf[..len]) {
            Some(p) => p,
            None => continue,
        };

        let mac_str = format!(
            "{:02x}:{:02x}:{:02x}:{:02x}:{:02x}:{:02x}",
            packet.chaddr[0], packet.chaddr[1], packet.chaddr[2],
            packet.chaddr[3], packet.chaddr[4], packet.chaddr[5]
        );

        if packet.msg_type == 1 {
            // DHCPDISCOVER -> Allocate IP and send DHCPOFFER
            let allocated_ip = if let Some(&(ip, _)) = leases.get(&packet.chaddr) {
                ip
            } else {
                let candidate = [192, 168, 60, next_offset];
                next_offset = if next_offset >= 200 { 100 } else { next_offset + 1 };
                candidate
            };
            leases.insert(packet.chaddr, (allocated_ip, Instant::now()));

            let ip_str = format!("{}.{}.{}.{}", allocated_ip[0], allocated_ip[1], allocated_ip[2], allocated_ip[3]);
            let _ = Command::new("ip")
                .args(["neigh", "replace", &ip_str, "lladdr", &mac_str, "dev", iface, "nud", "permanent"])
                .status();

            let reply = build_dhcp_reply(
                2, // Offer
                &packet.xid,
                &packet.chaddr,
                &allocated_ip,
                &server_ip,
                &netmask,
                &dns_servers,
                lease_seconds,
            );
            let target = format!("{}:68", ip_str);
            let _ = socket.send_to(&reply, &target);
        } else if packet.msg_type == 3 {
            // DHCPREQUEST -> Confirm IP and send DHCPACK
            let assigned_ip = if let Some(&(ip, _)) = leases.get(&packet.chaddr) {
                ip
            } else if let Some(req) = packet.requested_ip {
                leases.insert(packet.chaddr, (req, Instant::now()));
                req
            } else {
                let candidate = [192, 168, 60, next_offset];
                next_offset = if next_offset >= 200 { 100 } else { next_offset + 1 };
                leases.insert(packet.chaddr, (candidate, Instant::now()));
                candidate
            };

            let ip_str = format!("{}.{}.{}.{}", assigned_ip[0], assigned_ip[1], assigned_ip[2], assigned_ip[3]);
            let _ = Command::new("ip")
                .args(["neigh", "replace", &ip_str, "lladdr", &mac_str, "dev", iface, "nud", "permanent"])
                .status();

            let reply = build_dhcp_reply(
                5, // Ack
                &packet.xid,
                &packet.chaddr,
                &assigned_ip,
                &server_ip,
                &netmask,
                &dns_servers,
                lease_seconds,
            );
            let target = format!("{}:68", ip_str);
            let _ = socket.send_to(&reply, &target);
        }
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
}
