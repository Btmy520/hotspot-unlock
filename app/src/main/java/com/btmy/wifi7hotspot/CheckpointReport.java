package com.btmy.wifi7hotspot;

import java.util.Map;

/**
 * Flat, strict wire contract for checkpoint reports. No configuration content or raw error can be exported.
 * 中文：检查点报告的严格扁平协议模型，绝不导出配置明文内容或原始错误文本。
 */
public final class CheckpointReport {
    /**
     * Validated checkpoint operation name, outcome status, and control-channel probe status.
     * 中文：经校验的检查点操作名（{@code operation}）、结果状态（{@code status}）与控制通道状态（{@code controlStatus}）。
     */
    public final String operation, status, controlStatus;
    /** Executor UID reported by the core command. 中文：核心命令上报的执行者 UID。 */
    public final int executorUid;
    /**
     * Serialized checkpoint parcel size in bytes, or {@code null} when absent.
     * 中文：检查点序列化数据的字节长度，无检查点时为 {@code null}。
     */
    public final Integer parcelBytes;
    /**
     * Whether the live configuration matches the saved checkpoint, or {@code null} when unchecked.
     * 中文：当前配置是否与已保存检查点一致，未执行比对时为 {@code null}。
     */
    public final Boolean configurationMatch;

    private CheckpointReport(Map<String, Object> values) {
        if (values.size() != 9 || integer(values.get("schema_version"), 1, 1) != 1
                || !Boolean.FALSE.equals(values.get("restore_supported"))
                || !Boolean.FALSE.equals(values.get("activation_supported"))) throw invalid();
        operation = operation(values.get("operation"));
        executorUid = integer(values.get("executor_uid"), 0, Integer.MAX_VALUE);
        status = choice(values.get("status"), "created", "present", "absent", "checked", "discarded", "already_exists",
                "root_required", "local_execution_required", "invalid_request", "incompatible_checkpoint",
                "invalid_checkpoint", "unsafe_storage", "busy", "unavailable", "io_error", "invalid_response");
        controlStatus = choice(values.get("control_status"), "not_checked", "responsive", "unavailable", "timed_out", "invalid_response", "io_error");
        if (!values.containsKey("configuration_match") || !values.containsKey("parcel_bytes")) throw invalid();
        Object match = values.get("configuration_match"), size = values.get("parcel_bytes");
        if (match != null && !(match instanceof Boolean)) throw invalid();
        configurationMatch = (Boolean) match;
        parcelBytes = size == null ? null : integer(size, 1, 65536);
        boolean hasParcel = "created".equals(status) || "present".equals(status) || "checked".equals(status);
        if (hasParcel != (parcelBytes != null)) throw invalid();
        if ("created".equals(status)) {
            if (!"create".equals(operation) || !Boolean.TRUE.equals(configurationMatch)) throw invalid();
        } else if ("checked".equals(status)) {
            if (!"check".equals(operation) || configurationMatch == null) throw invalid();
        } else if (configurationMatch != null) throw invalid();
        if ("present".equals(status) && !"status".equals(operation)
                || "discarded".equals(status) && !"discard".equals(operation)
                || "already_exists".equals(status) && !"create".equals(operation)
                || "absent".equals(status) && "create".equals(operation)) throw invalid();
        if ("root_required".equals(status)) {
            if (executorUid == 0) throw invalid();
        } else if (!"local_execution_required".equals(status) && executorUid != 0) throw invalid();
        if ((!"status".equals(operation) || executorUid != 0 || "local_execution_required".equals(status))
                && !"not_checked".equals(controlStatus)) throw invalid();
    }

    /** Parses and validates a strict flat JSON checkpoint report. 中文：解析并校验严格扁平 JSON 格式的检查点报告。 */
    public static CheckpointReport parse(String raw) {
        return new CheckpointReport(FlatReportJson.parse(raw));
    }
    /** Validates and returns an allowlisted checkpoint operation name. 中文：校验并返回白名单内的检查点操作名。 */
    public static String operation(Object value) { return choice(value, "create", "status", "check", "discard"); }
    /**
     * Builds the {@code wifi7core} subcommand arguments for a checkpoint operation.
     * 中文：构造指定检查点操作对应的 {@code wifi7core} 子命令参数。
     */
    public static String command(String operation) { return "mlo-checkpoint " + operation(operation) + " --json"; }
    /**
     * Returns whether the report status represents a normal completed checkpoint operation.
     * 中文：返回该报告状态是否表示检查点操作正常完成。
     */
    public boolean successful() {
        return "created".equals(status) || "present".equals(status) || "absent".equals(status)
                || "checked".equals(status) || "discarded".equals(status);
    }
    /**
     * Serializes this validated report back into its strict allowlisted JSON representation.
     * 中文：将当前已校验的检查点报告重新序列化为严格白名单 JSON 字符串。
     */
    public String toJson() {
        return "{\"schema_version\":1,\"operation\":\"" + operation + "\",\"executor_uid\":" + executorUid
                + ",\"status\":\"" + status + "\",\"configuration_match\":" + configurationMatch
                + ",\"parcel_bytes\":" + parcelBytes + ",\"control_status\":\"" + controlStatus
                + "\",\"restore_supported\":false,\"activation_supported\":false}";
    }
    private static int integer(Object value, int min, int max) {
        if (!(value instanceof Long)) throw invalid();
        long number = (Long) value;
        if (number < min || number > max) throw invalid();
        return (int) number;
    }
    private static String choice(Object value, String... choices) {
        for (String choice : choices) if (choice.equals(value)) return choice;
        throw invalid();
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("Invalid checkpoint response"); }
}
