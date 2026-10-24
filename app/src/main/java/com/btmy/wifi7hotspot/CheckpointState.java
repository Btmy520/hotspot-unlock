package com.btmy.wifi7hotspot;

/** Process-wide request ownership survives Activity recreation; evidence does not. */
public final class CheckpointState {
    public enum Status { IDLE, PREPARING, READING, READY, FAILED, EXPIRED }
    private long token, capturedAt;
    private boolean busy, submitted, valid;
    private PrivilegeState identity, visibleIdentity;
    private String operation;
    private Status status = Status.IDLE;
    private CheckpointReport report;
    public static boolean authorized(PrivilegeState value) { return value != null && value.isReady() && value.uid == 0; }
    public void observeIdentity(PrivilegeState current) {
        if (current == visibleIdentity) return;
        visibleIdentity = current;
        expire();
    }
    public long begin(PrivilegeState expected, boolean otherBusy, boolean foreground, String operation) {
        if (busy || otherBusy || !foreground || !authorized(expected)) throw new IllegalStateException("Checkpoint unavailable");
        CheckpointReport.command(operation);
        observeIdentity(expected);
        this.identity = expected;
        this.operation = operation;
        valid = true;
        busy = true;
        submitted = false;
        report = null;
        capturedAt = 0;
        status = Status.PREPARING;
        return ++token;
    }
    public boolean owns(long value) { return busy && token == value; }
    public boolean prepared(long value, PrivilegeState current, boolean foreground, boolean success) {
        if (!owns(value) || submitted) return false;
        observeIdentity(current);
        if (!success || !mayAccept(current, foreground)) {
            finish(!mayAccept(current, foreground) ? Status.EXPIRED : Status.FAILED);
            return false;
        }
        submitted = true;
        status = Status.READING;
        return true;
    }
    public boolean complete(long value, PrivilegeState current, boolean foreground, CheckpointReport result, int exitCode, long time) {
        if (!owns(value) || !submitted) return false;
        observeIdentity(current);
        if (!mayAccept(current, foreground)) finish(Status.EXPIRED);
        else if (result == null || !result.operation.equals(operation) || (result.successful() ? exitCode != 0 : exitCode != 1)) finish(Status.FAILED);
        else {
            report = result;
            capturedAt = Math.max(0, time);
            finish(Status.READY);
        }
        return true;
    }
    public boolean failed(long value, PrivilegeState current, boolean foreground) {
        if (!owns(value)) return false;
        observeIdentity(current);
        finish(mayAccept(current, foreground) ? Status.FAILED : Status.EXPIRED);
        return true;
    }
    private boolean mayAccept(PrivilegeState current, boolean foreground) { return valid && foreground && current == identity && authorized(current); }
    private void finish(Status next) { busy = false; status = next; }
    public void expire() {
        valid = false;
        report = null;
        capturedAt = 0;
        if (!busy && status != Status.IDLE) status = Status.EXPIRED;
    }
    public boolean isBusy() { return busy; }
    public Status status() { return status; }
    public CheckpointReport report() { return report; }
    public long capturedAtMs() { return capturedAt; }
}
