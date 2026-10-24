//! Host-only local/Root gates and single-object output; no device transport.

use std::process::Command;

#[test]
fn remote_checkpoint_is_rejected_as_one_json_before_any_executable_lookup() {
    for operation in ["create", "status", "check", "discard"] {
        let output = Command::new(env!("CARGO_BIN_EXE_wifi7core"))
            .args([
                "--adb",
                "mlo-checkpoint",
                operation,
                "--json",
                "--bridge-path",
                "/a'$(must-never-run).dex",
            ])
            .env("PATH", "/nonexistent/checkpoint-test-path")
            .output()
            .expect("local binary");
        assert!(!output.status.success());
        let merged = [output.stdout, output.stderr].concat();
        let report: serde_json::Value = serde_json::from_slice(&merged).expect("single JSON object");
        assert_eq!(report["status"], "local_execution_required");
        assert_eq!(report["operation"], operation);
        assert_eq!(report["control_status"], "not_checked");
        assert_eq!(report["restore_supported"], false);
        assert_eq!(report["activation_supported"], false);
        assert_eq!(report.as_object().expect("object").len(), 9);
    }
}

#[test]
fn unprivileged_checkpoint_never_falls_back_to_a_shell_reported_uid() {
    // SAFETY: geteuid has no arguments and does not change process state.
    let uid = unsafe { libc::geteuid() };
    if uid == 0 {
        return; // Synthetic UID combinations are covered by orchestrator tests.
    }
    for operation in ["create", "status", "check", "discard"] {
        let output = Command::new(env!("CARGO_BIN_EXE_wifi7core"))
            .args(["mlo-checkpoint", operation, "--json"])
            .env("PATH", "/nonexistent/checkpoint-test-path")
            .output()
            .expect("local binary");
        assert!(!output.status.success());
        let merged = [output.stdout, output.stderr].concat();
        let report: serde_json::Value = serde_json::from_slice(&merged).expect("single JSON object");
        assert_eq!(report["status"], "root_required");
        assert_eq!(report["executor_uid"], uid);
        assert_eq!(report["control_status"], "not_checked");
    }
}
