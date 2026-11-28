package com.btmy.wifi7hotspot.binderbridge;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.util.Map;

/**
 * Strict Root-only JSON bridge protocol for saved auto-shutdown configuration transactions, never radio control.
 * 中文：仅限 Root（UID 0）调用的已保存自动关闭配置事务桥接协议，绝不触发射频或热点启停。
 */
public final class TransactionBridge {
    private TransactionBridge() {}

    /**
     * Supported configuration transaction bridge operations.
     * 中文：配置事务桥接支持的操作类型。
     */
    public enum Operation {
        /** Captures original/candidate snapshots and creates a journal. 中文：捕获原配置与候选配置并创建事务日志。 */
        PREPARE("prepare"),
        /** Observes the transaction phase and live configuration relation. 中文：查询事务阶段与现网配置关系。 */
        STATUS("status"),
        /** Dispatches the single-attempt candidate configuration write. 中文：派发单次候选配置写入。 */
        APPLY("apply"),
        /** Dispatches the single-attempt restore of the original configuration. 中文：派发单次原配置恢复写入。 */
        RESTORE("restore"),
        /** Removes the journal once live configuration matches original. 中文：在现网回归原配置后删除事务日志。 */
        DISCARD("discard");
        final String key;
        Operation(String key) { this.key = key; }
        static Operation from(Object value) {
            for (Operation op : values()) if (op.key.equals(value)) return op;
            return null;
        }
    }
    /**
     * Requested auto-shutdown policy target for {@link Operation#PREPARE}.
     * 中文：{@link Operation#PREPARE} 请求的目标自动关闭策略。
     */
    public enum AutoShutdown {
        /** Keep the current auto-shutdown setting unchanged. 中文：保持当前自动关闭开关不变。 */
        KEEP("keep"),
        /** Enable auto-shutdown in the candidate configuration. 中文：在候选配置中启用自动关闭。 */
        ENABLED("enabled"),
        /** Disable auto-shutdown in the candidate configuration. 中文：在候选配置中关闭自动关闭。 */
        DISABLED("disabled");
        final String key;
        AutoShutdown(String key) { this.key = key; }
        static AutoShutdown from(Object value) {
            for (AutoShutdown mode : values()) if (mode.key.equals(value)) return mode;
            return null;
        }
    }
    /**
     * Durable state-machine phases persisted in the private transaction journal.
     * 中文：持久化在私有事务日志中的状态机阶段枚举。
     */
    public enum Phase {
        /** Snapshots verified and journal published; no write attempted yet. 中文：已完成快照校验并落盘，尚未写入。 */
        PREPARED("prepared", 1),
        /** Write-ahead intent persisted before candidate write dispatch. 中文：候选配置写入前的预写意图阶段。 */
        APPLY_INTENT("apply_intent", 2),
        /** Candidate write accepted and verified by post-write readback. 中文：候选配置写入已接受并经回读确认。 */
        APPLIED("applied", 3),
        /** Write-ahead intent persisted before restore write dispatch. 中文：恢复原配置前的预写意图阶段。 */
        RESTORE_INTENT("restore_intent", 4),
        /** Original configuration confirmed present after restore. 中文：已确认现网恢复为原始配置。 */
        RESTORED("restored", 5),
        /** Candidate matched original identically; no configuration write needed. 中文：候选与原配置一致，无需写入。 */
        UNCHANGED("unchanged", 6);
        final String key;
        final int code;
        Phase(String key, int code) { this.key = key; this.code = code; }
        static Phase fromCode(int code) {
            for (Phase phase : values()) if (phase.code == code) return phase;
            return null;
        }
    }
    /**
     * Byte-exact comparison between the live framework configuration and the journaled snapshots.
     * 中文：系统当前配置与事务日志中原始/候选快照的逐字节比对关系。
     */
    public enum Relation {
        /** Live configuration matches only the original snapshot. 中文：现网配置仅匹配原始快照。 */
        ORIGINAL("original"),
        /** Live configuration matches only the candidate snapshot. 中文：现网配置仅匹配候选快照。 */
        CANDIDATE("candidate"),
        /** Original and candidate are identical and match live configuration. 中文：原始与候选一致且均匹配现网。 */
        BOTH("both"),
        /** Live configuration matches neither original nor candidate. 中文：现网配置既不匹配原始也不匹配候选。 */
        OTHER("other"),
        /** Live configuration relation was not sampled or could not be observed. 中文：未能采样或无法观测现网关系。 */
        UNKNOWN("unknown");
        final String key;
        Relation(String key) { this.key = key; }
    }
    /**
     * Allowlisted transaction bridge outcome status codes emitted in the JSON envelope.
     * 中文：事务桥接 JSON 响应中允许输出的状态码白名单枚举。
     */
    public enum Status {
        /** Transaction prepared and journal persisted. 中文：事务已准备完成并持久化日志。 */
        PREPARED("prepared"),
        /** Active transaction status observed. 中文：已观测当前活跃事务状态。 */
        OBSERVED("observed"),
        /** Candidate configuration applied and verified. 中文：候选配置已成功应用并经回读核验。 */
        APPLIED("applied"),
        /** Original configuration restored and verified. 中文：原始配置已成功恢复并经回读核验。 */
        RESTORED("restored"),
        /** Live configuration was already equal to original on restore. 中文：执行恢复时现网已处于原始配置。 */
        ALREADY_ORIGINAL("already_original"),
        /** Operation completed as a no-op because candidate equals original. 中文：候选与原配置一致，无需改动。 */
        NO_CHANGE("no_change"),
        /** Transaction journal safely discarded. 中文：事务日志已安全删除。 */
        DISCARDED("discarded"),
        /** No active transaction journal exists. 中文：当前不存在活跃的事务日志。 */
        ABSENT("absent"),
        /** Prepare refused because a transaction journal already exists. 中文：因已存在事务日志而拒绝重复准备。 */
        ALREADY_EXISTS("already_exists"),
        /** Concurrent external configuration or journal modification detected. 中文：检测到外部配置或日志并发冲突。 */
        CONFLICT("conflict"),
        /** Write outcome could not be confirmed; no automatic retry. 中文：写入结果未确认且严禁自动重试。 */
        UNCONFIRMED("unconfirmed"),
        /** Requested operation is not legal for the current journal phase. 中文：当前事务阶段不允许执行该操作。 */
        INVALID_PHASE("invalid_phase"),
        /** Caller UID is not Root (UID 0). 中文：调用方非 Root（UID 0），权限门禁拒绝。 */
        ROOT_REQUIRED("root_required"),
        /** Request payload failed strict schema validation. 中文：请求负载未通过严格格式校验。 */
        INVALID_REQUEST("invalid_request"),
        /** Journal belongs to a different OS build or boot session. 中文：事务日志不匹配当前构建或开机会话。 */
        INCOMPATIBLE_TRANSACTION("incompatible_transaction"),
        /** Journal failed format, digest, revision, or parcel checks. 中文：日志格式、摘要或 Parcel 校验失败。 */
        INVALID_JOURNAL("invalid_journal"),
        /** Private storage ownership, permissions, or links failed security checks. 中文：私有存储权限或链接不安全。 */
        UNSAFE_STORAGE("unsafe_storage"),
        /** Shared exclusive storage lock is held by another process. 中文：共享独占文件锁正被其他进程占用。 */
        BUSY("busy"),
        /** Required framework service or runtime capability is unavailable. 中文：系统服务或运行时能力不可用。 */
        UNAVAILABLE("unavailable"),
        /** Underlying filesystem I/O error occurred. 中文：底层文件系统 I/O 错误。 */
        IO_ERROR("io_error"),
        /** Provided {@code transaction_id} does not match the stored journal. 中文：传入的事务 ID 与日志不匹配。 */
        ID_MISMATCH("id_mismatch"),
        /** Framework returned {@code false} and configuration stayed unchanged. 中文：框架拒绝写入且未改动。 */
        WRITE_REJECTED("write_rejected");
        final String key;
        Status(String key) { this.key = key; }
    }
    /**
     * Typed checked exception carrying an allowlisted transaction {@link Status}.
     * 中文：携带白名单事务 {@link Status} 的受检异常。
     */
    public static final class Failure extends Exception {
        private static final long serialVersionUID = 1L;
        final Status status;
        /**
         * Creates a transaction failure carrying the given status code.
         * 中文：构造携带指定白名单状态码的事务异常。
         */
        public Failure(Status status) { this.status = status; }
    }
    /**
     * Factory creating a transaction {@link Backend} after request and Root validation pass.
     * 中文：在请求与 Root 门禁通过后创建事务 {@link Backend} 的工厂接口。
     */
    public interface Factory {
        /** Creates a transaction backend instance. 中文：创建事务后端实例。 */
        Backend create() throws Exception;
    }
    /**
     * Execution backend processing validated configuration transaction operations.
     * 中文：执行已校验配置事务操作的后端接口。
     */
    public interface Backend {
        /** Executes a transaction operation against the private journal and Wi-Fi service. 中文：执行单次事务操作。 */
        Result execute(Operation operation, AutoShutdown requested, String expectedId) throws Exception;
    }

    /**
     * Privacy-safe result projection; only allowlisted metadata from the private record can leave the bridge.
     * 中文：脱敏结果投影，仅允许私有事务记录中的白名单元数据输出到桥接层外部。
     */
    public static final class Result {
        final Status status;
        final TransactionRecord record;
        final Relation relation;
        final boolean writeAttempted;
        /**
         * Creates a status-only result with no record metadata and {@code writeAttempted = false}.
         * 中文：创建仅含状态码、无事务元数据且未尝试写入的结果对象。
         */
        public Result(Status status) { this(status, null, Relation.UNKNOWN, false); }
        /**
         * Creates a full transaction result carrying status, optional record metadata, relation, and write flag.
         * 中文：创建包含状态码、可选事务记录、配置比对关系与写尝试标记的完整结果对象。
         */
        public Result(Status status, TransactionRecord record, Relation relation, boolean writeAttempted) {
            this.status = status;
            this.record = record;
            this.relation = record == null ? Relation.UNKNOWN : relation;
            this.writeAttempted = writeAttempted;
        }
    }
    /**
     * Immutable JSON-serializable response envelope for schema-v1 configuration transactions.
     * 中文：schema_version=1 配置事务的不可变 JSON 响应封装对象。
     */
    public static final class Response {
        private final Operation operation;
        private final int uid;
        private Result result = new Result(Status.INVALID_REQUEST);
        Response(Operation operation, int uid) { this.operation = operation; this.uid = uid; }
        /**
         * Serializes this response envelope as a schema-v1 JSON object string.
         * 中文：将当前事务响应封装序列化为 schema_version=1 的 JSON 对象字符串。
         */
        public String toJson() {
            TransactionRecord record = result.record;
            return "{\"schema_version\":1,\"operation\":" + (operation == null ? "null" : "\"" + operation.key + "\"")
                    + ",\"executor_uid\":" + uid + ",\"status\":\"" + result.status.key
                    + "\",\"transaction_id\":" + (record == null ? "null" : "\"" + record.id() + "\"")
                    + ",\"phase\":" + (record == null ? "null" : "\"" + record.phase().key + "\"")
                    + ",\"configuration_relation\":\"" + result.relation.key
                    + "\",\"write_attempted\":" + result.writeAttempted
                    + ",\"idle_before\":" + (record == null ? "null" : record.idleBefore())
                    + ",\"idle_candidate\":" + (record == null ? "null" : record.idleCandidate())
                    + ",\"restore_supported\":true,\"activation_supported\":false}";
        }
    }

    /**
     * Validates request schema and Root (UID 0), invokes the backend, and returns a structured response.
     * 中文：校验请求格式与 Root（UID 0）身份，调用事务后端并返回结构化脱敏响应。
     */
    public static Response execute(Map<String, ?> request, int uid, Factory factory) {
        if (uid < 0) throw new IllegalArgumentException("Invalid executor identity");
        Operation operation = request == null ? null : Operation.from(request.get("operation"));
        AutoShutdown requested = request == null ? null : AutoShutdown.from(request.get("auto_shutdown"));
        String expectedId = request != null && request.get("transaction_id") instanceof String
                ? (String) request.get("transaction_id") : null;
        boolean valid = request != null && "config_transaction".equals(request.get("op")) && operation != null;
        if (valid) {
            switch (operation) {
                case PREPARE: valid = request.size() == 3 && requested != null; break;
                case STATUS: valid = request.size() == 2; break;
                default: valid = request.size() == 3 && TransactionRecord.validId(expectedId); break;
            }
        }
        Response response = new Response(valid ? operation : null, uid);
        if (!valid) return response;
        if (uid != 0) { response.result = new Result(Status.ROOT_REQUIRED); return response; }
        try {
            Backend backend = factory.create();
            if (backend == null) throw new Failure(Status.UNAVAILABLE);
            Result result = backend.execute(operation, requested, expectedId);
            if (result == null || result.status == null || result.relation == null
                    || (expectedId != null && result.record != null && !expectedId.equals(result.record.id())))
                throw new Failure(Status.UNAVAILABLE);
            response.result = result;
        } catch (Throwable failure) {
            response.result = new Result(classify(failure));
        }
        return response;
    }

    static Status classify(Throwable failure) {
        while (failure instanceof InvocationTargetException && failure.getCause() != null
                && failure.getCause() != failure) failure = failure.getCause();
        if (failure instanceof Failure) return ((Failure) failure).status;
        if (failure instanceof IOException) return Status.IO_ERROR;
        return Status.UNAVAILABLE;
    }
}
