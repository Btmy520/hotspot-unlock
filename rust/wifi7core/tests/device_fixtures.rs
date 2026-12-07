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
use wifi7core::orchestrator::{
    ApplyRfProfileUseCase, OrchestratorError, StopHotspotUseCase, probe_bridge_api,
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

    let cases: &[(&str, &str, &str, &[u8])] = &[
        (
            OPPO_PROPS,
            "PHY120",
            "oplus(coloros)",
            &[
                36, 40, 44, 48, 52, 56, 60, 64, 100, 104, 108, 112, 116, 120, 124, 128,
            ],
        ),
        (XIAOMI15_PROPS, "24129PN74C", "xiaomi(hyperos)", &[36, 40, 44, 48]),
        (XIAOMI13_PROPS, "2211133C", "xiaomi(hyperos)", &[36, 40, 44, 48]),
    ];

    for &(props, expected_model, expected_adapter, expected_auto_channels) in cases {
        let exec = FixtureExecutor::new(props, OPPO_CHANNELS_5G, XIAOMI13_DUMPSYS_IDLE);
        let dev = DeviceInfo::from_executor(&exec).expect("parse device props");
        assert_eq!(dev.model, expected_model);
        let adapter = detect_adapter(&dev);
        assert_eq!(adapter.name(), expected_adapter);
        assert_eq!(
            adapter.refine_channels(base_160, &profile_auto_160),
            expected_auto_channels,
            "auto 160 MHz channel filter mismatch for {expected_model}"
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
fn xiaomi13_apply_filters_cn_dfs_channels_and_skips_coloros_routine() {
    let exec = FixtureExecutor::new(XIAOMI13_PROPS, XIAOMI13_CHANNELS_5G_CN_DFS, XIAOMI13_DUMPSYS_160M);
    let summary = ApplyRfProfileUseCase::default()
        .execute(&RadioProfile::default(), None, &exec)
        .expect("Xiaomi 13 5G 160MHz apply should succeed on non-DFS primary");

    assert_eq!(summary.device_model, "2211133C");
    assert_eq!(summary.adapter_name, "xiaomi(hyperos)");
    assert_eq!(summary.planned_channels, vec![36, 40, 44, 48]);
    assert_eq!(summary.verified_radio.channel, 36);
    assert_eq!(summary.verified_radio.bandwidth_mhz, Some(160));

    let cmds = exec.commands();
    assert!(
        !cmds.iter().any(|c| c.contains("wifi_cap_center")),
        "Xiaomi adapter must never issue ColorOS settings mutations"
    );
    let apply_cmd = cmds
        .iter()
        .find(|c| c.contains(r#""op":"apply""#))
        .expect("apply bridge invocation");
    assert!(
        apply_cmd.contains(r#""allowed_acs_channels":[36,40,44,48]"#),
        "expected DFS-free ACS channels in bridge payload: {apply_cmd}"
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
