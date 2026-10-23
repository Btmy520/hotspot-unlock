package com.btmy.wifi7hotspot;

/** Product-supported timeout writes. Readbacks may contain larger historical values. */
public final class IdleTimeoutDuration {
    public static final long MIN_EXPLICIT_MS = 60000L;
    public static final long MAX_EXPLICIT_MS = 86400000L;
    public enum Draft {
        KEEP(null), SYSTEM_DEFAULT(-1L), ONE_MINUTE(60000L), TEN_MINUTES(600000L),
        THIRTY_MINUTES(1800000L), SIXTY_MINUTES(3600000L);
        public final Long timeoutMs;
        Draft(Long timeoutMs) { this.timeoutMs = timeoutMs; }
    }
    private IdleTimeoutDuration() {}
    public static boolean validRequest(Long value) {
        return value == null || value == -1 || value >= MIN_EXPLICIT_MS && value <= MAX_EXPLICIT_MS;
    }
    /** Null deliberately omits the option; it must never become the default sentinel. */
    public static String arguments(Boolean enabled, Long timeoutMs) {
        if (!validRequest(timeoutMs) || enabled == null && timeoutMs != null) throw new IllegalArgumentException("Invalid timeout request");
        if (enabled == null) return "idle-timeout status --json";
        return "idle-timeout set --enabled " + enabled
                + (timeoutMs == null ? "" : " --timeout-ms " + timeoutMs) + " --json";
    }
}
