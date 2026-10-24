package com.btmy.wifi7hotspot;

/** Main-thread state for one manual query; expired results cannot revive a capability snapshot. */
public final class CapabilityQueryState {
    public enum Status { IDLE, RUNNING, READY, FAILED, EXPIRED }
    private long generation;
    private Object identity;
    private boolean inFlight;
    private boolean valid;
    private Status status = Status.IDLE;
    private CapabilityReport report;
    private long capturedAtMs;

    public long begin(Object expectedIdentity) {
        if (inFlight || expectedIdentity == null) throw new IllegalStateException("Query already active or identity missing");
        generation++;
        identity = expectedIdentity;
        inFlight = true;
        valid = true;
        report = null;
        status = Status.RUNNING;
        return generation;
    }

    public boolean mayContinue(long request, Object currentIdentity, boolean foreground) {
        return inFlight && valid && request == generation && currentIdentity == identity && foreground;
    }

    /** Releases the request even after backgrounding, but only accepts current foreground evidence. */
    public boolean finish(long request, Object currentIdentity, boolean foreground,
            CapabilityReport result, long capturedAt) {
        if (!inFlight || request != generation) return false;
        boolean accept = mayContinue(request, currentIdentity, foreground);
        inFlight = false;
        report = accept ? result : null;
        capturedAtMs = report == null ? 0 : capturedAt;
        status = !accept ? Status.EXPIRED : report == null ? Status.FAILED : Status.READY;
        return true;
    }

    /** Backgrounding clears the visible sample without releasing an executing command. */
    public void expire() {
        valid = false;
        report = null;
        capturedAtMs = 0;
        if (status != Status.IDLE) status = Status.EXPIRED;
    }

    /** A new privilege session or destroyed activity revokes every old request. */
    public void reset() {
        generation++;
        identity = null;
        inFlight = false;
        valid = false;
        report = null;
        capturedAtMs = 0;
        status = Status.IDLE;
    }

    public boolean isBusy() { return inFlight; }
    public Status status() { return status; }
    public CapabilityReport report() { return report; }
    public long capturedAtMs() { return capturedAtMs; }
}
