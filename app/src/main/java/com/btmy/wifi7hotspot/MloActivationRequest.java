package com.btmy.wifi7hotspot;

/** Fixed-action request for the root-private MLO control script; no user text. */
public final class MloActivationRequest {
    public enum Action {
        START("start", 120000L),
        STOP("stop", 60000L),
        STATUS("status", 30000L);

        final String key;
        final long timeoutMs;

        Action(String key, long timeoutMs) {
            this.key = key;
            this.timeoutMs = timeoutMs;
        }
    }

    public static final String SCRIPT = "/data/adb/hu-mlo/mlo-control.sh";
    public final Action action;

    public MloActivationRequest(Action action) {
        if (action == null) throw new IllegalArgumentException("Missing MLO action");
        this.action = action;
    }

    /** Only a fixed script path and enum key can reach the root shell. */
    public String command() {
        return SCRIPT + " " + action.key;
    }

    public long timeoutMs() {
        return action.timeoutMs;
    }
}
