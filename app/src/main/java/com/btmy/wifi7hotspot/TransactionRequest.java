package com.btmy.wifi7hotspot;

/**
 * Explicit transaction operation and correlation ID; values are validated before shell construction.
 * 中文：显式配置事务操作与关联 ID 请求模型，所有字符串在构造 Shell 命令前均经严格校验。
 */
public final class TransactionRequest {
    /**
     * Validated transaction operation, optional prepare policy, and optional correlation UUID.
     * 中文：经过校验的事务操作名、可选的准备策略及可选的事务关联 UUID。
     */
    public final String operation, policy, id;
    /**
     * Creates and validates a transaction request for the given operation, policy, and correlation ID.
     * 中文：使用给定操作名、策略和关联 ID 创建并校验配置事务请求。
     */
    public TransactionRequest(String operation, String policy, String id) {
        this.operation = choice(operation, "prepare", "status", "apply", "restore", "discard");
        boolean identified = !"prepare".equals(operation) && !"status".equals(operation);
        if (identified ? !validId(id) : id != null) throw invalid();
        if ("prepare".equals(operation)) this.policy = choice(policy == null ? "keep" : policy, "keep", "enabled", "disabled");
        else { if (policy != null) throw invalid(); this.policy = null; }
        this.id = id;
    }
    /**
     * Builds the validated wifi7core config-transaction subcommand string.
     * 中文：构造经过参数校验的 wifi7core config-transaction 子命令字符串。
     */
    public String command() {
        return "config-transaction " + operation + (policy == null ? "" : " --auto-shutdown " + policy)
                + (id == null ? "" : " --transaction-id " + id) + " --json";
    }
    /**
     * Returns whether the given string is a lowercase canonical UUID accepted as a transaction ID.
     * 中文：判断给定字符串是否为受事务协议接受的小写规范 UUID。
     */
    public static boolean validId(String id) {
        return id != null && id.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    }
    static String choice(Object value, String... options) {
        for (String option : options) if (option.equals(value)) return option;
        throw invalid();
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("Invalid transaction request"); }
}
