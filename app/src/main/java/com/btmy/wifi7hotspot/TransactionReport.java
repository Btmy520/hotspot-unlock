package com.btmy.wifi7hotspot;

import java.util.Map;

/**
 * Saved-idle configuration transaction evidence. Phase, live comparison, and write attempt are distinct.
 * 中文：保存的空闲超时配置事务证据模型；事务阶段、当前配置关系与本次写入尝试彼此独立。
 */
public final class TransactionReport {
    /**
     * Transaction operation, outcome status, optional UUID, journal phase, and configuration relation.
     * 中文：事务操作名、执行结果状态、可选事务 UUID、日志阶段及当前配置对比关系。
     */
    public final String operation, status, id, phase, relation;
    /** Observed executor UID reported by the transaction command. 中文：事务命令上报的执行者 UID。 */
    public final int executorUid;
    /**
     * Whether this call attempted a configuration write; null means dispatch occurred with unknown outcome.
     * 中文：本次调用是否尝试写入配置；为 null 表示已派发但未返回可信的写入结果。
     */
    public final Boolean writeAttempted;
    /**
     * Recorded auto-shutdown flag before the transaction and the candidate target value, or null.
     * 中文：事务前记录的空闲自动关闭开关值与候选目标值，无记录时为 null。
     */
    public final Boolean idleBefore, idleCandidate;
    private TransactionReport(Map<String, Object> values) {
        if (values.size() != 12 || number(values.get("schema_version")) != 1
                || !Boolean.TRUE.equals(values.get("restore_supported"))
                || !Boolean.FALSE.equals(values.get("activation_supported"))) throw invalid();
        operation = TransactionRequest.choice(values.get("operation"), "prepare", "status", "apply", "restore", "discard");
        status = TransactionRequest.choice(values.get("status"), "prepared", "observed", "applied", "restored", "already_original",
                "no_change", "discarded", "absent", "already_exists", "conflict", "unconfirmed", "invalid_phase", "root_required",
                "local_execution_required", "invalid_request", "incompatible_transaction", "invalid_journal", "unsafe_storage", "busy",
                "unavailable", "io_error", "invalid_response", "id_mismatch", "write_rejected");
        executorUid = number(values.get("executor_uid"));
        if (!values.containsKey("write_attempted") || values.get("write_attempted") != null
                && !(values.get("write_attempted") instanceof Boolean)) throw invalid();
        writeAttempted = (Boolean) values.get("write_attempted");
        relation = TransactionRequest.choice(values.get("configuration_relation"), "original", "candidate", "both", "other", "unknown");
        for (String key : new String[]{"transaction_id", "phase", "idle_before", "idle_candidate"}) if (!values.containsKey(key)) throw invalid();
        Object rawId = values.get("transaction_id"), rawPhase = values.get("phase");
        if (rawId == null) {
            if (rawPhase != null || values.get("idle_before") != null || values.get("idle_candidate") != null || !"unknown".equals(relation)) throw invalid();
            id = null; phase = null; idleBefore = null; idleCandidate = null;
        } else {
            if (!(rawId instanceof String) || !TransactionRequest.validId((String) rawId)
                    || !(values.get("idle_before") instanceof Boolean) || !(values.get("idle_candidate") instanceof Boolean)) throw invalid();
            id = (String) rawId;
            phase = TransactionRequest.choice(rawPhase, "prepared", "apply_intent", "applied", "restore_intent", "restored", "unchanged");
            idleBefore = (Boolean) values.get("idle_before"); idleCandidate = (Boolean) values.get("idle_candidate");
            boolean same = idleBefore.equals(idleCandidate);
            if (same && ("original".equals(relation) || "candidate".equals(relation)) || !same && "both".equals(relation)) throw invalid();
            if ("unchanged".equals(phase) && !same) throw invalid();
            if (same && !"prepared".equals(phase) && !"unchanged".equals(phase)) throw invalid();
        }
        if ("root_required".equals(status)) { if (executorUid == 0) throw invalid(); }
        else if (!"local_execution_required".equals(status) && executorUid != 0) throw invalid();
        if ((executorUid != 0 || "root_required".equals(status) || "local_execution_required".equals(status))
                && (id != null || !Boolean.FALSE.equals(writeAttempted))) throw invalid();
        if (!Boolean.FALSE.equals(writeAttempted) && !"apply".equals(operation) && !"restore".equals(operation)) throw invalid();
        if (writeAttempted == null && (id != null || !("io_error".equals(status) || "invalid_response".equals(status)))) throw invalid();
        validateOutcome();
    }
    private void validateOutcome() {
        switch (status) {
            case "prepared": require("prepare", "prepared", false); if (!original()) throw invalid(); break;
            case "observed":
                if (!"status".equals(operation) || id == null || "unknown".equals(relation)
                        || !Boolean.FALSE.equals(writeAttempted)) throw invalid(); break;
            case "applied": require("apply", "applied", true); if (!"candidate".equals(relation)) throw invalid(); break;
            case "restored": require("restore", "restored", true); if (!"original".equals(relation)) throw invalid(); break;
            case "already_original": require("restore", "restored", false); if (!"original".equals(relation)) throw invalid(); break;
            case "no_change":
                if (!"apply".equals(operation) && !"restore".equals(operation)) throw invalid();
                if (id == null || !"unchanged".equals(phase) || !"both".equals(relation) || !Boolean.FALSE.equals(writeAttempted)) throw invalid(); break;
            case "discarded": if (!"discard".equals(operation) || id == null || !original() || !Boolean.FALSE.equals(writeAttempted)) throw invalid(); break;
            case "absent": if (!"status".equals(operation) || id != null || !Boolean.FALSE.equals(writeAttempted)) throw invalid(); break;
            case "already_exists": if (!"prepare".equals(operation) || !Boolean.FALSE.equals(writeAttempted)) throw invalid(); break;
            case "id_mismatch":
                if ("prepare".equals(operation) || "status".equals(operation) || id != null
                        || !Boolean.FALSE.equals(writeAttempted)) throw invalid(); break;
            case "invalid_request":
            case "local_execution_required":
                if (id != null || !Boolean.FALSE.equals(writeAttempted)) throw invalid(); break;
            case "incompatible_transaction":
            case "busy": if (!Boolean.FALSE.equals(writeAttempted)) throw invalid(); break;
            case "conflict":
                if ("status".equals(operation) || Boolean.TRUE.equals(writeAttempted) && id != null) throw invalid(); break;
            case "invalid_phase":
                if (!writesConfiguration() || !Boolean.FALSE.equals(writeAttempted)
                        || id != null && ("apply".equals(operation) == "prepared".equals(phase))) throw invalid(); break;
            case "unconfirmed":
                if (!writesConfiguration() || id != null && !("apply_intent".equals(phase) || "restore_intent".equals(phase)
                        || "restore".equals(operation) && "restored".equals(phase)
                        && "candidate".equals(relation) && Boolean.FALSE.equals(writeAttempted))) throw invalid(); break;
            case "write_rejected":
                if (id == null || !Boolean.TRUE.equals(writeAttempted)
                        || !("apply".equals(operation) && "apply_intent".equals(phase) && "original".equals(relation)
                        || "restore".equals(operation) && "restore_intent".equals(phase) && "candidate".equals(relation))) throw invalid(); break;
            default: break;
        }
    }
    private boolean writesConfiguration() { return "apply".equals(operation) || "restore".equals(operation); }
    private void require(String expectedOperation, String expectedPhase, boolean wrote) {
        if (!expectedOperation.equals(operation) || !expectedPhase.equals(phase) || id == null || !Boolean.valueOf(wrote).equals(writeAttempted)) throw invalid();
    }
    /**
     * Parses and validates a raw flat JSON string into a {@link TransactionReport}.
     * 中文：将原始扁平 JSON 字符串解析并校验为 {@link TransactionReport}。
     */
    public static TransactionReport parse(String raw) { return new TransactionReport(FlatReportJson.parse(raw)); }
    /**
     * Returns whether the transaction status represents a successful outcome.
     * 中文：返回事务结果状态是否代表操作成功。
     */
    public boolean successful() {
        return "prepared".equals(status) || "observed".equals(status) || "applied".equals(status) || "restored".equals(status)
                || "already_original".equals(status) || "no_change".equals(status) || "discarded".equals(status) || "absent".equals(status);
    }
    /**
     * Returns whether this report matches the requested operation, ID, and prepare policy.
     * 中文：判断该报告是否与请求的操作类型、事务 ID 及准备策略一致。
     */
    public boolean matches(TransactionRequest request) {
        if (!operation.equals(request.operation) || request.id != null && id != null && !id.equals(request.id)) return false;
        if ("prepared".equals(status)) {
            if ("keep".equals(request.policy)) return idleBefore.equals(idleCandidate);
            return idleCandidate.equals("enabled".equals(request.policy));
        }
        return true;
    }
    private boolean original() { return "original".equals(relation) || "both".equals(relation); }
    /**
     * Returns whether an active (non-discarded) transaction journal record exists.
     * 中文：返回当前是否存在有效（未被丢弃）的事务日志记录。
     */
    public boolean hasRecord() { return id != null && !"discarded".equals(status); }
    /**
     * Returns whether the current prepared transaction record is eligible for apply.
     * 中文：返回当前已准备的事务记录是否满足执行应用（apply）的条件。
     */
    public boolean canApply() { return successful() && hasRecord() && "prepared".equals(phase) && original(); }
    /**
     * Returns whether the current transaction record is eligible for restoration.
     * 中文：返回当前事务记录是否满足执行恢复（restore）的条件。
     */
    public boolean canRestore() {
        return successful() && hasRecord() && !"prepared".equals(phase)
                && (original() || "applied".equals(phase) && "candidate".equals(relation));
    }
    /**
     * Returns whether the current transaction record can be safely discarded.
     * 中文：返回当前事务记录是否可安全丢弃（discard）。
     */
    public boolean canDiscard() { return successful() && hasRecord() && original(); }
    /**
     * Serializes this report into canonical whitelisted JSON for clipboard export.
     * 中文：将本报告序列化为用于剪贴板导出的规范白名单 JSON 字符串。
     */
    public String toJson() {
        return "{\"schema_version\":1,\"operation\":\"" + operation + "\",\"executor_uid\":" + executorUid
                + ",\"status\":\"" + status + "\",\"transaction_id\":" + quoted(id) + ",\"phase\":" + quoted(phase)
                + ",\"configuration_relation\":\"" + relation + "\",\"write_attempted\":" + writeAttempted
                + ",\"idle_before\":" + idleBefore + ",\"idle_candidate\":" + idleCandidate
                + ",\"restore_supported\":true,\"activation_supported\":false}";
    }
    private static String quoted(String value) { return value == null ? "null" : "\"" + value + "\""; }
    private static int number(Object value) {
        if (!(value instanceof Long) || (Long) value < 0 || (Long) value > Integer.MAX_VALUE) throw invalid();
        return ((Long) value).intValue();
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("Invalid transaction report"); }
}
