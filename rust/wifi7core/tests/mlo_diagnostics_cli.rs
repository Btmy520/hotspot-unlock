//! Host CLI checks with fake bounded transport; no device, network or system writes.
#![cfg(unix)]

use std::fs;
use std::os::unix::fs::PermissionsExt;
use std::path::PathBuf;
use std::process::{Command, Output};
use std::time::{SystemTime, UNIX_EPOCH};

struct FakeTransport(PathBuf);

impl FakeTransport {
    fn new() -> Self {
        let nonce = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .expect("clock")
            .as_nanos();
        let directory = std::env::temp_dir().join(format!("mlo-cli-{}-{nonce}", std::process::id()));
        fs::create_dir(&directory).expect("test directory");
        let script = directory.join("timeout");
        fs::write(
            &script,
            r#"#!/bin/sh
printf '%s\n' "$6" >> "$MLO_TEST_MARKER"
case "$6" in
'id -u') printf '%s\n' "${MLO_TEST_UID-0}" ;;
'cmd wifi get-softap-supported-features') printf '%s' "$MLO_TEST_GATE"; exit "${MLO_TEST_GATE_EXIT-0}" ;;
'cmd wifi get-overlay-config-values') printf '%s' "$MLO_TEST_RESOURCES" ;;
app_process*'"target":"wifi"'*) printf '%s' "$MLO_TEST_WIFI_HAL" ;;
app_process*'"target":"hostapd"'*) printf '%s' "$MLO_TEST_HOSTAPD_HAL" ;;
'iw dev') printf '%s' "$MLO_TEST_AP" ;;
*) exit 127 ;;
esac
"#,
        )
        .expect("fake timeout");
        fs::set_permissions(&script, fs::Permissions::from_mode(0o755)).expect("executable");
        Self(directory)
    }

    fn command(&self) -> Command {
        let mut command = Command::new(env!("CARGO_BIN_EXE_wifi7core"));
        command.env("PATH", &self.0).env("MLO_TEST_MARKER", self.0.join("called"))
            .env("MLO_TEST_GATE", include_str!("fixtures/phy120-mlo-softap-features-20261023.txt"))
            .env("MLO_TEST_RESOURCES", include_str!("fixtures/phy120-mlo-resources-20261023-sanitized.txt"))
            .env("MLO_TEST_AP", include_str!("fixtures/phy120-iw-dev-ap-without-channel.txt"))
            .env("MLO_TEST_WIFI_HAL", r#"{"schema_version":1,"executor_uid":0,"target":"wifi","status":"observed","interface_version":1}"#)
            .env("MLO_TEST_HOSTAPD_HAL", r#"{"schema_version":1,"executor_uid":0,"target":"hostapd","status":"observed","interface_version":1}"#);
        command
    }

    fn commands(&self) -> String {
        fs::read_to_string(self.0.join("called")).expect("transport log")
    }
}

impl Drop for FakeTransport {
    fn drop(&mut self) {
        fs::remove_dir_all(&self.0).expect("remove test directory");
    }
}

fn report(output: &Output) -> serde_json::Value {
    assert!(output.status.success());
    assert_eq!(output.stderr, [] as [u8; 0]);
    let merged = [output.stdout.as_slice(), output.stderr.as_slice()].concat();
    assert!(merged.len() < 32_768);
    serde_json::from_slice(&merged).expect("one complete JSON report")
}

#[test]
fn root_cli_matches_shared_report_and_emits_only_fixed_read_commands() {
    let transport = FakeTransport::new();
    let output = transport
        .command()
        .args([
            "mlo-diagnostics",
            "--json",
            "--lang",
            "zh",
            "--bridge-path",
            "/test.dex",
        ])
        .output()
        .expect("CLI");
    let expected: serde_json::Value = serde_json::from_str(
        include_str!("fixtures/mlo-diagnostics-reports.jsonl")
            .lines()
            .next()
            .expect("fixture"),
    )
    .expect("report fixture");
    assert_eq!(report(&output), expected);
    let commands = transport.commands();
    assert_eq!(commands.lines().count(), 6);
    assert_eq!(commands.lines().next(), Some("id -u"));
    assert_eq!(commands.matches("app_process ").count(), 2);
    for forbidden in [
        "settings put",
        "force-overlay",
        "start-softap",
        "stop-softap",
        "dumpsys",
        "get-wifi-supported-features",
        "get-allowed-channel",
    ] {
        assert!(!commands.contains(forbidden));
    }
}

#[test]
fn nonroot_unknown_identity_and_partial_failure_are_exit_zero_single_json() {
    for uid in ["2000", "1000", "4294967295", "", "4294967296"] {
        let transport = FakeTransport::new();
        let output = transport
            .command()
            .args(["mlo-diagnostics", "--json", "--lang", "en"])
            .env("MLO_TEST_UID", uid)
            .output()
            .expect("CLI");
        let body = report(&output);
        let known = ["2000", "1000", "4294967295"].contains(&uid);
        assert_eq!(
            body["framework_gate"]["state"],
            if known { "root_required" } else { "unknown" }
        );
        assert!(body["wifi_hal"]["interface_version"].is_null());
        assert_eq!(transport.commands(), "id -u\n");
    }
    let transport = FakeTransport::new();
    let output = transport
        .command()
        .args(["mlo-diagnostics", "--json"])
        .env("MLO_TEST_GATE_EXIT", "124")
        .env("MLO_TEST_WIFI_HAL", "private_error ssid secret")
        .output()
        .expect("CLI");
    let body = report(&output);
    assert_eq!(body["framework_gate"]["status"], "timed_out");
    assert_eq!(body["wifi_hal"]["status"], "invalid_response");
    assert_eq!(body["hostapd_hal"]["status"], "observed");
    assert_eq!(body["framework_resources"]["status"], "ok");
    assert_eq!(body["ap_snapshot"]["state"], "observed");
    assert!(!String::from_utf8_lossy(&output.stdout).contains("private_error"));
    assert_eq!(transport.commands().lines().count(), 6);
}

#[test]
fn bridge_protocol_fixtures_survive_cli_without_erasing_other_sources() {
    let transport = FakeTransport::new();
    let mut count = 0;
    for line in include_str!("fixtures/mlo-hal-bridge-responses.jsonl").lines() {
        let wire: serde_json::Value = serde_json::from_str(line).expect("fixture");
        if wire["executor_uid"] != 0 || wire["target"].is_null() || wire["status"] == "invalid_request" {
            continue;
        }
        let target = wire["target"].as_str().expect("target");
        let variable = if target == "wifi" {
            "MLO_TEST_WIFI_HAL"
        } else {
            "MLO_TEST_HOSTAPD_HAL"
        };
        let output = transport
            .command()
            .args(["mlo-diagnostics", "--json"])
            .env(variable, line)
            .output()
            .expect("CLI");
        let body = report(&output);
        assert_eq!(body[format!("{target}_hal")]["status"], wire["status"]);
        assert_eq!(
            body[format!("{target}_hal")]["interface_version"],
            wire["interface_version"]
        );
        assert_eq!(body["framework_gate"]["status"], "ok");
        assert_eq!(body["ap_snapshot"]["state"], "observed");
        count += 1;
    }
    assert!(count >= 20);
}

#[test]
fn cli_rejects_write_or_arbitrary_service_options_before_transport() {
    let transport = FakeTransport::new();
    for option in ["--set", "--target", "--transaction", "--service", "--enable"] {
        let output = transport
            .command()
            .args(["mlo-diagnostics", "--json", option, "1"])
            .output()
            .expect("CLI syntax check");
        assert!(!output.status.success());
    }
    assert!(!transport.0.join("called").exists());
}
