package com.btmy.wifi7hotspot;

import java.util.HashMap;
import java.util.Map;

/** Host-only protocol and lifecycle tests; performs no device or setting operations. */
public final class IdleTimeoutTest {
    private static int checks;
    public static void main(String[] args) {
        savedAndRuntimeAreIndependent();
        validateTypesAndStates();
        validateFailedWrites();
        permissionAndDraft();
        submissionAndRecreation();
        identityAndStaleCallbacks();
        errorsAndReadback();
        durationRequests();
        durationLifecycle();
        System.out.println("PASS: " + checks + " idle-timeout assertions");
    }
    private static Map<String, Object> base(Boolean requested, String write, String readback, String error) {
        Map<String, Object> values = new HashMap<>();
        values.put("schema_version", 2);
        values.put("requested_timeout_ms", null);
        values.put("operation", requested == null ? "status" : "set");
        values.put("executor_uid", 0);
        values.put("requested_enabled", requested);
        values.put("write_state", write);
        values.put("readback_state", readback);
        values.put("saved_enabled", null);
        values.put("saved_timeout_ms", null);
        values.put("error", error);
        Map<String, Object> runtime = new HashMap<>();
        runtime.put("state", "unknown");
        runtime.put("enabled", null);
        runtime.put("timeout_ms", null);
        runtime.put("source", "none");
        values.put("runtime", runtime);
        return values;
    }
    private static Map<String, Object> observed(Boolean requested, boolean saved, long timeout) {
        Map<String, Object> values = base(requested, requested == null ? "not_requested" : "accepted",
                requested == null ? "observed" : requested == saved ? "matched" : "mismatch", "none");
        values.put("saved_enabled", saved);
        values.put("saved_timeout_ms", timeout);
        return values;
    }
    @SuppressWarnings("unchecked")
    private static Map<String, Object> runtime(Map<String, Object> values) {
        return (Map<String, Object>) values.get("runtime");
    }
    private static IdleTimeoutReport report(Map<String, Object> values) { return IdleTimeoutReport.fromValues(values); }
    private static void savedAndRuntimeAreIndependent() {
        for (long timeout : new long[]{-1, 0, 600000, 2147483647L, Long.MAX_VALUE}) {
            for (boolean enabled : new boolean[]{false, true}) {
                IdleTimeoutReport r = report(observed(null, enabled, timeout));
                check(r.savedEnabled == enabled && r.savedTimeoutMs == timeout, "saved flag and signed long preserved");
                check(r.runtimeEnabled == null && r.runtimeTimeoutMs == null, "unknown runtime never falls back to saved config");
                check(r.isSuccess() && r.matchesRequest(null, 0, 0), "status success independent of runtime availability");
            }
        }
        Map<String, Object> active = observed(true, true, -1);
        runtime(active).put("state", "observed");
        runtime(active).put("enabled", false);
        runtime(active).put("source", "active_softap_manager");
        IdleTimeoutReport r = report(active);
        check(r.savedEnabled && !r.runtimeEnabled && r.runtimeTimeoutMs == null, "accepted saved value is not active adoption");
        for (long timeout : new long[]{0, 2147483647L, Long.MAX_VALUE}) {
            runtime(active).put("timeout_ms", timeout);
            check(report(active).runtimeTimeoutMs == timeout, "runtime timeout retains full 64 bits");
        }
        Map<String, Object> absent = observed(null, false, 0);
        runtime(absent).put("state", "no_active");
        check(report(absent).runtimeEnabled == null, "no active hotspot does not mean policy disabled");
    }
    private static void validateTypesAndStates() {
        Map<String, Object> valid = observed(null, false, -1);
        for (String key : valid.keySet()) {
            Map<String, Object> missing = new HashMap<>(valid); missing.remove(key); invalid(missing);
        }
        for (String key : runtime(valid).keySet()) {
            Map<String, Object> missing = observed(null, false, -1); runtime(missing).remove(key); invalid(missing);
        }
        for (String key : new String[]{"schema_version", "executor_uid", "saved_timeout_ms"}) {
            for (Object wrong : new Object[]{"0", false, 0.0}) {
                Map<String, Object> values = observed(null, false, -1); values.put(key, wrong); invalid(values);
            }
        }
        for (Object wrong : new Object[]{"false", 0, 1, "true"}) {
            Map<String, Object> values = observed(null, false, -1); values.put("saved_enabled", wrong); invalid(values);
            values = observed(true, true, 0); values.put("requested_enabled", wrong); invalid(values);
        }
        for (String key : new String[]{"operation", "write_state", "readback_state", "error"}) {
            Map<String, Object> values = observed(null, false, -1); values.put(key, "unknown_new_value"); invalid(values);
        }
        for (Object uid : new Object[]{null, 10000, -1, Long.MAX_VALUE}) {
            Map<String, Object> values = observed(null, false, -1); values.put("executor_uid", uid); invalid(values);
        }
        for (String key : new String[]{"saved_enabled", "saved_timeout_ms"}) {
            Map<String, Object> values = observed(null, false, -1); values.put(key, null); invalid(values);
        }
        Map<String, Object> values = observed(null, false, -2); invalid(values);
        values = observed(null, false, -1); values.put("schema_version", 3); invalid(values);
        values = observed(null, false, -1); runtime(values).put("enabled", false); invalid(values);
        values = observed(null, false, -1); runtime(values).put("timeout_ms", 0); invalid(values);
        values = observed(null, false, -1); runtime(values).put("state", "observed"); invalid(values);
        values = observed(null, false, -1); runtime(values).put("source", "active_softap_manager"); invalid(values);
        values = observed(null, false, -1); runtime(values).put("state", "observed");
        runtime(values).put("enabled", true); runtime(values).put("source", "active_softap_manager");
        runtime(values).put("timeout_ms", -1); invalid(values);
        runtime(values).put("timeout_ms", "2147483647"); invalid(values);
        runtime(values).put("timeout_ms", null); runtime(values).put("enabled", "false"); invalid(values);
    }
    private static void validateFailedWrites() {
        String[] errors = {"unsupported", "permission_denied", "service_unavailable", "remote_error", "invalid_response"};
        for (String error : errors) {
            for (String write : new String[]{"not_attempted", "accepted"}) {
                IdleTimeoutReport r = report(base(false, write, "unavailable", error));
                check(!r.isSuccess() && r.matchesRequest(false, 0, 1), "failed read retains distinct write acceptance: " + write);
            }
            for (String write : new String[]{"not_attempted", "unconfirmed"}) {
                check(!report(base(true, write, "not_read", error)).isSuccess(), "error with no read is not success");
            }
            check(!report(base(null, "not_requested", "unavailable", error)).isSuccess(), "status error stays unknown");
            invalid(base(false, "rejected", "not_read", error));
            invalid(base(null, "not_requested", "not_read", error));
        }
        IdleTimeoutReport rejected = report(base(false, "rejected", "not_read", "none"));
        check(!rejected.isSuccess() && rejected.matchesRequest(false, 0, 2), "Boolean.FALSE rejection with error none is legal");
        check(!report(base(false, "not_attempted", "not_read", "invalid_request")).isSuccess(), "invalid set not attempted");
        check(!report(base(null, "not_requested", "not_read", "invalid_request")).isSuccess(), "invalid status not read");
        invalid(base(false, "accepted", "unavailable", "invalid_request"));
        invalid(base(false, "not_attempted", "unavailable", "invalid_request"));
        invalid(base(false, "unconfirmed", "not_read", "invalid_request"));
        invalid(base(false, "accepted", "unavailable", "none"));
        invalid(base(false, "not_attempted", "unavailable", "none"));
        invalid(base(false, "rejected", "unavailable", "none"));
        invalid(base(false, "accepted", "not_read", "remote_error"));
        Map<String, Object> mismatch = observed(true, false, 600000);
        check(!report(mismatch).isSuccess(), "explicit mismatch is not success");
        mismatch.put("readback_state", "matched"); invalid(mismatch);
        mismatch.put("saved_enabled", true); mismatch.put("readback_state", "mismatch"); invalid(mismatch);
        IdleTimeoutReport r = report(observed(false, false, 0));
        check(!r.matchesRequest(true, 0, 0), "wrong requested flag rejected");
        check(!r.matchesRequest(false, 2000, 0), "wrong execution identity rejected");
        check(!r.matchesRequest(false, 0, 1), "successful response with nonzero exit rejected");
        check(!rejected.matchesRequest(false, 0, 0), "failure response with zero exit rejected");
        Map<String, Object> unavailable = base(true, "not_attempted", "not_read", "permission_denied");
        unavailable.put("executor_uid", null);
        check(report(unavailable).matchesRequest(true, 0, 1), "pre-identity error has explicit null UID");
    }
    private static PrivilegeState root() {
        return new PrivilegeState(PrivilegeState.Backend.ROOT, PrivilegeState.Availability.READY, 0, "");
    }
    private static void permissionAndDraft() {
        check(!IdleTimeoutState.authorized(null), "no identity denied");
        for (PrivilegeState.Availability availability : PrivilegeState.Availability.values()) {
            if (availability == PrivilegeState.Availability.READY) continue;
            PrivilegeState identity = new PrivilegeState(PrivilegeState.Backend.ROOT, availability, -1, "");
            check(!IdleTimeoutState.authorized(identity), "nonready identity denied " + availability);
            denied(new IdleTimeoutState(), identity, false);
        }
        PrivilegeState root = root();
        check(IdleTimeoutState.authorized(root), "root allowed");
        check(IdleTimeoutState.authorized(new PrivilegeState(PrivilegeState.Backend.SHIZUKU, PrivilegeState.Availability.READY, 0, "")), "Shizuku root allowed");
        PrivilegeState shell = new PrivilegeState(PrivilegeState.Backend.SHIZUKU, PrivilegeState.Availability.READY, 2000, "");
        check(IdleTimeoutState.authorized(shell), "Shizuku shell allowed");
        IdleTimeoutState s = new IdleTimeoutState();
        s.observeIdentity(root);
        check(s.draft() == null && s.snapshot() == null && !s.isBusy(), "initial draft unknown, not false");
        s.selectDraft(false);
        check(Boolean.FALSE.equals(s.draft()) && !s.isBusy() && s.lastReport() == null, "toggle edits draft without a command");
        denied(s, root, true);
        long request = s.begin(root, false, null, 0);
        s.selectDraft(true);
        check(Boolean.FALSE.equals(s.draft()), "busy draft cannot be changed");
        s.prepared(request, root, true, 1);
        s.complete(request, root, report(observed(null, true, 0)), 0, 2);
        check(Boolean.FALSE.equals(s.draft()) && s.snapshot().savedEnabled, "reading preserves explicitly edited draft");
        s.observeIdentity(shell);
        check(s.draft() == null && s.snapshot() == null, "new channel clears draft and snapshot");
        request = s.begin(shell, false, null, 10); s.prepared(request, shell, true, 11);
        Map<String, Object> shellValues = observed(null, false, 0); shellValues.put("executor_uid", 2000);
        s.complete(request, shell, report(shellValues), 0, 12);
        check(Boolean.FALSE.equals(s.draft()), "verified false initializes draft with known false");
    }
    private static void submissionAndRecreation() {
        PrivilegeState identity = root();
        IdleTimeoutState first = new IdleTimeoutState();
        IdleTimeoutState recreated = first;
        long request = first.begin(identity, false, true, 1000);
        check(!first.complete(request, identity, report(observed(true, true, 0)), 0, 1100), "asset completion is not a setting result");
        check(first.isBusy(), "premature result cannot release shared lock");
        first.expireSnapshots();
        check(recreated.isBusy(), "recreated Activity sees busy ownership");
        denied(recreated, identity, false);
        check(first.prepared(request, identity, true, 2000), "explicit save continues after backgrounding");
        check(!first.prepared(request, identity, true, 2200), "duplicate asset callback cannot resubmit");
        first.complete(request, identity, report(observed(true, true, 2147483647L)), 0, 4000);
        check(!recreated.isBusy() && recreated.lastReport().isSuccess(), "destroyed owner retains shared request fact");
        check(recreated.snapshot() == null, "background completion cannot revive current observation");
        check(first.elapsedSeconds(50000) == 3, "finished duration no longer increases");
        check(!first.complete(request, identity, report(observed(true, true, 0)), 0, 5000), "duplicate terminal completion ignored");
        request = first.begin(identity, false, null, 6000);
        first.expireSnapshots();
        check(!first.prepared(request, identity, true, 7000), "backgrounded unsubmitted read cancelled");
        check(!first.isBusy() && first.result() == IdleTimeoutState.Result.EXPIRED, "expired read releases lock");
        request = first.begin(identity, false, null, 8000); first.prepared(request, identity, true, 8100);
        first.expireSnapshots(); first.complete(request, identity, report(observed(null, false, -1)), 0, 8500);
        check(first.snapshot() == null && first.lastReport() != null, "submitted background read retains only request fact");
        request = first.begin(identity, false, false, 9000);
        check(!first.prepared(request, identity, false, 9100), "failed preparation does not submit setting");
        check(first.result() == IdleTimeoutState.Result.PREPARATION_FAILED && !first.isBusy(), "preparation error distinct from possible writes");
    }
    private static void identityAndStaleCallbacks() {
        PrivilegeState first = root(), second = root();
        IdleTimeoutState state = new IdleTimeoutState();
        long old = state.begin(first, false, false, 0); state.prepared(old, first, true, 1);
        state.observeIdentity(second);
        check(state.isBusy() && state.snapshot() == null && state.draft() == null, "identity loss expires evidence without releasing pending lock");
        state.observeIdentity(first);
        state.complete(old, first, report(observed(false, false, 0)), 0, 2);
        check(state.result() == IdleTimeoutState.Result.UNCONFIRMED, "returning to old identity cannot revive invalidated success");
        long newer = state.begin(second, false, false, 3);
        check(!state.complete(old, first, report(observed(false, false, 0)), 0, 4) && state.isBusy(), "old completion cannot release newer lock");
        check(!state.prepared(old, first, true, 4), "old asset callback ignored");
        state.observeIdentity(first);
        check(!state.prepared(newer, first, true, 5), "changed identity prevents prepared write");
        check(state.result() == IdleTimeoutState.Result.PREPARATION_FAILED, "identity change before write is not uncertain write");
    }
    private static void errorsAndReadback() {
        PrivilegeState identity = root();
        IdleTimeoutState state = new IdleTimeoutState();
        for (String write : new String[]{"not_attempted", "accepted"}) {
            long request = state.begin(identity, false, false, 0); state.prepared(request, identity, true, 1);
            state.complete(request, identity, report(base(false, write, "unavailable", "remote_error")), 2, 2);
            check(state.result() == IdleTimeoutState.Result.REPORT && write.equals(state.lastReport().writeState),
                    "nonzero structured error retains known write state: " + write);
        }
        long request = state.begin(identity, false, false, 3); state.prepared(request, identity, true, 4);
        state.complete(request, identity, report(observed(false, true, 0)), 1, 5);
        check(state.result() == IdleTimeoutState.Result.REPORT && "mismatch".equals(state.lastReport().readbackState), "readback mismatch retained with observed saved setting");
        request = state.begin(identity, false, false, 6); state.prepared(request, identity, true, 7);
        state.complete(request, identity, null, 0, 8);
        check(state.result() == IdleTimeoutState.Result.UNCONFIRMED && state.snapshot() == null, "malformed zero exit is not a saved setting");
        request = state.begin(identity, false, null, 9); state.prepared(request, identity, true, 10); state.failed(request, identity, 11);
        check(state.result() == IdleTimeoutState.Result.QUERY_FAILED, "failed status cannot imply setting disabled");
        request = state.begin(identity, false, true, 12); state.failed(request, identity, 13);
        check(state.result() == IdleTimeoutState.Result.PREPARATION_FAILED, "asset transport error is known unsubmitted");
        request = state.begin(identity, false, true, 14); state.prepared(request, identity, true, 15); state.failed(request, identity, 16);
        check(state.result() == IdleTimeoutState.Result.UNCONFIRMED, "submitted transport error might have written");
    }
    private static void durationRequests() {
        check(IdleTimeoutDuration.validRequest(null), "omitted duration is a valid preserve request");
        for (long value : new long[]{-1, 60000, 60001, 600000, 86400000}) {
            check(IdleTimeoutDuration.validRequest(value), "product duration boundary accepted " + value);
            Map<String, Object> values = observed(true, true, value);
            values.put("requested_timeout_ms", value);
            IdleTimeoutReport r = report(values);
            check(r.isSuccess() && r.matchesRequest(true, value, 0, 0), "explicit flag and duration echo match");
            check(!r.matchesRequest(true, null, 0, 0), "duration response cannot satisfy a preserve request");
        }
        for (long value : new long[]{Long.MIN_VALUE, -2, 0, 1, 59999, 86400001, Integer.MAX_VALUE, Long.MAX_VALUE}) {
            check(!IdleTimeoutDuration.validRequest(value), "product write range rejects " + value);
            Map<String, Object> values = observed(true, true, 60000); values.put("requested_timeout_ms", value); invalid(values);
        }
        for (Object value : new Object[]{"60000", true, false, 60000.0, "-1"}) {
            Map<String, Object> values = observed(true, true, 60000); values.put("requested_timeout_ms", value); invalid(values);
        }
        Map<String, Object> values = observed(true, true, 600000); values.put("requested_timeout_ms", 60000L);
        invalid(values);
        values.put("readback_state", "mismatch");
        check(!report(values).isSuccess(), "duration-only mismatch is a valid failed readback");
        values.put("saved_timeout_ms", 60000L); values.put("saved_enabled", false);
        check(!report(values).isSuccess(), "flag-only mismatch is still failure with matching duration");
        values.put("saved_enabled", true); invalid(values);
        values = observed(null, false, 60000); values.put("requested_timeout_ms", 60000L); invalid(values);
        values = observed(true, true, 0); values.put("requested_timeout_ms", -1L); values.put("readback_state", "mismatch");
        check(!report(values).isSuccess(), "system normalizing default to zero is mismatch, never a guessed default");
        values = observed(null, false, Long.MAX_VALUE);
        values.put("schema_version", 1); values.remove("requested_timeout_ms");
        check(report(values).schemaVersion == 1 && report(values).savedTimeoutMs == Long.MAX_VALUE, "legacy status keeps historical duration");
        values = observed(true, true, 60000); values.put("schema_version", 1); values.remove("requested_timeout_ms");
        IdleTimeoutReport legacy = report(values);
        check(legacy.matchesRequest(true, null, 0, 0), "legacy flag-only set accepted");
        check(!legacy.matchesRequest(true, 60000L, 0, 0), "legacy response cannot acknowledge explicit duration");
        values.put("requested_timeout_ms", null); invalid(values);
        check(!IdleTimeoutDuration.arguments(false, null).contains("--timeout-ms"), "preserve actually omits CLI option");
        check(IdleTimeoutDuration.arguments(true, -1L).contains("--timeout-ms -1"), "system default is explicit negative sentinel");
        check(IdleTimeoutDuration.arguments(false, 60000L).equals("idle-timeout set --enabled false --timeout-ms 60000 --json"), "duration and disabled flag can be requested together");
        try { IdleTimeoutDuration.arguments(null, -1L); throw new AssertionError("status accepted duration"); }
        catch (IllegalArgumentException expected) { checks++; }
    }
    private static void durationLifecycle() {
        PrivilegeState identity = root();
        IdleTimeoutState state = new IdleTimeoutState();
        state.observeIdentity(identity);
        check(state.durationDraft() == IdleTimeoutDuration.Draft.KEEP, "initial duration has no write intent");
        long request = state.begin(identity, false, null, null, 0); state.prepared(request, identity, true, 1);
        state.complete(request, identity, report(observed(null, true, 600000)), 0, 2);
        check(state.durationDraft() == IdleTimeoutDuration.Draft.KEEP, "reading 10min does not create duration write intent");
        state.selectDuration(IdleTimeoutDuration.Draft.ONE_MINUTE); state.selectDraft(false);
        IdleTimeoutState recreated = state;
        state.expireSnapshots(); state.observeIdentity(identity);
        check(recreated.durationDraft() == IdleTimeoutDuration.Draft.ONE_MINUTE && Boolean.FALSE.equals(recreated.draft()),
                "language recreation preserves both drafts while expiring observations");
        check(state.snapshot() == null && !state.isBusy(), "draft changes and recreation do not start a command");
        request = state.begin(identity, false, false, 60000L, 3);
        state.selectDuration(IdleTimeoutDuration.Draft.KEEP);
        check(state.durationDraft() == IdleTimeoutDuration.Draft.ONE_MINUTE && state.requestedTimeout() == 60000L,
                "pending request binds duration and blocks draft edit");
        state.prepared(request, identity, true, 4);
        Map<String, Object> values = observed(false, false, 600000); values.put("requested_timeout_ms", 600000L);
        state.complete(request, identity, report(values), 0, 5);
        check(state.result() == IdleTimeoutState.Result.UNCONFIRMED, "wrong echoed duration cannot become success");
        request = state.begin(identity, false, false, 60000L, 6); state.prepared(request, identity, true, 7);
        values = observed(false, false, 600000); values.put("requested_timeout_ms", 60000L); values.put("readback_state", "mismatch");
        state.complete(request, identity, report(values), 1, 8);
        check(state.result() == IdleTimeoutState.Result.REPORT && "mismatch".equals(state.lastReport().readbackState),
                "same flag with different duration displays known mismatch");
        request = state.begin(identity, false, false, 60000L, 9); state.prepared(request, identity, true, 10);
        values = observed(false, false, 60000); values.put("schema_version", 1); values.remove("requested_timeout_ms");
        state.complete(request, identity, report(values), 0, 11);
        check(state.result() == IdleTimeoutState.Result.UNCONFIRMED, "schema1 cannot confirm duration even when saved value happens to match");
        state.selectDuration(IdleTimeoutDuration.Draft.KEEP);
        check(state.durationDraft().timeoutMs == null, "user can return to preserve instead of implicit duration writes");
        state.selectDuration(IdleTimeoutDuration.Draft.SYSTEM_DEFAULT);
        state.observeIdentity(root());
        check(state.durationDraft() == IdleTimeoutDuration.Draft.KEEP && state.draft() == null, "new permission identity clears both drafts");
    }

    private static void denied(IdleTimeoutState state, PrivilegeState identity, boolean otherBusy) {
        try { state.begin(identity, otherBusy, null, 0); throw new AssertionError("unavailable request accepted"); }
        catch (IllegalStateException expected) { checks++; }
    }
    private static void invalid(Map<String, Object> values) {
        try { report(values); throw new AssertionError("invalid protocol accepted"); }
        catch (IllegalArgumentException expected) { checks++; }
    }
    private static void check(boolean value, String description) {
        checks++;
        if (!value) throw new AssertionError(description);
    }
}
