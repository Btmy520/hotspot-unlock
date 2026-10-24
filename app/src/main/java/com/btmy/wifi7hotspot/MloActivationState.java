package com.btmy.wifi7hotspot;

/** Process-wide ownership of one root-only MLO action; evidence expires with the Activity. */
public final class MloActivationState {
    public enum Status { IDLE, PREPARING, RUNNING, READY, FAILED, EXPIRED }

    private long token, capturedAt;
    private boolean busy, submitted, valid;
    private PrivilegeState identity, visibleIdentity;
    private MloActivationRequest.Action action;
    private Status status = Status.IDLE;
    private MloActivationReport report;

    /** MLO control requires a verified direct-root channel, not a UID-0 Shizuku read. */
    public static boolean authorized(PrivilegeState value) {
        return value != null && value.canUseMloActivation();
    }

    public void observeIdentity(PrivilegeState current) {
        if (current == visibleIdentity) return;
        visibleIdentity = current;
        expire();
    }

    public long begin(PrivilegeState expected, boolean otherBusy, boolean foreground, MloActivationRequest.Action action) {
        if (busy || otherBusy || !foreground || !authorized(expected) || action == null) {
            throw new IllegalStateException("MLO activation unavailable");
        }
        observeIdentity(expected);
        this.identity = expected;
        this.action = action;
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
        status = Status.RUNNING;
        return true;
    }

    public boolean complete(long value, PrivilegeState current, boolean foreground,
            MloActivationReport result, int exitCode, long time) {
        if (!owns(value) || !submitted) return false;
        observeIdentity(current);
        if (!mayAccept(current, foreground)) {
            finish(Status.EXPIRED);
        } else if (result == null || !result.matches(action)
                || (result.successful() ? exitCode != 0 : exitCode != 1)) {
            finish(Status.FAILED);
        } else {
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

    private boolean mayAccept(PrivilegeState current, boolean foreground) {
        return valid && foreground && current == identity && authorized(current);
    }

    private void finish(Status next) {
        busy = false;
        status = next;
    }

    public void expire() {
        valid = false;
        report = null;
        capturedAt = 0;
        if (!busy && status != Status.IDLE) status = Status.EXPIRED;
    }

    public boolean isBusy() { return busy; }
    public Status status() { return status; }
    public MloActivationReport report() { return report; }
    public long capturedAtMs() { return capturedAt; }
}
