package com.btmy.wifi7hotspot.binderbridge;

import java.lang.reflect.InvocationTargetException;
import java.util.Map;

/**
 * Single saved auto-shutdown policy bridge operation without starting or stopping tethering.
 * 中文：单次热点空闲自动关闭策略桥接处理器，仅读写已保存配置且不控制热点启停。
 */
public final class IdleTimeoutBridge {
    /** Sentinel requesting the framework default idle shutdown timeout. 中文：请求系统默认空闲超时的哨兵值。 */
    public static final long DEFAULT_TIMEOUT_MS = -1;
    /** Minimum explicit idle shutdown timeout (1 minute). 中文：允许的最小显式超时（60000 ms）。 */
    public static final long MIN_TIMEOUT_MS = 60000;
    /** Maximum explicit idle shutdown timeout (24 hours). 中文：允许的最大显式超时（86400000 ms）。 */
    public static final long MAX_TIMEOUT_MS = 86400000;
    private IdleTimeoutBridge() {}

    /**
     * Factory creating an idle-timeout {@link Backend} per validated bridge request.
     * 中文：为每次合法请求创建空闲超时 {@link Backend} 的工厂接口。
     */
    public interface BackendFactory {
        /** Creates a backend bound to the framework Wi-Fi service. 中文：创建绑定系统 Wi-Fi 服务的后端实例。 */
        Backend create() throws Exception;
    }

    /**
     * Backend resolving all mutating APIs during {@link #prepare} before a write is marked dispatched.
     * 中文：空闲超时读写后端，须在 {@link #prepare} 阶段完成所有反射解析，避免写调用进入未知态。
     */
    public interface Backend {
        /** Reads the current saved configuration and auto-shutdown policy. 中文：读取当前已保存配置与自动关闭策略。 */
        Snapshot read() throws Exception;
        /** Builds and validates a mutated configuration object before writing. 中文：预构建并校验待写入的配置对象。 */
        Object prepare(Snapshot current, boolean enabled, Long timeoutMs) throws Exception;
        /** Dispatches the prepared configuration write. 中文：向 Wi-Fi 服务派发已准备的配置写入。 */
        Object write(Object prepared) throws Exception;
    }

    /**
     * Validated read snapshot pairing the raw framework configuration with its auto-shutdown fields.
     * 中文：已校验的配置读取快照，封装原始框架配置对象及自动关闭开关与超时值。
     */
    public static final class Snapshot {
        final Object configuration;
        final boolean enabled;
        final long timeoutMs;

        /**
         * Creates a snapshot after validating a non-null configuration and non-invalid timeout value.
         * 中文：校验配置非空且超时值不小于 {@code -1} 后构造快照对象。
         */
        public Snapshot(Object configuration, boolean enabled, long timeoutMs) throws InvalidResponseException {
            if (configuration == null || timeoutMs < -1) throw new InvalidResponseException();
            this.configuration = configuration;
            this.enabled = enabled;
            this.timeoutMs = timeoutMs;
        }
    }

    /**
     * Checked exception indicating a malformed or unexpected framework API return value.
     * 中文：表示系统框架 API 返回值格式异常或不符合预期的受检异常。
     */
    public static final class InvalidResponseException extends Exception {
        private static final long serialVersionUID = 1L;
    }

    /**
     * Checked exception indicating that the target Android Wi-Fi service is unavailable.
     * 中文：表示目标 Android Wi-Fi 系统服务不可用的受检异常。
     */
    public static final class ServiceUnavailableException extends Exception {
        private static final long serialVersionUID = 1L;
    }

    /**
     * Structured JSON response envelope; only allowlisted enum literals, booleans, and integers can leave it.
     * 中文：结构化响应封装对象，仅允许白名单枚举字面量、布尔值与整数输出。
     */
    public static final class Response {
        private final String operation;
        private final Integer executorUid;
        private Boolean requestedEnabled;
        private Long requestedTimeoutMs;
        private String writeState;
        private String readbackState = "not_read";
        private Boolean savedEnabled;
        private Long savedTimeoutMs;
        private String error = "none";

        private Response(String operation, Integer executorUid) {
            this.operation = operation;
            this.executorUid = executorUid;
            writeState = "set".equals(operation) ? "not_attempted" : "not_requested";
        }

        private void observed(Snapshot snapshot, String state) {
            savedEnabled = snapshot.enabled;
            savedTimeoutMs = snapshot.timeoutMs;
            readbackState = state;
        }

        /**
         * Serializes this response envelope as a schema-v2 JSON object string.
         * 中文：将响应封装序列化为 schema_version=2 的 JSON 对象字符串。
         */
        public String toJson() {
            // These strings are internal enums, never request text or exception messages.
            return "{\"schema_version\":2,\"operation\":\"" + operation
                    + "\",\"executor_uid\":" + executorUid
                    + ",\"requested_enabled\":" + requestedEnabled
                    + ",\"requested_timeout_ms\":" + requestedTimeoutMs
                    + ",\"write_state\":\"" + writeState
                    + "\",\"readback_state\":\"" + readbackState
                    + "\",\"saved_enabled\":" + savedEnabled
                    + ",\"saved_timeout_ms\":" + savedTimeoutMs
                    + ",\"error\":\"" + error + "\"}";
        }
    }

    /**
     * Executes an idle-timeout {@code status} or {@code set} request and returns a structured response.
     * Failed write calls report {@code unconfirmed} without automatic retry or compensating writes.
     * 中文：执行空闲超时查询或写入并返回结构化响应；写派发失败后标记 {@code unconfirmed} 且不自动重试。
     */
    public static Response execute(String operation, Map<String, ?> request, Integer executorUid,
            BackendFactory factory) {
        if (!"status".equals(operation) && !"set".equals(operation)) {
            throw new IllegalArgumentException("Unknown idle timeout operation");
        }
        Response response = new Response(operation, executorUid);
        boolean set = "set".equals(operation);
        if (set && request != null && request.get("enabled") instanceof Boolean) {
            response.requestedEnabled = (Boolean) request.get("enabled");
        }
        if (set && request != null) response.requestedTimeoutMs = requestedTimeout(request.get("timeout_ms"));
        if (!validRequest(operation, request)) {
            response.error = "invalid_request";
            return response;
        }

        Backend backend;
        Snapshot before;
        try {
            backend = factory.create();
            if (backend == null) throw new ServiceUnavailableException();
            before = backend.read();
            if (before == null) throw new InvalidResponseException();
        } catch (Throwable failure) {
            response.readbackState = "unavailable";
            response.error = classify(failure);
            return response;
        }
        if (!set) {
            response.observed(before, "observed");
            return response;
        }

        Object prepared;
        try {
            prepared = backend.prepare(before, response.requestedEnabled, response.requestedTimeoutMs);
            if (prepared == null) throw new InvalidResponseException();
        } catch (Throwable failure) {
            response.error = classify(failure);
            return response;
        }

        // No automatic retry or compensating write after dispatch, including transport exceptions.
        response.writeState = "unconfirmed";
        try {
            Object accepted = backend.write(prepared);
            if (Boolean.FALSE.equals(accepted)) {
                response.writeState = "rejected";
                return response;
            }
            if (!Boolean.TRUE.equals(accepted)) throw new InvalidResponseException();
            response.writeState = "accepted";
        } catch (Throwable failure) {
            response.error = classify(failure);
            return response;
        }

        try {
            Snapshot after = backend.read();
            if (after == null) throw new InvalidResponseException();
            boolean matched = after.enabled == response.requestedEnabled
                    && (response.requestedTimeoutMs == null || after.timeoutMs == response.requestedTimeoutMs);
            response.observed(after, matched ? "matched" : "mismatch");
        } catch (Throwable failure) {
            response.readbackState = "unavailable";
            response.error = classify(failure);
        }
        return response;
    }

    private static boolean validRequest(String operation, Map<String, ?> request) {
        if (request == null || !("idle_timeout_" + operation).equals(request.get("op"))) return false;
        if ("status".equals(operation)) return request.size() == 1;
        if (!(request.get("enabled") instanceof Boolean)) return false;
        if (!request.containsKey("timeout_ms")) return request.size() == 2;
        return request.size() == 3 && requestedTimeout(request.get("timeout_ms")) != null;
    }

    /** Product range, not Android's API range. Never coerce JSON strings, decimals or null. */
    private static Long requestedTimeout(Object value) {
        if (!(value instanceof Integer) && !(value instanceof Long)) return null;
        long timeout = value instanceof Integer ? ((Integer) value).longValue() : (Long) value;
        return timeout == DEFAULT_TIMEOUT_MS || (timeout >= MIN_TIMEOUT_MS && timeout <= MAX_TIMEOUT_MS)
                ? timeout : null;
    }

    private static String classify(Throwable failure) {
        while (failure instanceof InvocationTargetException && failure.getCause() != null
                && failure.getCause() != failure) {
            failure = failure.getCause();
        }
        if (failure instanceof SecurityException) return "permission_denied";
        if (failure instanceof ServiceUnavailableException
                || "android.os.DeadObjectException".equals(failure.getClass().getName())) {
            return "service_unavailable";
        }
        if (failure instanceof NoSuchMethodException || failure instanceof ClassNotFoundException
                || failure instanceof UnsupportedOperationException || failure instanceof LinkageError
                || failure instanceof IllegalAccessException) return "unsupported";
        if (failure instanceof InvalidResponseException || failure instanceof IllegalArgumentException
                || failure instanceof ClassCastException) return "invalid_response";
        return "remote_error";
    }
}
