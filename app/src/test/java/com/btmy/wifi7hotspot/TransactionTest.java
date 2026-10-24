package com.btmy.wifi7hotspot;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.List;

/** Host regression for the real transaction parser, command builder and request owner. */
public final class TransactionTest {
    private static int assertions;
    private static final String ID = "12345678-1234-5678-9abc-123456789abc";
    private static final String OTHER_ID = "12345678-1234-5678-9abc-123456789abd";
    private static final PrivilegeState ROOT = identity(PrivilegeState.Backend.ROOT, PrivilegeState.Availability.READY, 0);
    private static final TransactionRequest PREPARE = new TransactionRequest("prepare", "disabled", null);

    public static void main(String[] args) throws Exception {
        commands();
        protocol();
        uncertainWrites();
        actionOwnership();
        correlation();
        lifecycle();
        sharedFixtures(args[0]);
        System.out.println("PASS: " + assertions + " transaction App assertions");
    }

    private static void commands() {
        check(new TransactionRequest("prepare", null, null).command().equals("config-transaction prepare --auto-shutdown keep --json"), "default policy");
        for (String policy : new String[]{"keep", "enabled", "disabled"}) {
            check(new TransactionRequest("prepare", policy, null).command().equals("config-transaction prepare --auto-shutdown " + policy + " --json"), "fixed policy command");
        }
        check(new TransactionRequest("status", null, null).command().equals("config-transaction status --json"), "status has no ID");
        for (String operation : new String[]{"apply", "restore", "discard"}) {
            check(new TransactionRequest(operation, null, ID).command().equals("config-transaction " + operation + " --transaction-id " + ID + " --json"), "fixed identified command");
            rejects(() -> new TransactionRequest(operation, null, null), "missing required ID");
            rejects(() -> new TransactionRequest(operation, "keep", ID), "policy only on prepare");
        }
        for (String bad : new String[]{"", "Prepare", "status; reboot", "status\nreboot", "$(id)", "`id`", "--adb", null}) {
            rejects(() -> new TransactionRequest(bad, null, null), "operation injection");
        }
        for (String bad : new String[]{"disabled; reboot", "enabled --adb", "$(id)", "`id`", "KEEP", ""}) {
            rejects(() -> new TransactionRequest("prepare", bad, null), "policy injection");
        }
        for (String bad : new String[]{ID.toUpperCase(), ID + "; reboot", ID + "\n", "'" + ID + "'", "$(id)", ID.substring(1), ""}) {
            check(!TransactionRequest.validId(bad), "canonical ID required");
            rejects(() -> new TransactionRequest("restore", null, bad), "ID injection");
        }
        for (String operation : new String[]{"prepare", "status"}) {
            rejects(() -> new TransactionRequest(operation, null, ID), "unexpected ID");
        }
        rejects(() -> new TransactionRequest("status", "keep", null), "unexpected status policy");
        check(TransactionRequest.validId("00000000-0000-0000-0000-000000000000"), "ID is version independent");
    }

    private static void protocol() {
        String base = changed("prepare", "prepared", "prepared", "original", false);
        TransactionReport parsed = TransactionReport.parse(base);
        check(parsed.successful() && parsed.canApply() && parsed.canDiscard(), "prepared actions");
        for (String bad : new String[]{base + "{}", base + " log", base.replace("{", "{/*comment*/"), base.replace('"', '\''),
                base.replace("true", "True"), base.replace("schema_version\":1", "schema_version\":1.0"),
                base.replace("schema_version\":1", "schema_version\":1e0"), base.replace("schema_version\":1", "schema_version\":01"),
                base.replace("schema_version\":1", "schema_version\":2"), base.replace("executor_uid\":0", "executor_uid\":-1"),
                base.replace("executor_uid\":0", "executor_uid\":2147483648"), base.replace("executor_uid\":0", "executor_uid\":9999999999999999999999999"),
                base.replace("executor_uid\":0", "executor_uid\":null"), base.replace("executor_uid\":0", "executor_uid\":2000"),
                base.replace("\"operation\":\"prepare\"", "\"operation\":null"), base.replace("\"operation\"", "operation"),
                base.replace("{", "{\"schema_version\":1,"), base.replace("{", "{\"password\":\"secret\","),
                base.replace("}", ",}"), base.replace("\"idle_before\":true", "\"idle_before\":1"),
                base.replace("\"idle_before\":true", "\"idle_before\":null"), base.replace("\"phase\":\"prepared\"", "\"phase\":null"),
                base.replace("\"transaction_id\":\"" + ID + "\"", "\"transaction_id\":null"),
                base.replace("\"write_attempted\":false,", ""), base.replace("\"write_attempted\":false", "\"write_attempted\":0"),
                base.replace("\"write_attempted\":false", "\"write_attempted\":true"), base.replace("restore_supported\":true", "restore_supported\":false"),
                base.replace("activation_supported\":false", "activation_supported\":true"), base.replace("configuration_relation\":\"original", "configuration_relation\":\"both"),
                base.replace("idle_candidate\":false", "idle_candidate\":true"), base.replace(ID, ID.toUpperCase()),
                new String(new char[4097]).replace('\0', '{'), "\0" + base, "\f" + base, "\u000b" + base}) {
            rejects(() -> TransactionReport.parse(bad), "strict flat report");
        }
        rejects(() -> TransactionReport.parse(null), "null output");
        check(TransactionReport.parse(" \n\t" + base + "\r\n").toJson().equals(parsed.toJson()), "JSON whitespace accepted");
        for (String operation : new String[]{"prepare", "status", "apply", "restore", "discard"}) {
            String denied = empty(operation, "root_required", false).replace("executor_uid\":0", "executor_uid\":2000");
            TransactionReport report = TransactionReport.parse(denied);
            check(!report.successful() && !report.hasRecord(), "nonroot denied without evidence");
            rejects(() -> TransactionReport.parse(denied.replace("executor_uid\":2000", "executor_uid\":0")), "root gate contradiction");
        }
        rejects(() -> TransactionReport.parse(changed("apply", "applied", "applied", "candidate", false)), "success needs actual write");
        rejects(() -> TransactionReport.parse(changed("restore", "restored", "restored", "candidate", true)), "restore needs original readback");
        rejects(() -> TransactionReport.parse(empty("apply", "absent", false)), "absence only succeeds for status");
        rejects(() -> TransactionReport.parse(changed("status", "observed", "unchanged", "other", false)), "changed flags cannot be unchanged phase");
        rejects(() -> TransactionReport.parse(same("status", "observed", "applied", "both")), "same flags cannot own applied state");
        errorSemantics();
    }

    private static void errorSemantics() {
        for (String bad : new String[]{empty("status", "id_mismatch", false), empty("prepare", "id_mismatch", false),
                changed("apply", "write_rejected", "apply_intent", "original", false),
                changed("apply", "write_rejected", "prepared", "original", true),
                changed("restore", "write_rejected", "restore_intent", "original", true),
                changed("status", "invalid_phase", "prepared", "original", false),
                changed("apply", "invalid_phase", "prepared", "original", false),
                changed("restore", "invalid_phase", "applied", "candidate", false),
                changed("apply", "unconfirmed", "applied", "candidate", true),
                changed("status", "unconfirmed", "apply_intent", "candidate", false),
                empty("status", "conflict", false), changed("apply", "invalid_request", "prepared", "original", false)}) {
            rejects(() -> TransactionReport.parse(bad), "error outcome must match operation and durable phase");
        }
        check(!TransactionReport.parse(empty("prepare", "conflict", false)).successful(), "preparation live reread may conflict");
    }

    private static void uncertainWrites() {
        for (String operation : new String[]{"apply", "restore"}) {
            for (String status : new String[]{"io_error", "invalid_response"}) {
                TransactionReport report = TransactionReport.parse(empty(operation, status, null));
                check(report.writeAttempted == null && !report.successful(), "unknown write remains nullable");
                check(TransactionReport.parse(report.toJson()).writeAttempted == null, "null survives clipboard roundtrip");
                noActions(report, "unknown transport result cannot authorize actions");
                TransactionState state = completed(new TransactionRequest(operation, null, ID), report, 1);
                check(state.status() == TransactionState.Status.READY && state.report() == report, "uncertain outcome retained for explanation");
                rejects(() -> TransactionReport.parse(changed(operation, status, "apply_intent", "unknown", null)), "unknown write requires empty metadata");
            }
            for (String status : new String[]{"conflict", "unsafe_storage", "invalid_journal", "io_error"}) {
                TransactionReport report = TransactionReport.parse(empty(operation, status, true));
                check(Boolean.TRUE.equals(report.writeAttempted) && !report.successful(), "postsetter persistence failure preserves attempted flag");
                noActions(report, "postsetter persistence failure needs fresh status");
            }
        }
        for (String operation : new String[]{"prepare", "status", "discard"}) {
            rejects(() -> TransactionReport.parse(empty(operation, "io_error", null)), "nonwriter cannot have unknown setter attempt");
            rejects(() -> TransactionReport.parse(empty(operation, "io_error", true)), "nonwriter cannot attempt setter");
        }
        for (String status : new String[]{"absent", "unavailable", "conflict", "unconfirmed", "id_mismatch"}) {
            rejects(() -> TransactionReport.parse(empty("apply", status, null)), "nullable write only for synthetic transport errors");
        }
    }

    private static void actionOwnership() {
        for (String phase : new String[]{"prepared", "apply_intent", "applied", "restore_intent", "restored"}) {
            for (String relation : new String[]{"original", "candidate", "other"}) {
                TransactionReport report = TransactionReport.parse(changed("status", "observed", phase, relation, false));
                check(report.canApply() == (phase.equals("prepared") && relation.equals("original")), "apply only prepared original");
                check(report.canRestore() == (!phase.equals("prepared") && (relation.equals("original") || phase.equals("applied") && relation.equals("candidate"))), "restore needs proven ownership or no-write original");
                check(report.canDiscard() == relation.equals("original"), "discard preserves nonoriginal recovery material");
            }
            rejects(() -> TransactionReport.parse(changed("status", "observed", phase, "unknown", false)), "observation requires accepted current read");
            noActions(TransactionReport.parse(changed("status", "unavailable", phase, "unknown", false)), "unknown live state cannot authorize mutation");
        }
        for (String relation : new String[]{"both", "other"}) {
            TransactionReport report = TransactionReport.parse(same("status", "observed", "unchanged", relation));
            check(report.canRestore() == relation.equals("both"), "externally changed unchanged journal cannot restore");
            check(report.canDiscard() == relation.equals("both"), "externally changed unchanged journal cannot discard");
            check(!report.canApply(), "unchanged phase cannot reapply");
        }
        noActions(TransactionReport.parse(same("status", "unavailable", "unchanged", "unknown")), "unchanged journal with unavailable live read stays locked");
        for (String phase : new String[]{"apply_intent", "restore_intent"}) {
            noActions(TransactionReport.parse(changed("status", "observed", phase, "candidate", false)), "observed intent is not ownership");
        }
        TransactionReport discarded = TransactionReport.parse(changed("discard", "discarded", "restored", "original", false));
        check(!discarded.hasRecord(), "discard retains correlation without adopting journal");
        noActions(discarded, "discarded result has no actionable record");
        noActions(TransactionReport.parse(changed("restore", "unconfirmed", "restored", "candidate", false)), "external change after restore grants no renewed write ownership");
    }

    private static void correlation() {
        TransactionReport prepared = TransactionReport.parse(changed("prepare", "prepared", "prepared", "original", false));
        TransactionReport kept = TransactionReport.parse(same("prepare", "prepared", "prepared", "both"));
        check(prepared.matches(PREPARE), "requested disabled target matches");
        check(!prepared.matches(new TransactionRequest("prepare", "enabled", null)), "wrong target rejected");
        check(!prepared.matches(new TransactionRequest("prepare", "keep", null)), "keep cannot accept changed target");
        check(kept.matches(new TransactionRequest("prepare", "keep", null)), "keep exact flags accepted");
        check(!kept.matches(new TransactionRequest("prepare", "disabled", null)), "requested disabled cannot accept true target");
        check(!prepared.matches(new TransactionRequest("status", null, null)), "operation correlated");
        TransactionReport applied = TransactionReport.parse(changed("apply", "applied", "applied", "candidate", true));
        check(applied.matches(new TransactionRequest("apply", null, ID)), "exact ID accepted");
        check(!applied.matches(new TransactionRequest("apply", null, OTHER_ID)), "different ID rejected");
        check(TransactionReport.parse(empty("apply", "id_mismatch", false)).matches(new TransactionRequest("apply", null, OTHER_ID)), "ID mismatch does not disclose/adopt current ID");
        for (TransactionRequest request : new TransactionRequest[]{new TransactionRequest("status", null, null), new TransactionRequest("prepare", "enabled", null), new TransactionRequest("prepare", "keep", null)}) {
            check(completed(request, prepared, 0).status() == TransactionState.Status.FAILED, "owner rejects unrelated operation or policy");
        }
        check(completed(new TransactionRequest("apply", null, OTHER_ID), applied, 0).status() == TransactionState.Status.FAILED, "owner rejects unrelated ID");
        for (int exit : new int[]{-1, 1, 2, 124}) check(completed(PREPARE, prepared, exit).status() == TransactionState.Status.FAILED, "success requires exit zero");
        TransactionReport failed = TransactionReport.parse(empty("prepare", "io_error", false));
        for (int exit : new int[]{-1, 0, 2, 124}) check(completed(PREPARE, failed, exit).status() == TransactionState.Status.FAILED, "failure requires exit one");
        check(completed(PREPARE, failed, 1).report() == failed, "trusted failure remains explainable");
    }

    private static void lifecycle() {
        TransactionState state = new TransactionState();
        TransactionReport prepared = TransactionReport.parse(changed("prepare", "prepared", "prepared", "original", false));
        for (PrivilegeState privilege : new PrivilegeState[]{null, identity(PrivilegeState.Backend.SHIZUKU, PrivilegeState.Availability.READY, 2000), identity(PrivilegeState.Backend.ROOT, PrivilegeState.Availability.CHECKING, 0), identity(PrivilegeState.Backend.ROOT, PrivilegeState.Availability.DENIED, -1)}) {
            check(!TransactionState.authorized(privilege), "verified UID0 required");
            rejects(() -> state.begin(privilege, false, true, PREPARE), "unverified identity cannot begin");
        }
        check(TransactionState.authorized(ROOT), "verified local root accepted");
        check(TransactionState.authorized(identity(PrivilegeState.Backend.SHIZUKU, PrivilegeState.Availability.READY, 0)), "actual UID0 determines privilege");
        rejects(() -> state.begin(ROOT, true, true, PREPARE), "other operation excludes transaction");
        rejects(() -> state.begin(ROOT, false, false, PREPARE), "background cannot begin");
        rejects(() -> state.begin(ROOT, false, true, null), "request required");
        long token = state.begin(ROOT, false, true, PREPARE);
        check(state.isBusy() && state.status() == TransactionState.Status.PREPARING, "deployment owns request");
        rejects(() -> state.begin(ROOT, false, true, PREPARE), "duplicate request excluded");
        check(!state.complete(token, ROOT, true, prepared, 0, 1), "cannot complete before dispatch");
        check(!state.prepared(token + 1, ROOT, true, true) && !state.failed(token + 1, ROOT, true), "stale token cannot alter owner");
        check(state.prepared(token, ROOT, true, true) && state.status() == TransactionState.Status.READING, "dispatch once");
        check(!state.prepared(token, ROOT, true, true), "duplicate deployment callback cannot dispatch twice");
        state.expire();
        check(state.isBusy() && state.owns(token), "background expiration preserves process lock");
        check(state.complete(token, ROOT, true, prepared, 0, 20), "late callback releases expired owner");
        check(!state.isBusy() && state.status() == TransactionState.Status.EXPIRED && state.report() == null, "expired result never becomes evidence");
        check(!state.complete(token, ROOT, true, prepared, 0, 20), "duplicate completion ignored");
        token = state.begin(ROOT, false, true, PREPARE);
        check(!state.prepared(token, ROOT, false, true) && state.status() == TransactionState.Status.EXPIRED, "background during deployment prevents dispatch");
        token = state.begin(ROOT, false, true, PREPARE);
        check(!state.prepared(token, ROOT, true, false) && state.status() == TransactionState.Status.FAILED, "asset deployment failure prevents dispatch");
        token = state.begin(ROOT, false, true, PREPARE);
        check(state.prepared(token, ROOT, true, true), "new request after failure");
        PrivilegeState renewed = identity(PrivilegeState.Backend.ROOT, PrivilegeState.Availability.READY, 0);
        check(state.complete(token, renewed, true, prepared, 0, 30), "changed identity callback completes owner");
        check(state.status() == TransactionState.Status.EXPIRED && state.report() == null, "same UID is not same identity snapshot");
        token = state.begin(ROOT, false, true, PREPARE);
        state.observeIdentity(renewed);
        state.observeIdentity(ROOT);
        check(!state.prepared(token, ROOT, true, true), "identity switch away and back cannot revive ownership");
        TransactionState observed = completed(PREPARE, prepared, 0);
        check(observed.report() == prepared && observed.capturedAtMs() == 42, "accepted timestamp and evidence");
        observed.observeIdentity(ROOT);
        check(observed.report() == prepared, "same identity does not expire evidence");
        observed.observeIdentity(renewed);
        check(observed.status() == TransactionState.Status.EXPIRED && observed.report() == null && observed.capturedAtMs() == 0, "identity refresh clears evidence");
        token = state.begin(ROOT, false, true, PREPARE);
        check(state.prepared(token, ROOT, true, true), "dispatch before error");
        check(state.failed(token, ROOT, false) && state.status() == TransactionState.Status.EXPIRED, "background failure releases lock");
        check(!state.isBusy(), "failed request released");
        token = state.begin(ROOT, false, true, PREPARE);
        check(state.prepared(token, ROOT, true, true), "dispatch before invalid output");
        check(state.complete(token, ROOT, true, null, 0, 50) && state.status() == TransactionState.Status.FAILED, "missing report rejected");
    }

    private static void sharedFixtures(String path) throws Exception {
        List<String> lines = Files.readAllLines(Paths.get(path), StandardCharsets.UTF_8);
        check(lines.size() >= 43, "shared fixture corpus includes all 43 original cases");
        for (String line : lines) {
            if (line.contains("\"operation\":null")) {
                rejects(() -> TransactionReport.parse(line), "malformed bridge request cannot correlate to App operation");
                continue;
            }
            TransactionReport report = TransactionReport.parse(line);
            check(TransactionReport.parse(report.toJson()).toJson().equals(report.toJson()), "shared fixture roundtrip");
            String policy = !report.operation.equals("prepare") ? null : report.idleCandidate == null || report.idleCandidate.equals(report.idleBefore) ? "keep" : report.idleCandidate ? "enabled" : "disabled";
            String id = report.operation.equals("prepare") || report.operation.equals("status") ? null : ID;
            TransactionRequest request = new TransactionRequest(report.operation, policy, id);
            check(report.matches(request), "shared fixture correlates");
            check(completed(request, report, report.successful() ? 0 : 1).report() == report, "shared fixture accepted with matching exit");
            if (!report.successful()) noActions(report, "failure fixture cannot enable mutation");
        }
    }

    private static TransactionState completed(TransactionRequest request, TransactionReport report, int exit) {
        TransactionState state = new TransactionState();
        long token = state.begin(ROOT, false, true, request);
        check(state.prepared(token, ROOT, true, true), "test dispatch prepared");
        check(state.complete(token, ROOT, true, report, exit, 42), "test completion owned");
        return state;
    }
    private static String changed(String operation, String status, String phase, String relation, Boolean write) {
        return report(operation, status, phase, relation, write, true, false);
    }
    private static String same(String operation, String status, String phase, String relation) {
        return report(operation, status, phase, relation, false, true, true);
    }
    private static String empty(String operation, String status, Boolean write) {
        return report(operation, status, null, "unknown", write, null, null);
    }
    private static String report(String operation, String status, String phase, String relation, Boolean write, Boolean before, Boolean candidate) {
        return "{\"schema_version\":1,\"operation\":\"" + operation + "\",\"executor_uid\":0,\"status\":\"" + status
                + "\",\"transaction_id\":" + (phase == null ? "null" : "\"" + ID + "\"") + ",\"phase\":" + (phase == null ? "null" : "\"" + phase + "\"")
                + ",\"configuration_relation\":\"" + relation + "\",\"write_attempted\":" + write + ",\"idle_before\":" + before
                + ",\"idle_candidate\":" + candidate + ",\"restore_supported\":true,\"activation_supported\":false}";
    }
    private static PrivilegeState identity(PrivilegeState.Backend backend, PrivilegeState.Availability availability, int uid) {
        return new PrivilegeState(backend, availability, uid, "");
    }
    private static void noActions(TransactionReport report, String message) {
        check(!report.canApply() && !report.canRestore() && !report.canDiscard(), message);
    }
    private static void check(boolean condition, String message) {
        assertions++;
        if (!condition) throw new AssertionError(message);
    }
    private static void rejects(Runnable action, String message) {
        assertions++;
        try { action.run(); }
        catch (IllegalArgumentException | IllegalStateException expected) { return; }
        throw new AssertionError("Accepted invalid input/state: " + message);
    }
}
