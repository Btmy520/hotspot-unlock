package com.btmy.wifi7hotspot.binderbridge;

import java.lang.reflect.InvocationTargetException;
import java.util.Map;

/** Root-only standard HAL metadata reads. No hotspot or HAL lifecycle operations. */
public final class MloHalBridge {
    private MloHalBridge() {}

    public enum Target {
        WIFI("wifi", "android.hardware.wifi.IWifi"),
        HOSTAPD("hostapd", "android.hardware.wifi.hostapd.IHostapd");
        final String key;
        final String descriptor;
        final String service;
        Target(String key, String descriptor) {
            this.key = key;
            this.descriptor = descriptor;
            this.service = descriptor + "/default";
        }
        static Target from(Object value) {
            for (Target target : values()) if (target.key.equals(value)) return target;
            return null;
        }
    }

    public interface BackendFactory { Backend create() throws Exception; }
    public interface Backend { Object readVersion(Target target) throws Exception; }

    public static final class ServiceUnavailableException extends Exception {
        private static final long serialVersionUID = 1L;
    }
    public static final class InvalidResponseException extends Exception {
        private static final long serialVersionUID = 1L;
    }

    /** This envelope contains only trusted enums and primitives, never remote strings. */
    public static final class Response {
        private final int executorUid;
        private final Target target;
        private String status = "invalid_request";
        private Integer version;
        private Response(int executorUid, Target target) {
            this.executorUid = executorUid;
            this.target = target;
        }
        public String toJson() {
            return "{\"schema_version\":1,\"executor_uid\":" + executorUid
                    + ",\"target\":" + (target == null ? "null" : "\"" + target.key + "\"")
                    + ",\"status\":\"" + status + "\",\"interface_version\":" + version + "}";
        }
    }

    public static Response execute(Map<String, ?> request, int executorUid, BackendFactory factory) {
        // Android Process.myUid supplies this trusted value; it is not a request field.
        if (executorUid < 0) throw new IllegalArgumentException("Invalid executor identity");
        Target target = request == null ? null : Target.from(request.get("target"));
        Response response = new Response(executorUid, target);
        if (request == null || request.size() != 2 || !"mlo_hal_status".equals(request.get("op"))
                || target == null) return response;
        if (executorUid != 0) {
            response.status = "root_required";
            return response;
        }
        try {
            Backend backend = factory.create();
            if (backend == null) throw new ServiceUnavailableException();
            Object value = backend.readVersion(target);
            if (!(value instanceof Integer) || (Integer) value <= 0) throw new InvalidResponseException();
            response.version = (Integer) value;
            response.status = "observed";
        } catch (Throwable failure) {
            response.status = classify(failure);
        }
        return response;
    }

    private static String classify(Throwable failure) {
        while (failure instanceof InvocationTargetException && failure.getCause() != null
                && failure.getCause() != failure) failure = failure.getCause();
        if (failure instanceof SecurityException) return "permission_denied";
        if (failure instanceof ServiceUnavailableException
                || "android.os.DeadObjectException".equals(failure.getClass().getName())) return "service_unavailable";
        if (failure instanceof InvalidResponseException || failure instanceof ClassCastException
                || "android.os.BadParcelableException".equals(failure.getClass().getName())
                || "android.os.ParcelFormatException".equals(failure.getClass().getName())) return "invalid_response";
        if (failure instanceof NoSuchMethodException || failure instanceof ClassNotFoundException
                || failure instanceof IllegalAccessException || failure instanceof UnsupportedOperationException
                || failure instanceof LinkageError) return "unsupported";
        return "remote_error";
    }
}
