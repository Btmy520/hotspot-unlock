package com.btmy.wifi7hotspot.binderbridge;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.util.Map;

/**
 * Strict Root-only transport for saved framework configuration checkpoints.
 * 中文：仅限 Root（UID 0）调用的系统热点配置检查点桥接协议。
 */
public final class CheckpointBridge {
    private CheckpointBridge() {}

    /**
     * Supported checkpoint bridge request operations.
     * 中文：检查点桥接支持的请求操作类型。
     */
    public enum Operation {
        /** Captures and persists a new configuration checkpoint. 中文：抓取并持久化新的配置检查点。 */
        CREATE("create"),
        /** Inspects whether a compatible checkpoint currently exists. 中文：查询兼容检查点是否已存在。 */
        STATUS("status"),
        /** Compares the saved checkpoint against live framework configuration. 中文：比对检查点与当前系统配置。 */
        CHECK("check"),
        /** Removes the owned checkpoint file from private storage. 中文：删除私有存储中的已有检查点。 */
        DISCARD("discard");
        final String key;
        Operation(String key) { this.key = key; }
        static Operation from(Object value) {
            for (Operation operation : values()) if (operation.key.equals(value)) return operation;
            return null;
        }
    }

    /**
     * Allowlisted checkpoint outcome codes; exception messages and configuration never enter this envelope.
     * 中文：检查点响应状态白名单枚举，异常文本与私有配置绝不会进入响应包。
     */
    public enum Status {
        /** New checkpoint was created and persisted. 中文：新检查点已创建并落盘。 */
        CREATED("created"),
        /** Compatible checkpoint exists on disk. 中文：磁盘存在兼容的检查点。 */
        PRESENT("present"),
        /** No checkpoint is currently stored. 中文：当前未存储任何检查点。 */
        ABSENT("absent"),
        /** Checkpoint was compared against live configuration. 中文：已完成检查点与现网配置比对。 */
        CHECKED("checked"),
        /** Existing checkpoint was deleted. 中文：已有检查点已删除。 */
        DISCARDED("discarded"),
        /** Creation refused because a checkpoint already exists. 中文：因检查点已存在而拒绝重复创建。 */
        ALREADY_EXISTS("already_exists"),
        /** Caller UID is not Root (UID 0). 中文：调用方非 Root（UID 0），权限门禁拒绝。 */
        ROOT_REQUIRED("root_required"),
        /** Request payload failed schema validation. 中文：请求负载未通过格式校验。 */
        INVALID_REQUEST("invalid_request"),
        /** Stored checkpoint belongs to a different build or boot session. 中文：检查点不匹配当前构建或开机会话。 */
        INCOMPATIBLE_CHECKPOINT("incompatible_checkpoint"),
        /** Stored checkpoint failed format, digest, or parcel validation. 中文：检查点格式、摘要或 Parcel 校验失败。 */
        INVALID_CHECKPOINT("invalid_checkpoint"),
        /** Private storage ownership, permissions, or links are unsafe. 中文：私有存储归属、权限或链接状态不安全。 */
        UNSAFE_STORAGE("unsafe_storage"),
        /** Exclusive checkpoint lock is held by another process. 中文：检查点独占文件锁正被其他进程占用。 */
        BUSY("busy"),
        /** Required framework service or runtime dependency is unavailable. 中文：系统服务或运行时依赖不可用。 */
        UNAVAILABLE("unavailable"),
        /** Underlying filesystem I/O error occurred. 中文：底层文件系统 I/O 发生错误。 */
        IO_ERROR("io_error");
        final String key;
        Status(String key) { this.key = key; }
    }

    /**
     * Typed checked exception carrying an allowlisted checkpoint {@link Status}.
     * 中文：携带白名单 {@link Status} 状态码的检查点受检异常。
     */
    public static final class Failure extends Exception {
        private static final long serialVersionUID = 1L;
        final Status status;
        /**
         * Creates a failure mapped to the specified allowlisted status.
         * 中文：创建映射到指定白名单状态码的异常实例。
         */
        public Failure(Status status) { this.status = status; }
    }

    /**
     * Factory creating a checkpoint {@link Backend} after request and Root validation succeed.
     * 中文：在请求与 Root 门禁校验通过后创建检查点 {@link Backend} 的工厂接口。
     */
    public interface Factory {
        /** Creates a checkpoint backend instance. 中文：创建检查点后端实例。 */
        Backend create() throws Exception;
    }
    /**
     * Execution backend handling validated checkpoint operations.
     * 中文：执行已校验检查点操作的后端接口。
     */
    public interface Backend {
        /** Executes the given checkpoint operation. 中文：执行指定的检查点操作。 */
        Result execute(Operation operation) throws Exception;
    }

    /**
     * Privacy-safe projection returned by a checkpoint backend before JSON serialization.
     * 中文：检查点后端返回的脱敏结果载体，仅包含状态、匹配标记与字节长度。
     */
    public static final class Result {
        final Status status;
        final Boolean configurationMatch;
        final Integer parcelBytes;
        /**
         * Creates a status-only result without match or parcel-size metadata.
         * 中文：创建仅包含状态码、不含匹配标记与字节长度的结果对象。
         */
        public Result(Status status) { this(status, null, null); }
        /**
         * Creates a result with status, optional configuration match flag, and optional parcel byte count.
         * 中文：创建包含状态码、可选配置匹配标记及可选 Parcel 字节数的结果对象。
         */
        public Result(Status status, Boolean configurationMatch, Integer parcelBytes) {
            this.status = status;
            this.configurationMatch = configurationMatch;
            this.parcelBytes = parcelBytes;
        }
    }

    /**
     * Immutable JSON-serializable response envelope containing only trusted literals and primitives.
     * 中文：仅包含受信任枚举字面量与基础类型的检查点响应封装对象。
     */
    public static final class Response {
        private final int executorUid;
        private final Operation operation;
        private Result result = new Result(Status.INVALID_REQUEST);
        private Response(int executorUid, Operation operation) {
            this.executorUid = executorUid;
            this.operation = operation;
        }
        /**
         * Serializes this response envelope as a schema-v1 JSON object string.
         * 中文：将当前响应封装序列化为 schema_version=1 的 JSON 对象字符串。
         */
        public String toJson() {
            return "{\"schema_version\":1,\"operation\":"
                    + (operation == null ? "null" : "\"" + operation.key + "\"")
                    + ",\"executor_uid\":" + executorUid + ",\"status\":\"" + result.status.key
                    + "\",\"configuration_match\":" + result.configurationMatch
                    + ",\"parcel_bytes\":" + result.parcelBytes + "}";
        }
    }

    /**
     * Validates the request, enforces Root (UID 0), invokes the backend, and returns a structured response.
     * 中文：校验请求格式并强制检查 Root（UID 0），调用后端执行后返回结构化脱敏响应。
     */
    public static Response execute(Map<String, ?> request, int executorUid, Factory factory) {
        if (executorUid < 0) throw new IllegalArgumentException("Invalid executor identity");
        Operation operation = request == null ? null : Operation.from(request.get("operation"));
        boolean valid = request != null && request.size() == 2
                && "mlo_checkpoint".equals(request.get("op")) && operation != null;
        Response response = new Response(executorUid, valid ? operation : null);
        if (!valid) return response;
        // No service, storage, build or boot lookup occurs before the Root gate.
        if (executorUid != 0) {
            response.result = new Result(Status.ROOT_REQUIRED);
            return response;
        }
        try {
            Backend backend = factory.create();
            if (backend == null) throw new Failure(Status.UNAVAILABLE);
            Result result = backend.execute(operation);
            if (!validResult(operation, result)) throw new Failure(Status.UNAVAILABLE);
            response.result = result;
        } catch (Throwable failure) {
            response.result = new Result(classify(failure));
        }
        return response;
    }

    private static boolean validResult(Operation operation, Result result) {
        if (result == null || result.status == null) return false;
        boolean bytes = result.parcelBytes != null && result.parcelBytes > 0
                && result.parcelBytes <= CheckpointRecord.MAX_PARCEL_BYTES;
        switch (result.status) {
            case CREATED: return operation == Operation.CREATE && bytes && Boolean.TRUE.equals(result.configurationMatch);
            case PRESENT: return operation == Operation.STATUS && bytes && result.configurationMatch == null;
            case CHECKED: return operation == Operation.CHECK && bytes && result.configurationMatch != null;
            case ABSENT: return operation != Operation.CREATE && result.parcelBytes == null && result.configurationMatch == null;
            case DISCARDED: return operation == Operation.DISCARD && result.parcelBytes == null && result.configurationMatch == null;
            case ALREADY_EXISTS: return operation == Operation.CREATE && result.parcelBytes == null && result.configurationMatch == null;
            default: return result.parcelBytes == null && result.configurationMatch == null
                    && result.status != Status.ROOT_REQUIRED && result.status != Status.INVALID_REQUEST;
        }
    }

    private static Status classify(Throwable failure) {
        while (failure instanceof InvocationTargetException && failure.getCause() != null
                && failure.getCause() != failure) failure = failure.getCause();
        if (failure instanceof Failure) return ((Failure) failure).status;
        if (failure instanceof IOException) return Status.IO_ERROR;
        return Status.UNAVAILABLE;
    }
}
