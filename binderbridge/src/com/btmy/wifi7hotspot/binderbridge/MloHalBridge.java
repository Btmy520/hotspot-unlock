package com.btmy.wifi7hotspot.binderbridge;

import java.lang.reflect.InvocationTargetException;
import java.util.Map;

/**
 * Root-only standard AIDL HAL metadata bridge; performs no hotspot or HAL lifecycle operations.
 * 中文：仅限 Root（UID 0）调用的标准 AIDL HAL 元数据只读桥接，不涉及热点或 HAL 生命周期控制。
 */
public final class MloHalBridge {
    private MloHalBridge() {}

    /**
     * Allowlisted Wi-Fi AIDL HAL services whose interface version may be queried.
     * 中文：允许查询接口版本号的 Wi-Fi AIDL HAL 服务白名单。
     */
    public enum Target {
        /** Android Wi-Fi HAL ({@code android.hardware.wifi.IWifi/default}). 中文：Wi-Fi 核心 HAL 服务。 */
        WIFI("wifi", "android.hardware.wifi.IWifi"),
        /** Android Hostapd HAL ({@code android.hardware.wifi.hostapd.IHostapd/default}). 中文：Hostapd HAL 服务。 */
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

    /**
     * Factory creating an MLO HAL metadata {@link Backend} after Root validation passes.
     * 中文：在 Root 校验通过后创建 HAL 元数据查询 {@link Backend} 的工厂接口。
     */
    public interface BackendFactory {
        /** Creates a HAL version query backend instance. 中文：创建 HAL 版本查询后端实例。 */
        Backend create() throws Exception;
    }
    /**
     * Backend reading the AIDL interface version of an allowlisted HAL {@link Target}.
     * 中文：读取白名单 HAL {@link Target} 的 AIDL 接口版本号的后端接口。
     */
    public interface Backend {
        /** Queries and returns the positive integer AIDL interface version. 中文：查询并返回正整数 AIDL 接口版本号。 */
        Object readVersion(Target target) throws Exception;
    }

    /**
     * Checked exception indicating that the target HAL Binder service is not currently registered.
     * 中文：表示目标 HAL Binder 服务当前未注册或不可达的受检异常。
     */
    public static final class ServiceUnavailableException extends Exception {
        private static final long serialVersionUID = 1L;
    }
    /**
     * Checked exception indicating a malformed descriptor or AIDL version reply parcel.
     * 中文：表示接口描述符或 AIDL 版本响应 Parcel 格式异常的受检异常。
     */
    public static final class InvalidResponseException extends Exception {
        private static final long serialVersionUID = 1L;
    }

    /**
     * Structured JSON response envelope containing only trusted enums and primitives, never remote strings.
     * 中文：结构化 HAL 响应封装，仅包含受信任枚举与基础类型，绝不透传远端字符串或异常文本。
     */
    public static final class Response {
        private final int executorUid;
        private final Target target;
        private String status = "invalid_request";
        private Integer version;
        private Response(int executorUid, Target target) {
            this.executorUid = executorUid;
            this.target = target;
        }
        /**
         * Serializes this response envelope as a schema-v1 JSON object string.
         * 中文：将当前响应序列化为 schema_version=1 的 JSON 对象字符串。
         */
        public String toJson() {
            return "{\"schema_version\":1,\"executor_uid\":" + executorUid
                    + ",\"target\":" + (target == null ? "null" : "\"" + target.key + "\"")
                    + ",\"status\":\"" + status + "\",\"interface_version\":" + version + "}";
        }
    }

    /**
     * Validates the request, enforces Root (UID 0), queries the HAL version, and returns a structured response.
     * 中文：校验请求格式并强制验证 Root（UID 0），查询目标 HAL 版本号并返回脱敏响应。
     */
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
