//! Host-only CLI regression: fake timeout transport, no device/network or real writes.
#![cfg(unix)]

use std::fs;
use std::os::unix::fs::PermissionsExt;
use std::path::PathBuf;
use std::process::Command;
use std::time::{SystemTime, UNIX_EPOCH};

struct FakeTransport(PathBuf);
impl FakeTransport {
    fn new() -> Self {
        let nonce = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .expect("clock")
            .as_nanos();
        let directory = std::env::temp_dir().join(format!("idle-cli-{}-{nonce}", std::process::id()));
        fs::create_dir(&directory).expect("temporary test directory");
        let script = directory.join("timeout");
        fs::write(&script, "#!/bin/sh\nprintf called >> \"$IDLE_TEST_MARKER\"\ncase \"$6\" in\n'id -u') printf '0\\n' ;;\napp_process*) printf '%s\\n' \"$IDLE_TEST_RESPONSE\" ;;\n*) printf '' ;;\nesac\n").expect("fake transport");
        fs::set_permissions(&script, fs::Permissions::from_mode(0o755)).expect("executable");
        Self(directory)
    }

    fn command(&self) -> Command {
        let mut command = Command::new(env!("CARGO_BIN_EXE_wifi7core"));
        command
            .env("PATH", &self.0)
            .env("IDLE_TEST_MARKER", self.0.join("called"));
        command
    }
}
impl Drop for FakeTransport {
    fn drop(&mut self) {
        fs::remove_dir_all(&self.0).expect("remove test directory");
    }
}

#[test]
fn idle_business_failures_keep_combined_stdout_stderr_as_one_json_object() {
    let transport = FakeTransport::new();
    let mut checked = 0;
    for line in include_str!("fixtures/idle-timeout-bridge-responses.jsonl").lines() {
        let body: serde_json::Value = serde_json::from_str(line).expect("fixture");
        if body["executor_uid"] != 0 || body["error"] == "invalid_request" {
            continue;
        }
        let mut command = transport.command();
        command.args([
            "idle-timeout",
            body["operation"].as_str().expect("operation"),
            "--json",
        ]);
        if body["operation"] == "set" {
            command.args([
                "--enabled",
                if body["requested_enabled"] == true {
                    "true"
                } else {
                    "false"
                },
            ]);
        }
        let output = command
            .env("IDLE_TEST_RESPONSE", line)
            .output()
            .expect("host CLI");
        let merged = [output.stdout.as_slice(), output.stderr.as_slice()].concat();
        let report: serde_json::Value = serde_json::from_slice(&merged).expect("single combined JSON");
        let success = body["error"] == "none"
            && (body["readback_state"] == "observed" || body["readback_state"] == "matched");
        assert_eq!(output.status.success(), success, "{line}");
        assert_eq!(report["write_state"], body["write_state"]);
        assert_eq!(report["readback_state"], body["readback_state"]);
        assert_eq!(report["runtime"]["state"], "unknown");
        checked += 1;
    }
    assert!(checked >= 30);
}

#[test]
fn deprecated_commands_exit_before_any_transport_or_mutation() {
    let transport = FakeTransport::new();
    for args in [
        vec!["antisleep"],
        vec!["antisleep", "--restore"],
        vec!["watchdog", "--interval", "1"],
    ] {
        let output = transport
            .command()
            .args(args)
            .output()
            .expect("deprecated command");
        assert!(!output.status.success());
        assert!(String::from_utf8_lossy(&output.stderr).contains("idle-timeout"));
        assert!(!transport.0.join("called").exists());
    }
}
