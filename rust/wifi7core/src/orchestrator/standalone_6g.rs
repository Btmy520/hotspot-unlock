//! Standalone 6 GHz Wi-Fi 7 (802.11be) AP management on Qualcomm Kiwi v2 hardware.
//!
//! Direct hostapd and kernel forwarding bypass for platforms where domestic firmware
//! (e.g. ColorOS) suppresses 6 GHz SoftAP at the Android framework level (`forbidden_6GHz`).

use crate::domain::{Band, Bandwidth, RadioProfile, Security};
use crate::exec::PrivilegeExecutor;
use crate::orchestrator::apply::ApplySummary;
use crate::orchestrator::error::OrchestratorError;
use crate::status::HotspotState;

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
        ieee80211ax=1\n\
        ieee80211be={be_flag}\n\
        he_oper_chwidth={he_width}\n\
        he_oper_centr_freq_seg0_idx={he_center}\n\
        eht_oper_chwidth={eht_width}\n\
        eht_oper_centr_freq_seg0_idx={eht_center}\n\
        wpa=2\n\
        wpa_key_mgmt=SAE\n\
        rsn_pairwise=CCMP\n\
        ieee80211w=2\n\
        sae_require_mfp=2\n\
        sae_pwe=2\n\
        sae_password={passphrase}\n",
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
    executor.exec_quiet("ip rule del to 192.168.60.0/24 lookup main pref 100 2>/dev/null || true");
    executor.exec_quiet("ip rule add to 192.168.60.0/24 lookup main pref 100 2>/dev/null || true");
    executor.exec_quiet("ip rule del from 192.168.60.0/24 lookup main pref 98 2>/dev/null || true");
    executor.exec_quiet("ip rule add from 192.168.60.0/24 lookup main pref 98 2>/dev/null || true");
    executor.exec_quiet("echo 1 > /proc/sys/net/ipv4/ip_forward");

    // 10. Start DHCP server (udhcpd)
    let udhcpd_conf = "\
start 192.168.60.10\n\
end 192.168.60.100\n\
interface swlan0\n\
opt router 192.168.60.1\n\
opt subnet 255.255.255.0\n\
opt dns 223.5.5.5 119.29.29.29 202.99.96.68\n\
opt lease 86400\n\
lease_file /data/local/tmp/udhcpd.leases\n";
    let udhcpd_write = format!("cat <<'EOF' > /data/local/tmp/udhcpd.conf\n{}EOF", udhcpd_conf);
    executor.exec_checked(&udhcpd_write)?;

    let busybox_bin = if executor.exec("test -f /data/adb/magisk/busybox")?.success() {
        "/data/adb/magisk/busybox"
    } else {
        "busybox"
    };
    executor.exec_quiet(&format!(
        "{} udhcpd -I 192.168.60.1 /data/local/tmp/udhcpd.conf >/dev/null 2>&1 &",
        busybox_bin
    ));

    // 11. Write and launch hu6g_forwarding_daemon.sh
    write_forwarding_daemon(executor, busybox_bin)?;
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
        reported_standard: Some(8),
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
    if let Ok(conf_out) = executor.exec("cat /data/vendor/wifi/hostapd/hu6g_c1_swlan0.conf 2>/dev/null") {
        if conf_out.success() {
            for line in conf_out.stdout.lines() {
                let trimmed = line.trim();
                if trimmed.starts_with("ssid2=") || trimmed.starts_with("ssid=") {
                    if let Some(start) = trimmed.find('"') {
                        if let Some(end) = trimmed[start + 1..].find('"') {
                            ssid = trimmed[start + 1..start + 1 + end].to_string();
                        }
                    }
                } else if trimmed.starts_with("ignore_broadcast_ssid=0") {
                    is_hidden = false;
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
        reported_standard: Some(8),
        wifi7_requested: true,
        ap_instance_count: 1,
        phy_rate_is_estimate: true,
        wifi7: true,
        wifi6: true,
        phy_rate_mbps: bandwidth.phy_rate_mbps(true),
    })
}

fn write_forwarding_daemon(executor: &dyn PrivilegeExecutor, busybox_bin: &str) -> Result<(), OrchestratorError> {
    let script = format!(
        r#"#!/system/bin/sh
echo hu6g_hotspot > /sys/power/wake_lock 2>/dev/null

while true; do
    FWD=$(cat /proc/sys/net/ipv4/ip_forward 2>/dev/null)
    if [ "$FWD" != "1" ]; then
        echo 1 > /proc/sys/net/ipv4/ip_forward
    fi

    UPSTREAM=$(ip route show table all | grep 'default via' | grep rmnet | head -n1 | awk '{{print $5}}')
    TABLE=$(ip route show table all | grep 'default via' | grep rmnet | head -n1 | awk '{{print $7}}')
    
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

    if ! ps -ef | grep -v grep | grep -q "udhcpd.*192.168.60.1"; then
        {busybox_bin} udhcpd -I 192.168.60.1 /data/local/tmp/udhcpd.conf >/dev/null 2>&1
    fi

    COUNT=$(( (COUNT + 1) % 5 ))
    if [ "$COUNT" -eq 0 ]; then
        ping -I "$UPSTREAM" -c 1 -W 1 223.5.5.5 >/dev/null 2>&1
    fi

    sleep 2
done
"#,
        busybox_bin = busybox_bin
    );

    let daemon_write = format!("cat <<'EOF' > /data/local/tmp/hu6g_forwarding_daemon.sh\n{}EOF", script);
    executor.exec_checked(&daemon_write)?;
    executor.exec_quiet("chmod 755 /data/local/tmp/hu6g_forwarding_daemon.sh");
    Ok(())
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
}
