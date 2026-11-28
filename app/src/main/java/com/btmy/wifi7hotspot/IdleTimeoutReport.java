package com.btmy.wifi7hotspot;

import java.util.Map;

/**
 * Validated saved idle-shutdown settings and independent active-manager runtime evidence.
 * 中文：经校验的空闲自动关闭已保存配置及独立活跃热点管理器运行时证据模型。
 */
public final class IdleTimeoutReport {
    /** Report wire schema version ({@code 1} or {@code 2}). 中文：报告协议 Schema 版本号（{@code 1} 或 {@code 2}）。 */
    public final int schemaVersion;
    /** Executed operation ({@code "status"} or {@code "set"}). 中文：执行的操作类型（{@code "status"} 或 {@code "set"}）。 */
    public final String operation;
    /** Executor UID reported by the command, or {@code null} if unknown. 中文：命令上报的执行者 UID，未知时为 {@code null}。 */
    public final Integer executorUid;
    /** Requested enabled state for a save, or {@code null} for status. 中文：保存请求的启用状态，查询操作时为 {@code null}。 */
    public final Boolean requestedEnabled;
    /** Requested timeout in milliseconds, {@code -1}, or {@code null}. 中文：请求的超时毫秒值、{@code -1} 或 {@code null}。 */
    public final Long requestedTimeoutMs;
    /** Outcome of the settings write step. 中文：配置写入阶段的执行状态。 */
    public final String writeState;
    /** Verification state of the post-operation settings readback. 中文：操作后配置回读的校验状态。 */
    public final String readbackState;
    /** Observed saved enabled flag, or {@code null}. 中文：观测到的已保存启用状态，未知时为 {@code null}。 */
    public final Boolean savedEnabled;
    /**
     * Observed saved timeout in milliseconds ({@code -1} for system default), or {@code null}.
     * 中文：观测到的已保存超时毫秒值（{@code -1} 表示系统默认），未知时为 {@code null}。
     */
    public final Long savedTimeoutMs;
    /** Allowlisted error code, or {@code "none"} when no error occurred. 中文：白名单错误码，无错误时为 {@code "none"}。 */
    public final String error;
    /**
     * Active SoftAP manager observation state ({@code "observed"}, {@code "no_active"}, or {@code "unknown"}).
     * 中文：活跃热点管理器运行时观测状态（{@code "observed"}、{@code "no_active"} 或 {@code "unknown"}）。
     */
    public final String runtimeState;
    /** Observed runtime idle-shutdown enabled flag, or {@code null}. 中文：观测到的运行时启用状态，未知时为 {@code null}。 */
    public final Boolean runtimeEnabled;
    /** Observed runtime idle timeout in milliseconds, or {@code null}. 中文：观测到的运行时超时毫秒值，未知时为 {@code null}。 */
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

    /**
     * Validates decoded JSON values and schema invariants into an immutable {@link IdleTimeoutReport}.
     * 中文：校验已解码的 JSON 字段与 Schema 不变量，构造不可变的 {@link IdleTimeoutReport}。
     */
    public static IdleTimeoutReport fromValues(Map<String, Object> values) { return new IdleTimeoutReport(values); }

    /**
     * Returns whether the report confirms a successful read or an accepted and matched write.
     * 中文：返回报告是否确认读取成功，或写入已被接受且回读一致。
     */
    public boolean isSuccess() {
        return "none".equals(error) && ("status".equals(operation) ? "observed".equals(readbackState)
                : "accepted".equals(writeState) && "matched".equals(readbackState));
    }

    /**
     * Verifies that this report matches a status/set request without an explicit timeout override.
     * 中文：校验该报告是否与不带显式超时参数的读取/设置请求、执行者 UID 及退出码一致。
     */
    public boolean matchesRequest(Boolean requested, int uid, int exitCode) {
        return matchesRequest(requested, null, uid, exitCode);
    }
    /**
     * Verifies that this report matches the requested enabled flag, timeout override, executor UID, and exit code.
     * 中文：校验该报告是否与请求的开关状态、超时参数、执行者 UID 及命令退出码完全一致。
     */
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
