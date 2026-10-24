//! Host CLI identity gates and exact user intent; no device or framework writes.

use std::process::Command;

const ID: &str = "12345678-1234-5678-9abc-123456789abc";

#[test]
fn remote_and_nonroot_requests_emit_one_json_before_any_executable_lookup() {
    // SAFETY: geteuid has no arguments and does not mutate process state.
    let uid = unsafe { libc::geteuid() };
    for operation in ["prepare", "status", "apply", "restore", "discard"] {
        for remote in [false, true] {
            if !remote && uid == 0 {
                continue;
            }
            let mut command = Command::new(env!("CARGO_BIN_EXE_wifi7core"));
            command
                .args(["config-transaction", operation, "--json"])
                .env("PATH", "/nonexistent/transaction-test-path");
            if matches!(operation, "apply" | "restore" | "discard") {
                command.args(["--transaction-id", ID]);
            }
            if remote {
                command.arg("--adb");
            }
            let output = command.output().expect("local CLI");
            assert!(!output.status.success());
            let combined = [output.stdout, output.stderr].concat();
            let report: serde_json::Value = serde_json::from_slice(&combined).expect("single JSON");
            assert_eq!(
                report["status"],
                if remote {
                    "local_execution_required"
                } else {
                    "root_required"
                }
            );
            assert_eq!(report["executor_uid"], uid);
            assert_eq!(report["operation"], operation);
            assert_eq!(report["write_attempted"], false);
            assert_eq!(report["transaction_id"], serde_json::Value::Null);
            assert_eq!(report["restore_supported"], true);
            assert_eq!(report["activation_supported"], false);
            assert_eq!(report.as_object().expect("object").len(), 12);
        }
    }
}

#[test]
fn unsupported_operations_flags_and_noncanonical_ids_stop_before_transport() {
    for args in [
        vec!["config-transaction", "commit"],
        vec!["config-transaction", "prepare", "--timeout-ms", "60000"],
        vec!["config-transaction", "prepare", "--auto-shutdown", "true"],
        vec![
            "config-transaction",
            "apply",
            "--transaction-id",
            "12345678-1234-5678-9ABC-123456789ABC",
        ],
        vec!["config-transaction", "restore", "--transaction-id", "$(id)"],
        vec![
            "config-transaction",
            "discard",
            "--transaction-id",
            "12345678123456789abc123456789abc",
        ],
        vec![
            "config-transaction",
            "apply",
            "--transaction-id",
            ID,
            "--transaction-id",
            ID,
        ],
    ] {
        let output = Command::new(env!("CARGO_BIN_EXE_wifi7core"))
            .args(args)
            .env("PATH", "/nonexistent/transaction-test-path")
            .output()
            .expect("CLI");
        assert!(!output.status.success());
        assert_eq!(output.stdout, [] as [u8; 0]);
        assert_ne!(output.stderr, [] as [u8; 0]);
    }
}
