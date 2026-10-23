package com.btmy.wifi7hotspot;

import java.util.Map;

/** Saved idle-shutdown settings and independent active-manager evidence. */
public final class IdleTimeoutReport {
    public final int schemaVersion;
    public final String operation;
    public final Integer executorUid;
    public final Boolean requestedEnabled;
    public final Long requestedTimeoutMs;
    public final String writeState;
    public final String readbackState;
    public final Boolean savedEnabled;
    public final Long savedTimeoutMs;
    public final String error;
    public final String runtimeState;
    public final Boolean runtimeEnabled;
    public final Long runtimeTimeoutMs;

    private IdleTimeoutReport(Map<String, Object> values) {
        long version = integer(values.get("schema_version"));
        if (version != 1 && version != 2) throw invalid();
        schemaVersion = (int) version;
        if (schemaVersion == 1 && values.containsKey("requested_timeout_ms")) throw invalid();
        requestedTimeoutMs = schemaVersion == 2 ? nullableLong(values, "requested_timeout_ms", -1) : null;
        if (!IdleTimeoutDuration.validRequest(requestedTimeoutMs)) throw invalid();
        operation = choice(values.get("operation"), "status", "set");
        Long rawUid = nullableLong(values, "executor_uid", 0);
        if (rawUid != null && rawUid > Integer.MAX_VALUE) throw invalid();
        executorUid = rawUid == null ? null : rawUid.intValue();
        requestedEnabled = nullableBoolean(values, "requested_enabled");
        writeState = choice(values.get("write_state"), "not_requested", "not_attempted", "accepted", "rejected", "unconfirmed");
        readbackState = choice(values.get("readback_state"), "observed", "matched", "mismatch", "unavailable", "not_read");
        savedEnabled = nullableBoolean(values, "saved_enabled");
        savedTimeoutMs = nullableLong(values, "saved_timeout_ms", -1);
        error = choice(values.get("error"), "none", "invalid_request", "unsupported", "permission_denied",
                "service_unavailable", "remote_error", "invalid_response");
        if ("invalid_request".equals(error) && (!"not_read".equals(readbackState)
                || !("not_attempted".equals(writeState) || "not_requested".equals(writeState)))) throw invalid();
        if ((savedEnabled == null) != (savedTimeoutMs == null)) throw invalid();
        boolean observed = "observed".equals(readbackState) || "matched".equals(readbackState) || "mismatch".equals(readbackState);
        if (observed != (savedEnabled != null)) throw invalid();
        if (observed && (executorUid == null || (executorUid != 0 && executorUid != 2000))) throw invalid();
        if ("status".equals(operation)) {
            if (requestedEnabled != null || requestedTimeoutMs != null || !"not_requested".equals(writeState)) throw invalid();
            if ("observed".equals(readbackState)) {
                if (!"none".equals(error)) throw invalid();
            } else if ("not_read".equals(readbackState)) {
                if (!"invalid_request".equals(error)) throw invalid();
            } else if (!"unavailable".equals(readbackState) || "none".equals(error)) throw invalid();
        } else {
            if (requestedEnabled == null || "not_requested".equals(writeState)) throw invalid();
            if ("accepted".equals(writeState)) {
                if ("matched".equals(readbackState) || "mismatch".equals(readbackState)) {
                    boolean matches = requestedEnabled.equals(savedEnabled)
                            && (requestedTimeoutMs == null || requestedTimeoutMs.equals(savedTimeoutMs));
                    if (!"none".equals(error) || "matched".equals(readbackState) != matches) throw invalid();
                } else if (!"unavailable".equals(readbackState) || "none".equals(error)) throw invalid();
            } else {
                boolean initialReadFailed = "not_attempted".equals(writeState) && "unavailable".equals(readbackState);
                if (!"not_read".equals(readbackState) && !initialReadFailed) throw invalid();
                if ("rejected".equals(writeState) != "none".equals(error)) throw invalid();
            }
        }
        Object rawRuntime = values.get("runtime");
        if (!(rawRuntime instanceof Map)) throw invalid();
        Map<?, ?> runtime = (Map<?, ?>) rawRuntime;
        runtimeState = choice(runtime.get("state"), "observed", "no_active", "unknown");
        runtimeEnabled = nullableBoolean(runtime, "enabled");
        runtimeTimeoutMs = nullableLong(runtime, "timeout_ms", 0);
        String source = choice(runtime.get("source"), "none", "active_softap_manager");
        if ("observed".equals(runtimeState)) {
            if (runtimeEnabled == null || !"active_softap_manager".equals(source)
                    || executorUid == null || (executorUid != 0 && executorUid != 2000)) throw invalid();
        } else if (runtimeEnabled != null || runtimeTimeoutMs != null || !"none".equals(source)) throw invalid();
    }

    public static IdleTimeoutReport fromValues(Map<String, Object> values) { return new IdleTimeoutReport(values); }

    public boolean isSuccess() {
        return "none".equals(error) && ("status".equals(operation) ? "observed".equals(readbackState)
                : "accepted".equals(writeState) && "matched".equals(readbackState));
    }

    public boolean matchesRequest(Boolean requested, int uid, int exitCode) {
        return matchesRequest(requested, null, uid, exitCode);
    }
    public boolean matchesRequest(Boolean requested, Long timeoutMs, int uid, int exitCode) {
        return (timeoutMs == null ? requestedTimeoutMs == null
                : schemaVersion == 2 && timeoutMs.equals(requestedTimeoutMs))
                && (requested == null ? "status".equals(operation) && requestedEnabled == null
                : "set".equals(operation) && requested.equals(requestedEnabled))
                && (executorUid == null || executorUid == uid) && (exitCode == 0) == isSuccess();
    }

    private static String choice(Object value, String... choices) {
        for (String item : choices) if (item.equals(value)) return item;
        throw invalid();
    }
    private static long integer(Object value) {
        if (!(value instanceof Integer) && !(value instanceof Long)) throw invalid();
        return ((Number) value).longValue();
    }
    private static Long nullableLong(Map<?, ?> values, String key, long minimum) {
        if (!values.containsKey(key)) throw invalid();
        Object raw = values.get(key);
        if (raw == null) return null;
        long value = integer(raw);
        if (value < minimum) throw invalid();
        return value;
    }
    private static Boolean nullableBoolean(Map<?, ?> values, String key) {
        if (!values.containsKey(key)) throw invalid();
        Object value = values.get(key);
        if (value == null) return null;
        if (!(value instanceof Boolean)) throw invalid();
        return (Boolean) value;
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("Invalid idle-timeout report"); }
}
