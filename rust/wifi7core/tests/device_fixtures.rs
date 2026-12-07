//! Multi-OEM sanitized device fixture regression tests for `wifi7core`.
//!
//! Exercises [`DeviceInfo`], [`detect_adapter`], [`HotspotState`], and [`ApplyRfProfileUseCase`]
//! against sanitized real-device profiles captured from OPPO Find X7 Ultra (`PHY120`),
//! Xiaomi 15 (`24129PN74C`), and Xiaomi 13 (`2211133C`, Android 16 `SDK 36`).
//!
//! 中文：跨厂商脱敏真机快照集成回归测试，覆盖 OPPO Find X7 Ultra、小米 15 与小米 13
//! 的机型识别、厂商适配器分派、状态解析、STA+AP 并发限宽识别、11be 剥离拦截及端到端编排。

use std::fs;
use std::path::Path;
use std::sync::Mutex;

use wifi7core::domain::{Band, Bandwidth, ChannelPlanner, RadioProfile, Security};
use wifi7core::exec::{ExecError, Output, PrivilegeExecutor};
use wifi7core::orchestrator::probe_6g::parse_probe_collection;
use wifi7core::orchestrator::{
    ApplyRfProfileUseCase, DriverFamily, HostapdLaunchMode, InjectionPlan, OrchestratorError,
    StopHotspotUseCase, SupportVerdict, plan_6g_injection, probe_bridge_api,
};
use wifi7core::status::{DUMPSYS_STATUS_CMD, HotspotState};
use wifi7core::vendor::{DEVICE_PROPS_CMD, DeviceInfo, detect_adapter};

const OPPO_PROPS: &str = include_str!("fixtures/devices/oppo_phy120_sdk35/device_props.txt");
const OPPO_DUMPSYS_160M: &str =
    include_str!("fixtures/devices/oppo_phy120_sdk35/dumpsys_5g_160m_running.txt");
const OPPO_CHANNELS_5G: &str = include_str!("fixtures/devices/oppo_phy120_sdk35/channels_5g.json");

const XIAOMI15_PROPS: &str = include_str!("fixtures/devices/xiaomi_24129pn74c_sdk35/device_props.txt");
const XIAOMI15_DUMPSYS_STA_80M: &str =
    include_str!("fixtures/devices/xiaomi_24129pn74c_sdk35/dumpsys_5g_sta_downgraded.txt");
const XIAOMI15_DUMPSYS_160M: &str =
    include_str!("fixtures/devices/xiaomi_24129pn74c_sdk35/dumpsys_5g_160m_running.txt");
const XIAOMI15_CHANNELS_5G: &str = include_str!("fixtures/devices/xiaomi_24129pn74c_sdk35/channels_5g.json");

const XIAOMI13_PROPS: &str = include_str!("fixtures/devices/xiaomi_2211133c_sdk36/device_props.txt");
const XIAOMI13_DUMPSYS_IDLE: &str = include_str!("fixtures/devices/xiaomi_2211133c_sdk36/dumpsys_idle.txt");
const XIAOMI13_DUMPSYS_160M: &str =
    include_str!("fixtures/devices/xiaomi_2211133c_sdk36/dumpsys_5g_160m_running.txt");
const XIAOMI13_DUMPSYS_11BE_STRIPPED: &str =
    include_str!("fixtures/devices/xiaomi_2211133c_sdk36/dumpsys_11be_stripped.txt");
const XIAOMI13_CHANNELS_5G_CN_DFS: &str =
    include_str!("fixtures/devices/xiaomi_2211133c_sdk36/channels_5g_cn_dfs.json");

struct FixtureExecutor {
    props: &'static str,
    channels_json: &'static str,
    dumpsys: &'static str,
    uid: &'static str,
    hostapd_11be: Option<&'static str>,
    recorded: Mutex<Vec<String>>,
}

impl FixtureExecutor {
    fn new(props: &'static str, channels_json: &'static str, dumpsys: &'static str) -> Self {
        Self {
            props,
            channels_json,
            dumpsys,
            uid: "0",
            hostapd_11be: Some("1"),
            recorded: Mutex::new(Vec::new()),
        }
    }

    fn with_uid(mut self, uid: &'static str) -> Self {
        self.uid = uid;
        self
    }

    fn with_hostapd_11be(mut self, flag: Option<&'static str>) -> Self {
        self.hostapd_11be = flag;
        self
    }

    fn commands(&self) -> Vec<String> {
        self.recorded.lock().expect("fixture command lock").clone()
    }
}

impl PrivilegeExecutor for FixtureExecutor {
    fn exec(&self, cmd: &str) -> Result<Output, ExecError> {
        self.recorded
            .lock()
            .expect("fixture command lock")
            .push(cmd.to_string());

        let stdout = if cmd == DEVICE_PROPS_CMD {
            self.props.to_string()
        } else if cmd == DUMPSYS_STATUS_CMD {
            self.dumpsys.to_string()
        } else if cmd == "id -u" {
            format!("{}\n", self.uid)
        } else if cmd.contains(r#""op":"channels""#) {
            self.channels_json.to_string()
        } else if cmd.contains(r#""op":"apply""#) {
            r#"{"schema_version":1,"op":"apply","status":"ok","fallback_tier":1,"tether_code":0,"ap_state":13}"#
                .to_string()
        } else if cmd.contains(r#""op":"stop""#) {
            r#"{"schema_version":1,"op":"stop","status":"ok","tether_code":0,"ap_state":11}"#.to_string()
        } else if cmd.contains(r#""op":"probe_api""#) {
            r#"{"schema_version":1,"op":"probe_api","status":"ok","executor_uid":0,"wifi_service":true,"tethering_service":true,"ieee80211ax_setter":true,"ieee80211be_setter":true,"max_bandwidth_setter":true,"allowed_acs_channels_setter":true,"tethering_request_builder":true,"tethering_request_inline_softap":true,"tethering_parcel_uid_field":true}"#
                .to_string()
        } else if cmd.contains("ieee80211be=") {
            self.hostapd_11be.map_or_else(String::new, |v| format!("{v}\n"))
        } else {
            String::new()
        };

        Ok(Output {
            status: 0,
            stdout,
            stderr: String::new(),
        })
    }

    fn name(&self) -> &'static str {
        "fixture-executor"
    }
}

#[test]
fn multi_oem_device_identity_and_channel_policy_matrix() {
    let profile_auto_160 = RadioProfile {
        band: Band::B5G,
        bandwidth: Bandwidth::W160,
        channel: None,
        security: Security::Wpa3Sae,
        ..RadioProfile::default()
    };
    let base_160 = ChannelPlanner::plan(&profile_auto_160);

    let cases: &[(&str, &str, &str)] = &[
        (OPPO_PROPS, "PHY120", "oplus(coloros)"),
        (XIAOMI15_PROPS, "24129PN74C", "generic(qualcomm)"),
        (XIAOMI13_PROPS, "2211133C", "generic(qualcomm)"),
    ];

    for &(props, expected_model, expected_adapter) in cases {
        let exec = FixtureExecutor::new(props, OPPO_CHANNELS_5G, XIAOMI13_DUMPSYS_IDLE);
        let dev = DeviceInfo::from_executor(&exec).expect("parse device props");
        assert_eq!(dev.model, expected_model);
        let adapter = detect_adapter(&dev);
        assert_eq!(adapter.name(), expected_adapter);
        assert_eq!(
            adapter.refine_channels(base_160, &profile_auto_160),
            base_160,
            "auto 160 MHz channel plan mismatch for {expected_model}"
        );
    }

    // Explicit manual DFS selection on Xiaomi 13 must not be stripped by Auto ACS policy.
    let exec = FixtureExecutor::new(XIAOMI13_PROPS, XIAOMI13_CHANNELS_5G_CN_DFS, XIAOMI13_DUMPSYS_IDLE);
    let dev = DeviceInfo::from_executor(&exec).expect("xiaomi13 props");
    let adapter = detect_adapter(&dev);
    let manual_dfs = RadioProfile {
        channel: Some(64),
        ..profile_auto_160
    };
    assert!(
        adapter
            .refine_channels(ChannelPlanner::plan(&manual_dfs), &manual_dfs)
            .contains(&64)
    );
}

#[test]
fn parses_all_real_device_dumpsys_snapshots_accurately() {
    let oppo = HotspotState::parse(OPPO_DUMPSYS_160M);
    assert!(oppo.is_running);
    assert_eq!(oppo.ssid, "OPPO-Fixture");
    assert_eq!(oppo.band, Some(Band::B5G));
    assert_eq!(oppo.channel, 44);
    assert_eq!(oppo.frequency, 5220);
    assert_eq!(oppo.bandwidth_mhz, Some(160));
    assert_eq!(oppo.security, Some(Security::Wpa3Sae));
    assert!(oppo.wifi7 && oppo.wifi7_requested && !oppo.wifi7_explicitly_disabled);
    assert!(!oppo.sta_connected);

    let xm15_downgraded = HotspotState::parse(XIAOMI15_DUMPSYS_STA_80M);
    assert!(xm15_downgraded.is_running);
    assert_eq!(xm15_downgraded.band, Some(Band::B5G));
    assert_eq!(xm15_downgraded.channel, 40);
    assert_eq!(xm15_downgraded.frequency, 5200);
    assert_eq!(xm15_downgraded.bandwidth_mhz, Some(80));
    assert!(xm15_downgraded.sta_connected);
    assert_eq!(xm15_downgraded.sta_frequency, Some(2417));

    let xm13_idle = HotspotState::parse(XIAOMI13_DUMPSYS_IDLE);
    assert!(!xm13_idle.is_running);
    assert_eq!(xm13_idle.ssid, "Xiaomi-13-Fixture");
    assert_eq!(xm13_idle.security, Some(Security::Wpa2Psk));
    assert_eq!(xm13_idle.ap_instance_count, 0);
    assert!(xm13_idle.wifi7_explicitly_disabled);

    let xm13_stripped = HotspotState::parse(XIAOMI13_DUMPSYS_11BE_STRIPPED);
    assert!(xm13_stripped.is_running);
    assert_eq!(xm13_stripped.reported_standard, Some(6));
    assert!(!xm13_stripped.wifi7 && xm13_stripped.wifi6);
    assert!(xm13_stripped.wifi7_explicitly_disabled);
}

#[test]
fn oppo_phy120_apply_emits_coloros_routine_and_preserves_full_160m_plan() {
    let exec = FixtureExecutor::new(OPPO_PROPS, OPPO_CHANNELS_5G, OPPO_DUMPSYS_160M);
    let summary = ApplyRfProfileUseCase::default()
        .execute(&RadioProfile::default(), None, &exec)
        .expect("OPPO 5G 160MHz apply should succeed");

    assert_eq!(summary.device_model, "PHY120");
    assert_eq!(summary.adapter_name, "oplus(coloros)");
    assert_eq!(summary.planned_channels, vec![36, 40, 44, 48, 52, 56, 60, 64]);
    assert_eq!(summary.verified_radio.channel, 44);
    assert_eq!(summary.verified_radio.bandwidth_mhz, Some(160));
    assert_eq!(summary.verified_radio.hostapd_11be_enabled, Some(true));

    let cmds = exec.commands();
    assert!(
        cmds.iter()
            .any(|c| c == "settings put secure wifi_cap_center_debug_routine 101"),
        "expected ColorOS 160 MHz PA routine command"
    );
}

#[test]
fn generic_qcom_apply_skips_coloros_routine_and_preserves_usable_channels() {
    let exec = FixtureExecutor::new(XIAOMI13_PROPS, XIAOMI13_CHANNELS_5G_CN_DFS, XIAOMI13_DUMPSYS_160M);
    let summary = ApplyRfProfileUseCase::default()
        .execute(&RadioProfile::default(), None, &exec)
        .expect("generic Qualcomm 5G 160MHz apply should succeed");

    assert_eq!(summary.device_model, "2211133C");
    assert_eq!(summary.adapter_name, "generic(qualcomm)");
    assert_eq!(summary.planned_channels, vec![36, 40, 44, 48, 52, 56, 60, 64]);
    assert_eq!(summary.verified_radio.channel, 36);
    assert_eq!(summary.verified_radio.bandwidth_mhz, Some(160));

    let cmds = exec.commands();
    assert!(
        !cmds.iter().any(|c| c.contains("wifi_cap_center")),
        "generic Qualcomm adapter must never issue ColorOS settings mutations"
    );
    let apply_cmd = cmds
        .iter()
        .find(|c| c.contains(r#""op":"apply""#))
        .expect("apply bridge invocation");
    assert!(
        apply_cmd.contains(r#""allowed_acs_channels":[36,40,44,48,52,56,60,64]"#),
        "expected usable ACS channels in bridge payload: {apply_cmd}"
    );
}

#[test]
fn xiaomi15_apply_detects_sta_ap_downgrade_and_recovers_when_sta_disconnected() {
    let downgraded_exec =
        FixtureExecutor::new(XIAOMI15_PROPS, XIAOMI15_CHANNELS_5G, XIAOMI15_DUMPSYS_STA_80M);
    let err = ApplyRfProfileUseCase::default()
        .execute(&RadioProfile::default(), None, &downgraded_exec)
        .expect_err("STA+AP 80 MHz downgrade must fail radio verification");
    let msg = err.to_string();
    assert!(
        matches!(err, OrchestratorError::RadioVerification(_)),
        "expected RadioVerification error, got {err:?}"
    );
    assert!(msg.contains("2.4 GHz"), "expected STA band in {msg}");
    assert!(msg.contains("STA+AP"), "expected STA+AP cause in {msg}");

    let clean_exec = FixtureExecutor::new(XIAOMI15_PROPS, XIAOMI15_CHANNELS_5G, XIAOMI15_DUMPSYS_160M)
        .with_uid("2000")
        .with_hostapd_11be(None);
    let ok = ApplyRfProfileUseCase::default()
        .execute(&RadioProfile::default(), None, &clean_exec)
        .expect("Xiaomi 15 Shizuku UID 2000 5G 160 MHz should succeed after STA disconnect");
    assert_eq!(ok.device_model, "24129PN74C");
    assert_eq!(ok.verified_radio.channel, 36);
    assert_eq!(ok.verified_radio.bandwidth_mhz, Some(160));
}

#[test]
fn xiaomi13_rejects_stripped_11be_and_enforces_root_gate_for_6g() {
    let stripped_exec = FixtureExecutor::new(
        XIAOMI13_PROPS,
        XIAOMI13_CHANNELS_5G_CN_DFS,
        XIAOMI13_DUMPSYS_11BE_STRIPPED,
    );
    let stripped_err = ApplyRfProfileUseCase::default()
        .execute(&RadioProfile::default(), None, &stripped_exec)
        .expect_err("explicitly disabled 11be must never pass Wi-Fi 7 verification");
    assert!(
        stripped_err.to_string().contains("802.11be"),
        "expected 802.11be downgrade message, got: {stripped_err}"
    );

    let shizuku_6g = FixtureExecutor::new(XIAOMI13_PROPS, XIAOMI13_CHANNELS_5G_CN_DFS, XIAOMI13_DUMPSYS_IDLE)
        .with_uid("2000");
    let profile_6g = RadioProfile {
        band: Band::B6G,
        bandwidth: Bandwidth::W320,
        channel: Some(37),
        security: Security::Wpa3Sae,
        ..RadioProfile::default()
    };
    let root_err = ApplyRfProfileUseCase::default()
        .execute(&profile_6g, None, &shizuku_6g)
        .expect_err("6 GHz under Shizuku UID 2000 must fail closed");
    assert!(matches!(root_err, OrchestratorError::RootRequired));
    assert_eq!(
        shizuku_6g.commands(),
        vec!["id -u".to_string()],
        "Root gate must reject before querying device or touching radio"
    );
}

#[test]
fn device_fixtures_are_privacy_sanitized_and_match_multi_ko_discovery() {
    let fixtures_root = Path::new(env!("CARGO_MANIFEST_DIR")).join("tests/fixtures/devices");
    let mut visited = 0usize;
    for device_entry in fs::read_dir(&fixtures_root).expect("read devices fixtures dir") {
        let device_dir = device_entry.expect("device dir entry").path();
        assert!(device_dir.is_dir(), "expected per-device directory");
        for file_entry in fs::read_dir(&device_dir).expect("read per-device fixtures") {
            let path = file_entry.expect("fixture file entry").path();
            let text = fs::read_to_string(&path).expect("read fixture UTF-8");
            assert!(
                !text.contains("/home/"),
                "fixture must not leak host user path: {}",
                path.display()
            );
            assert!(
                !text.contains("wpa_passphrase="),
                "fixture must not store raw credentials: {}",
                path.display()
            );
            visited += 1;
        }
    }
    assert!(visited >= 14, "expected full multi-OEM fixture corpus");

    // Verify Xiaomi 13 /proc/modules snippet resolves the loaded `kiwi_v2` module name cleanly.
    let proc_mods = include_str!("fixtures/devices/xiaomi_2211133c_sdk36/proc_modules_multi_ko.txt");
    let matched_module = proc_mods
        .lines()
        .filter_map(|line| line.split_whitespace().next())
        .find(|name| name.contains("kiwi") || name.contains("peach") || name.starts_with("qca_cld3_"));
    assert_eq!(matched_module, Some("kiwi_v2"));
}

#[test]
fn structured_json_bridge_probe_stop_and_apply_roundtrip() {
    let exec = FixtureExecutor::new(XIAOMI13_PROPS, XIAOMI13_CHANNELS_5G_CN_DFS, XIAOMI13_DUMPSYS_160M);
    let probe =
        probe_bridge_api("/data/local/tmp/binderbridge.dex", &exec).expect("probe_api JSON should decode");
    assert!(probe.wifi_service && probe.tethering_service);
    assert!(probe.ieee80211be_setter && probe.tethering_request_inline_softap);
    assert!(probe.tethering_parcel_uid_field);
    assert!(probe.to_json().contains("\"op\":\"probe_api\""));

    StopHotspotUseCase::default()
        .execute(&exec)
        .expect("structured JSON stop should succeed");
}

#[test]
fn generic_6g_probe_and_planner_cover_qualcomm_matrix() {
    // 1. OPPO PHY120 (Snapdragon 8 Gen 3 / kiwi_v2, global hostapd_cli present, Band 4 locked in INI).
    let oppo_raw = "\
MOD_NAME=kiwi_v2
MOD_PATH=/vendor_dlkm/lib/modules/qca_cld3_kiwi_v2.ko
INI_PATH=/odm/etc/wifi/WCNSS_qcom_cfg.ini
HOSTAPD=/vendor/bin/hw/hostapd
HOSTAPD_CLI=/vendor/bin/hostapd_cli
BDF=1
REG=CN
---PROC_MODULES---
kiwi_v2 11534336 0 - Live 0x0000000000000000 (O)
---INI_CONTENT---
BandCapability=3
gindoor_channel_support=0
gSapAllowAllChannel=1
g11dSupportEnabled=1
END
---IW_PHY---
Wiphy phy0
\tBand 2:
\t\t* 5180.0 MHz [36] (20.0 dBm)
";
    let oppo_report = parse_probe_collection(0, oppo_raw);
    assert_eq!(oppo_report.driver_family, DriverFamily::QcaCld3);
    assert_eq!(oppo_report.launch_mode, HostapdLaunchMode::GlobalCli);
    assert_eq!(oppo_report.verdict, SupportVerdict::NeedsIniInject);
    assert!(oppo_report.module_loaded && oppo_report.module_reloadable);
    assert!(oppo_report.bdf_present);
    let oppo_json = oppo_report.to_json();
    assert!(oppo_json.contains("\"schema_version\":1"));
    assert!(oppo_json.contains("\"verdict\":\"needs_ini_inject\""));
    assert!(oppo_json.contains("\"launch_mode\":\"global_cli\""));
    let oppo_plan = plan_6g_injection(&oppo_report, false);
    assert!(matches!(
        oppo_plan,
        InjectionPlan::QcomIniOverlay {
            ref module_name,
            ref patches,
            ..
        } if module_name == "kiwi_v2"
            && patches.contains(&("BandCapability", "7"))
            && patches.contains(&("gindoor_channel_support", "1"))
            && patches.contains(&("g11dSupportEnabled", "0"))
            && !patches.iter().any(|&(k, _)| k == "gSapAllowAllChannel")
    ));

    // 2. Xiaomi 13 (Android 16 SDK 36, hostapd_cli stripped -> DirectConf, multi-.ko proc_modules fixture).
    let xm13_proc = include_str!("fixtures/devices/xiaomi_2211133c_sdk36/proc_modules_multi_ko.txt");
    let xm13_raw = format!(
        "MOD_NAME=kiwi_v2\n\
         MOD_PATH=/vendor_dlkm/lib/modules/qca_cld3_kiwi_v2.ko\n\
         INI_PATH=/vendor/firmware_mnt/image/wlan/qca_cld/kiwi_v2/WCNSS_qcom_cfg.ini\n\
         HOSTAPD=/vendor/bin/hw/hostapd\n\
         HOSTAPD_CLI=\n\
         BDF=1\n\
         REG=CN\n\
         ---PROC_MODULES---\n\
         {xm13_proc}\n\
         ---INI_CONTENT---\n\
         BandCapability=7\n\
         gindoor_channel_support=1\n\
         gSapAllowAllChannel=1\n\
         g11dSupportEnabled=0\n\
         END\n\
         ---IW_PHY---\n\
         Wiphy phy0\n\
         \tBand 4:\n\
         \t\tEHT PHY Capabilities:\n\
         \t\t\t320 MHz in the 6 GHz band\n\
         \t\tFrequencies:\n\
         \t\t\t* 6135.0 MHz [37] (disabled)\n"
    );
    let xm13_report = parse_probe_collection(0, &xm13_raw);
    assert_eq!(xm13_report.launch_mode, HostapdLaunchMode::DirectConf);
    assert_eq!(xm13_report.verdict, SupportVerdict::NeedsRegdomOnly);
    assert_eq!(xm13_report.phy_6g.max_6g_width_mhz, 320);
    assert!(xm13_report.phy_6g.eht_6g_supported);
    assert_eq!(plan_6g_injection(&xm13_report, false), InjectionPlan::RegdomOnly);
    // Requesting concurrency bypass upgrades RegdomOnly to minimal SCC/SBS overlay.
    assert!(matches!(
        plan_6g_injection(&xm13_report, true),
        InjectionPlan::QcomIniOverlay { ref patches, .. }
            if patches == &[("gWlanMccToSccSwitchMode", "0"), ("enable_sbs", "1")]
    ));
}

#[test]
fn generic_6g_probe_caps_wifi6e_qca6490_at_160mhz_without_eht() {
    // Qualcomm Wi-Fi 6E chip (qca6490) already unlocked -> ReadyDirect capped at 160 MHz, no EHT.
    let qca6490_raw = "\
MOD_NAME=qca6490
MOD_PATH=/vendor/lib/modules/qca_cld3_qca6490.ko
INI_PATH=/mnt/vendor/persist/wlan/WCNSS_qcom_cfg.ini
HOSTAPD=/vendor/bin/hw/hostapd
HOSTAPD_CLI=/vendor/bin/hostapd_cli
BDF=1
REG=US
---PROC_MODULES---
qca6490 9400000 0 - Live 0x0 (O)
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
\t\tFrequencies:
\t\t\t* 5975.0 MHz [5] (24.0 dBm)
\t\t\t* 6135.0 MHz [37] (24.0 dBm)
";
    let qca6490_report = parse_probe_collection(0, qca6490_raw);
    assert_eq!(qca6490_report.verdict, SupportVerdict::ReadyDirect);
    assert_eq!(qca6490_report.phy_6g.max_6g_width_mhz, 160);
    assert!(!qca6490_report.phy_6g.eht_6g_supported);
    assert_eq!(qca6490_report.phy_6g.first_usable_channel, Some(5));
    assert_eq!(plan_6g_injection(&qca6490_report, false), InjectionPlan::NoOp);
}

#[test]
fn generic_6g_probe_blocks_non_qcom_and_held_modules() {
    // 1. Non-Qualcomm (MediaTek) without Band 4 -> Unsupported without unloading anything.
    let mtk_raw = "\
MOD_NAME=wlan_drv_gen4m_6639
MOD_PATH=
INI_PATH=
HOSTAPD=/vendor/bin/hw/hostapd
HOSTAPD_CLI=/vendor/bin/hostapd_cli
BDF=0
REG=CN
---PROC_MODULES---
wlan_drv_gen4m_6639 6200000 1 conninfra, Live 0x0 (O)
---INI_CONTENT---
---IW_PHY---
Wiphy phy0
\tBand 2:
\t\t* 5180.0 MHz [36] (20.0 dBm)
";
    let mtk_report = parse_probe_collection(0, mtk_raw);
    assert_eq!(mtk_report.driver_family, DriverFamily::Unsupported);
    assert_eq!(mtk_report.verdict, SupportVerdict::Unsupported);
    assert!(!mtk_report.module_reloadable);
    assert!(matches!(
        plan_6g_injection(&mtk_report, false),
        InjectionPlan::Unsupported(_)
    ));

    // 5. Qualcomm module with blocking kernel holders -> Unsupported (never rmmod -f).
    let blocked_raw = "\
MOD_NAME=peach_v2
MOD_PATH=/vendor_dlkm/lib/modules/qca_cld3_peach_v2.ko
INI_PATH=/odm/etc/wifi/WCNSS_qcom_cfg.ini
HOSTAPD=/vendor/bin/hw/hostapd
HOSTAPD_CLI=/vendor/bin/hostapd_cli
BDF=1
REG=CN
---PROC_MODULES---
peach_v2 12000000 1 oem_wlan_hook, Live 0x0 (O)
---INI_CONTENT---
BandCapability=3
END
---IW_PHY---
Wiphy phy0
\tBand 2:
\t\t* 5180.0 MHz [36] (20.0 dBm)
";
    let blocked_report = parse_probe_collection(0, blocked_raw);
    assert!(blocked_report.module_loaded && !blocked_report.module_reloadable);
    assert_eq!(blocked_report.verdict, SupportVerdict::Unsupported);
    assert!(matches!(
        plan_6g_injection(&blocked_report, false),
        InjectionPlan::Unsupported(_)
    ));
}
