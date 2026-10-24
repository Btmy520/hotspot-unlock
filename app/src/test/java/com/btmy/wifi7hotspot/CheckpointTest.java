package com.btmy.wifi7hotspot;

/** Host regression for the actual flat parser and process-wide request owner. */
public final class CheckpointTest {
    private static int assertions;
    private static final String BASE = "{\"schema_version\":1,\"operation\":\"create\",\"executor_uid\":0,\"status\":\"created\",\"configuration_match\":true,\"parcel_bytes\":100,\"control_status\":\"not_checked\",\"restore_supported\":false,\"activation_supported\":false}";
    private static void check(boolean value) { assertions++; if (!value) throw new AssertionError(); }
    private static void rejects(Runnable action) {
        assertions++;
        try { action.run(); } catch (IllegalArgumentException | IllegalStateException expected) { return; }
        throw new AssertionError("Accepted invalid input/state");
    }
    private static String result(String op, String status, String match, String size) {
        return BASE.replace("\"create\"", "\"" + op + "\"").replace("\"created\"", "\"" + status + "\"")
                .replace("\"configuration_match\":true", "\"configuration_match\":" + match).replace("\"parcel_bytes\":100", "\"parcel_bytes\":" + size);
    }
    public static void main(String[] args) throws Exception {
        CheckpointReport saved = CheckpointReport.parse(BASE);
        check(saved.successful() && saved.configurationMatch && saved.parcelBytes == 100);
        check(CheckpointReport.parse(saved.toJson()).toJson().equals(saved.toJson()));
        for (String raw : new String[]{
                result("status", "present", "null", "65536"), result("check", "checked", "false", "1"),
                result("check", "checked", "true", "100"), result("discard", "discarded", "null", "null"),
                result("status", "absent", "null", "null"), result("check", "absent", "null", "null"),
                result("discard", "absent", "null", "null")}) {
            CheckpointReport report = CheckpointReport.parse(raw);
            check(report.successful()); check(CheckpointReport.parse(report.toJson()).toJson().equals(report.toJson()));
        }
        for (String status : new String[]{"already_exists", "invalid_request", "incompatible_checkpoint", "invalid_checkpoint",
                "unsafe_storage", "busy", "unavailable", "io_error", "invalid_response", "local_execution_required"}) {
            check(!CheckpointReport.parse(result("create", status, "null", "null")).successful());
        }
        check(!CheckpointReport.parse(result("check", "root_required", "null", "null").replace("\"executor_uid\":0", "\"executor_uid\":2000")).successful());
        for (String bad : new String[]{BASE + "{}", BASE.replace("{", "{/*secret*/"), BASE.replace('"', '\''),
                BASE.replace("true", "True"), BASE.replace("100", "1e2"), BASE.replace("100", "100.0"),
                BASE.replace("100", "0100"), BASE.replace("100", "-1"), BASE.replace("100", "65537"),
                BASE.replace("100", "99999999999999999999999999999"), BASE.replace("100", "null"),
                BASE.replace("100", "[100]"), BASE.replace("{", "{\"schema_version\":1,"),
                BASE.replace("{", "{\"passphrase\":\"secret\","), BASE.replace("schema_version\":1", "schema_version\":2"),
                BASE.replace("activation_supported\":false", "activation_supported\":true"),
                BASE.replace("restore_supported\":false", "restore_supported\":true"),
                BASE.replace("created", "checked"), BASE.replace("not_checked", "responsive"),
                result("create", "created", "false", "100"), result("create", "absent", "null", "null"),
                result("status", "present", "true", "100"), result("check", "checked", "null", "100"),
                result("status", "root_required", "null", "null"), result("check", "already_exists", "null", "null"),
                BASE.replace("executor_uid\":0", "executor_uid\":2000"), BASE.replace("}", ",}"),
                BASE.replace("\"operation\"", "operation"), BASE.replace("status", "unknown_field"),
                new String(new char[5000]).replace('\0', '{')}) rejects(() -> CheckpointReport.parse(bad));
        rejects(() -> CheckpointReport.command("status; reboot"));
        for (String control : new String[]{"\0", "\f", "\u000B"}) rejects(() -> CheckpointReport.parse(control + BASE));
        for (String op : new String[]{"create", "status", "check", "discard"}) check(CheckpointReport.command(op).equals("mlo-checkpoint " + op + " --json"));
        PrivilegeState root = new PrivilegeState(PrivilegeState.Backend.ROOT, PrivilegeState.Availability.READY, 0, "");
        PrivilegeState shell = new PrivilegeState(PrivilegeState.Backend.SHIZUKU, PrivilegeState.Availability.READY, 2000, "");
        CheckpointState state = new CheckpointState();
        rejects(() -> state.begin(shell, false, true, "create"));
        rejects(() -> state.begin(root, true, true, "create"));
        rejects(() -> state.begin(root, false, false, "create"));
        long token = state.begin(root, false, true, "create");
        rejects(() -> state.begin(root, false, true, "create"));
        check(state.isBusy() && !state.complete(token, root, true, saved, 0, 1));
        check(!state.prepared(token + 1, root, true, true));
        check(state.prepared(token, root, true, true));
        check(!state.prepared(token, root, true, true));
        state.expire();
        check(state.isBusy());
        check(state.complete(token, root, true, saved, 0, 1));
        check(state.report() == null && state.status() == CheckpointState.Status.EXPIRED && !state.isBusy());
        token = state.begin(root, false, true, "create");
        check(state.prepared(token, root, true, true));
        check(state.complete(token, root, true, saved, 1, 2));
        check(state.status() == CheckpointState.Status.FAILED);
        token = state.begin(root, false, true, "status");
        check(state.prepared(token, root, true, true));
        check(state.complete(token, root, true, saved, 0, 2));
        check(state.status() == CheckpointState.Status.FAILED);
        token = state.begin(root, false, true, "create");
        check(state.prepared(token, root, true, true));
        check(state.complete(token, root, true, saved, 0, 5));
        check(state.report() == saved && state.capturedAtMs() == 5);
        check(!state.failed(token, root, true));
        state.observeIdentity(shell);
        check(state.report() == null && state.status() == CheckpointState.Status.EXPIRED);
        token = state.begin(root, false, true, "create");
        check(!state.prepared(token, root, false, true));
        check(!state.isBusy() && state.status() == CheckpointState.Status.EXPIRED);
        if (args.length > 0) {
            for (String line : java.nio.file.Files.readAllLines(java.nio.file.Paths.get(args[0]), java.nio.charset.StandardCharsets.UTF_8)) {
                if (line.contains("\"operation\":null")) rejects(() -> CheckpointReport.parse(line));
                else {
                    CheckpointReport report = CheckpointReport.parse(line);
                    check(CheckpointReport.parse(report.toJson()).toJson().equals(report.toJson()));
                }
            }
        }
        System.out.println("PASS: " + assertions + " checkpoint App assertions");
    }
}
