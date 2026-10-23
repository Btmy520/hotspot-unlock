package com.btmy.wifi7hotspot;

/** Process-local ownership. Background/identity changes expire evidence without releasing running work. */
public final class MloDiagnosticsState {
    public enum Status { IDLE, PREPARING, READING, READY, FAILED, EXPIRED }
    private long token;
    private PrivilegeState identity, visibleIdentity;
    private boolean busy, submitted, valid;
    private Status status = Status.IDLE;
    private MloDiagnosticsReport report;
    private long capturedAt;
    public static boolean authorized(PrivilegeState value) { return value != null && value.isReady() && value.uid == 0; }
    public void observeIdentity(PrivilegeState current) {
        if (visibleIdentity == current) return;
        visibleIdentity = current;
        expire();
    }
    public long begin(PrivilegeState expected, boolean otherBusy, boolean foreground) {
        if (busy || otherBusy || !foreground || !authorized(expected)) throw new IllegalStateException("Diagnostic unavailable");
        observeIdentity(expected);
        identity = expected;
        valid = true;
        busy = true;
        submitted = false;
        report = null;
        capturedAt = 0;
        status = Status.PREPARING;
        return ++token;
    }
    public boolean owns(long request) { return busy && token == request; }
    public boolean prepared(long request, PrivilegeState current, boolean foreground, boolean success) {
        if (!owns(request) || submitted) return false;
        observeIdentity(current);
        if (!success || !mayAccept(current, foreground)) {
            finishInternal(!mayAccept(current, foreground) ? Status.EXPIRED : Status.FAILED);
            return false;
        }
        submitted = true;
        status = Status.READING;
        return true;
    }
    public boolean complete(long request, PrivilegeState current, boolean foreground,
            MloDiagnosticsReport result, int exitCode, long time) {
        if (!owns(request) || !submitted) return false;
        observeIdentity(current);
        if (!mayAccept(current, foreground)) finishInternal(Status.EXPIRED);
        else if (exitCode != 0 || result == null || !result.matchesRootExecutor(identity.uid)) finishInternal(Status.FAILED);
        else {
            report = result;
            capturedAt = Math.max(0, time);
            finishInternal(Status.READY);
        }
        return true;
    }
    public boolean failed(long request, PrivilegeState current, boolean foreground) {
        if (!owns(request)) return false;
        observeIdentity(current);
        finishInternal(mayAccept(current, foreground) ? Status.FAILED : Status.EXPIRED);
        return true;
    }
    private boolean mayAccept(PrivilegeState current, boolean foreground) {
        return valid && current == identity && authorized(current) && foreground;
    }
    private void finishInternal(Status next) { busy = false; status = next; }
    public void expire() {
        valid = false;
        report = null;
        capturedAt = 0;
        if (!busy && status != Status.IDLE) status = Status.EXPIRED;
    }
    public boolean isBusy() { return busy; }
    public Status status() { return status; }
    public MloDiagnosticsReport report() { return report; }
    public long capturedAtMs() { return capturedAt; }
}
