package com.btmy.wifi7hotspot.binderbridge;

import java.lang.reflect.InvocationTargetException;
import java.util.Map;

/** One saved auto-shutdown policy operation, without controlling tethering. */
public final class IdleTimeoutBridge {
    public static final long DEFAULT_TIMEOUT_MS = -1;
    public static final long MIN_TIMEOUT_MS = 60000;
    public static final long MAX_TIMEOUT_MS = 86400000;
    private IdleTimeoutBridge() {}

    public interface BackendFactory {
        Backend create() throws Exception;
    }

    /** Preparation resolves every mutating API before the handler marks a write dispatched. */
    public interface Backend {
        Snapshot read() throws Exception;
        Object prepare(Snapshot current, boolean enabled, Long timeoutMs) throws Exception;
        Object write(Object prepared) throws Exception;
    }

    public static final class Snapshot {
        final Object configuration;
        final boolean enabled;
        final long timeoutMs;

        public Snapshot(Object configuration, boolean enabled, long timeoutMs) throws InvalidResponseException {
            if (configuration == null || timeoutMs < -1) throw new InvalidResponseException();
            this.configuration = configuration;
            this.enabled = enabled;
            this.timeoutMs = timeoutMs;
        }
    }

    public static final class InvalidResponseException extends Exception {
        private static final long serialVersionUID = 1L;
    }

    public static final class ServiceUnavailableException extends Exception {
        private static final long serialVersionUID = 1L;
    }

    /** Only allowlisted enum literals, booleans and integers can leave this object. */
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

    /** New operations always return a structured result; even failed calls may have changed the service. */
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
