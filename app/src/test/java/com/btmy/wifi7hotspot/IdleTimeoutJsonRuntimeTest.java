package com.btmy.wifi7hotspot;

import org.json.JSONObject;

/** Android org.json integration only; no radio, shell, Root or settings operations. */
public final class IdleTimeoutJsonRuntimeTest {
    private static int checks;
    private static final String VALID = "{\"schema_version\":2,\"operation\":\"status\",\"executor_uid\":0,"
            + "\"requested_enabled\":null,\"requested_timeout_ms\":null,\"write_state\":\"not_requested\",\"readback_state\":\"observed\","
            + "\"saved_enabled\":false,\"saved_timeout_ms\":-1,\"error\":\"none\","
            + "\"runtime\":{\"state\":\"observed\",\"enabled\":true,\"timeout_ms\":2147483647,\"source\":\"active_softap_manager\"}}";
    public static void main(String[] args) throws Exception {
        IdleTimeoutReport r = IdleTimeoutJson.parse(" \n" + VALID + "\n");
        check(!r.savedEnabled && r.runtimeEnabled, "saved false and runtime true are independent");
        check(r.savedTimeoutMs == -1 && r.runtimeTimeoutMs == 2147483647L, "configured default and huge active timeout retained");
        check(r.requestedEnabled == null && r.isSuccess(), "null status request is not false");
        for (long value : new long[]{-1, 0, 600000, 2147483647L, Long.MAX_VALUE}) {
            JSONObject json = new JSONObject(VALID);
            json.put("saved_timeout_ms", value);
            json.getJSONObject("runtime").put("timeout_ms", value < 0 ? JSONObject.NULL : value);
            r = IdleTimeoutJson.parse(json.toString());
            check(r.savedTimeoutMs == value, "actual JSON preserves signed long " + value);
            check(value < 0 ? r.runtimeTimeoutMs == null : r.runtimeTimeoutMs == value, "runtime long/null preserved");
        }
        for (String state : new String[]{"unknown", "no_active"}) {
            JSONObject json = new JSONObject(VALID);
            JSONObject runtime = json.getJSONObject("runtime");
            runtime.put("state", state).put("enabled", JSONObject.NULL).put("timeout_ms", JSONObject.NULL).put("source", "none");
            r = IdleTimeoutJson.parse(json.toString());
            check(r.runtimeEnabled == null && r.runtimeTimeoutMs == null, "unobserved runtime has no false/default fallback: " + state);
        }
        for (String write : new String[]{"accepted", "not_attempted"}) {
            JSONObject json = failure(write, "unavailable", "remote_error");
            r = IdleTimeoutJson.parse(json.toString());
            check(!r.isSuccess() && write.equals(r.writeState) && r.savedEnabled == null && r.savedTimeoutMs == null,
                    "initial read or post-write read failure retained: " + write);
            check(r.matchesRequest(false, 0, 1), "nonzero structured failure still matches request");
        }
        JSONObject rejected = failure("rejected", "not_read", "none");
        r = IdleTimeoutJson.parse(rejected.toString());
        check(!r.isSuccess() && "rejected".equals(r.writeState), "Boolean.FALSE rejection without protocol error");
        JSONObject unconfirmed = failure("unconfirmed", "not_read", "remote_error");
        check("unconfirmed".equals(IdleTimeoutJson.parse(unconfirmed.toString()).writeState), "uncertain transport retained");
        JSONObject preIdentity = failure("not_attempted", "not_read", "permission_denied");
        preIdentity.put("executor_uid", JSONObject.NULL);
        check(IdleTimeoutJson.parse(preIdentity.toString()).executorUid == null, "identity unavailable is null");
        JSONObject saved = new JSONObject(VALID);
        saved.put("operation", "set").put("requested_enabled", false).put("write_state", "accepted").put("readback_state", "matched");
        check(IdleTimeoutJson.parse(saved.toString()).isSuccess(), "actual false request and readback match");
        saved.put("saved_enabled", true).put("readback_state", "mismatch");
        check(!IdleTimeoutJson.parse(saved.toString()).isSuccess(), "accepted mismatch remains failure");
        saved.put("readback_state", "matched"); invalid(saved.toString());
        saved.put("saved_enabled", false).put("readback_state", "mismatch"); invalid(saved.toString());
        for (String raw : new String[]{null, "", "{", "{}", "[]", "null", "warning\n" + VALID,
                VALID + "error after JSON", VALID + "\n[ERROR] command failed", VALID + VALID}) invalid(raw);
        for (String key : new String[]{"schema_version", "operation", "executor_uid", "requested_enabled", "requested_timeout_ms", "write_state",
                "readback_state", "saved_enabled", "saved_timeout_ms", "error", "runtime"}) {
            JSONObject json = new JSONObject(VALID); json.remove(key); invalid(json.toString());
        }
        for (String key : new String[]{"state", "enabled", "timeout_ms", "source"}) {
            JSONObject json = new JSONObject(VALID); json.getJSONObject("runtime").remove(key); invalid(json.toString());
        }
        for (String key : new String[]{"schema_version", "executor_uid", "saved_timeout_ms"}) {
            JSONObject json = new JSONObject(VALID); json.put(key, "0"); invalid(json.toString());
            json.put(key, 0.5); invalid(json.toString());
        }
        for (Object value : new Object[]{"false", 0, 1, "true"}) {
            JSONObject json = new JSONObject(VALID); json.put("saved_enabled", value); invalid(json.toString());
            json = new JSONObject(VALID); json.getJSONObject("runtime").put("enabled", value); invalid(json.toString());
            json = failure("not_attempted", "not_read", "invalid_request"); json.put("requested_enabled", value); invalid(json.toString());
        }
        invalid(VALID.replace("\"schema_version\":2", "\"schema_version\":3"));
        invalid(VALID.replace("\"executor_uid\":0", "\"executor_uid\":10000"));
        invalid(VALID.replace("\"executor_uid\":0", "\"executor_uid\":null"));
        invalid(VALID.replace("\"saved_timeout_ms\":-1", "\"saved_timeout_ms\":-2"));
        invalid(VALID.replace("\"saved_timeout_ms\":-1", "\"saved_timeout_ms\":null"));
        invalid(VALID.replace("\"saved_enabled\":false", "\"saved_enabled\":null"));
        invalid(VALID.replace("\"timeout_ms\":2147483647", "\"timeout_ms\":-1"));
        invalid(VALID.replace("\"timeout_ms\":2147483647", "\"timeout_ms\":\"2147483647\""));
        invalid(VALID.replace("\"timeout_ms\":2147483647", "\"timeout_ms\":9223372036854775808"));
        invalid(VALID.replace("\"source\":\"active_softap_manager\"", "\"source\":\"none\""));
        invalid(failure("accepted", "unavailable", "none").toString());
        invalid(failure("accepted", "unavailable", "invalid_request").toString());
        invalid(failure("not_attempted", "unavailable", "invalid_request").toString());
        invalid(failure("rejected", "not_read", "remote_error").toString());
        invalid(failure("unconfirmed", "not_read", "none").toString());
        invalid(new String(new char[16385]).replace('\0', ' '));
        durationProtocol();
        System.out.println("PASS: " + checks + " Android JSON idle-timeout assertions");
    }
    private static void durationProtocol() throws Exception {
        JSONObject setting = new JSONObject(VALID).put("operation", "set").put("requested_enabled", false)
                .put("write_state", "accepted").put("readback_state", "matched");
        for (long duration : new long[]{-1, 60000, 60001, 600000, 86400000}) {
            setting.put("requested_timeout_ms", duration).put("saved_timeout_ms", duration);
            IdleTimeoutReport report = IdleTimeoutJson.parse(setting.toString());
            check(report.matchesRequest(false, duration, 0, 0), "explicit duration roundtrip " + duration);
        }
        for (Object value : new Object[]{true, false, "60000", 60000.5, -2, 0, 59999, 86400001L, Long.MAX_VALUE}) {
            setting.put("requested_timeout_ms", value); invalid(setting.toString());
        }
        setting.put("requested_timeout_ms", 60000).put("saved_timeout_ms", 600000);
        invalid(setting.toString());
        setting.put("readback_state", "mismatch");
        check(!IdleTimeoutJson.parse(setting.toString()).isSuccess(), "equal flag but different duration is mismatch");
        setting.put("saved_timeout_ms", 60000).put("saved_enabled", true);
        check(!IdleTimeoutJson.parse(setting.toString()).isSuccess(), "equal duration but different flag is mismatch");
        setting.put("saved_enabled", false); invalid(setting.toString());
        setting.put("requested_timeout_ms", -1).put("saved_timeout_ms", 0);
        check(!IdleTimeoutJson.parse(setting.toString()).isSuccess(), "normalized zero cannot silently substitute default sentinel");
        setting.put("requested_timeout_ms", JSONObject.NULL).put("readback_state", "matched");
        check(IdleTimeoutJson.parse(setting.toString()).matchesRequest(false, null, 0, 0), "explicit nullable response denotes preserve");
        JSONObject unavailable = failure("accepted", "unavailable", "remote_error").put("requested_timeout_ms", 60000);
        check(IdleTimeoutJson.parse(unavailable.toString()).matchesRequest(false, 60000L, 0, 1), "accepted duration write retains unavailable readback");
        unavailable = failure("not_attempted", "not_read", "unsupported").put("requested_timeout_ms", 60000);
        check("not_attempted".equals(IdleTimeoutJson.parse(unavailable.toString()).writeState), "unsupported duration interface retains known unsubmitted result");
        JSONObject statusWithTimeout = new JSONObject(VALID).put("requested_timeout_ms", -1);
        invalid(statusWithTimeout.toString());
        JSONObject missingDuration = new JSONObject(VALID); missingDuration.remove("requested_timeout_ms");
        invalid(missingDuration.toString());
        JSONObject legacy = new JSONObject(VALID).put("schema_version", 1); legacy.remove("requested_timeout_ms");
        check(IdleTimeoutJson.parse(legacy.toString()).schemaVersion == 1, "legacy status allowed");
        legacy.put("operation", "set").put("requested_enabled", false).put("write_state", "accepted").put("readback_state", "matched");
        IdleTimeoutReport old = IdleTimeoutJson.parse(legacy.toString());
        check(old.matchesRequest(false, null, 0, 0), "legacy flag-only response allowed");
        check(!old.matchesRequest(false, 60000L, 0, 0), "legacy response never acknowledges duration");
        legacy.put("requested_timeout_ms", JSONObject.NULL); invalid(legacy.toString());
    }

    private static JSONObject failure(String write, String readback, String error) throws Exception {
        return new JSONObject(VALID).put("operation", "set").put("requested_enabled", false)
                .put("write_state", write).put("readback_state", readback).put("error", error)
                .put("saved_enabled", JSONObject.NULL).put("saved_timeout_ms", JSONObject.NULL)
                .put("runtime", new JSONObject().put("state", "unknown").put("enabled", JSONObject.NULL)
                        .put("timeout_ms", JSONObject.NULL).put("source", "none"));
    }
    private static void invalid(String raw) {
        try { IdleTimeoutJson.parse(raw); throw new AssertionError("invalid idle-timeout JSON accepted"); }
        catch (Exception expected) { checks++; }
    }
    private static void check(boolean value, String description) {
        checks++;
        if (!value) throw new AssertionError(description);
    }
}
