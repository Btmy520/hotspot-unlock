package com.btmy.wifi7hotspot;

/**
 * Product-supported idle-timeout write rules. Readbacks may contain larger historical values.
 * 中文：产品支持的空闲关闭超时写入规则与预设值；回读结果可能包含更大的历史配置值。
 */
public final class IdleTimeoutDuration {
    /** Minimum explicit idle-timeout duration in milliseconds (1 minute). 中文：最小显式空闲超时（1 分钟，单位毫秒）。 */
    public static final long MIN_EXPLICIT_MS = 60000L;
    /** Maximum explicit idle-timeout duration in milliseconds (24 hours). 中文：最大显式空闲超时（24 小时，单位毫秒）。 */
    public static final long MAX_EXPLICIT_MS = 86400000L;
    /**
     * UI draft choices for idle-timeout duration ({@code KEEP}, {@code SYSTEM_DEFAULT},
     * {@code ONE_MINUTE}, {@code TEN_MINUTES}, {@code THIRTY_MINUTES}, {@code SIXTY_MINUTES}).
     * 中文：空闲超时时长的界面草稿选项（保持不变、系统默认、1/10/30/60 分钟）。
     */
    public enum Draft {
        KEEP(null), SYSTEM_DEFAULT(-1L), ONE_MINUTE(60000L), TEN_MINUTES(600000L),
        THIRTY_MINUTES(1800000L), SIXTY_MINUTES(3600000L);
        /**
         * Timeout value in milliseconds, {@code -1} for system default, or {@code null} to keep.
         * 中文：超时毫秒值，{@code -1} 表示系统默认，{@code null} 表示保持当前值。
         */
        public final Long timeoutMs;
        Draft(Long timeoutMs) { this.timeoutMs = timeoutMs; }
    }
    private IdleTimeoutDuration() {}
    /**
     * Returns whether a requested timeout value is {@code null}, {@code -1}, or within explicit bounds.
     * 中文：校验请求的超时值是否为 {@code null}、{@code -1}（系统默认）或处于允许的显式范围内。
     */
    public static boolean validRequest(Long value) {
        return value == null || value == -1 || value >= MIN_EXPLICIT_MS && value <= MAX_EXPLICIT_MS;
    }
    /**
     * Builds {@code wifi7core} idle-timeout arguments; {@code null} omits the timeout option rather than
     * substituting the system-default sentinel.
     * 中文：构造 {@code wifi7core} 空闲超时子命令参数；{@code null} 会刻意省略时长参数，绝不替换为默认值哨兵。
     */
    public static String arguments(Boolean enabled, Long timeoutMs) {
        if (!validRequest(timeoutMs) || enabled == null && timeoutMs != null) throw new IllegalArgumentException("Invalid timeout request");
        if (enabled == null) return "idle-timeout status --json";
        return "idle-timeout set --enabled " + enabled
                + (timeoutMs == null ? "" : " --timeout-ms " + timeoutMs) + " --json";
    }
}
