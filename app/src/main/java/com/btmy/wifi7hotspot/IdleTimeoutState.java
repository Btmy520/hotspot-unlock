package com.btmy.wifi7hotspot;

/** Process-local manual request ownership, three-state draft, and independently expiring samples. */
public final class IdleTimeoutState {
    public enum Result { IDLE, PREPARING, RUNNING, REPORT, PREPARATION_FAILED, UNCONFIRMED, QUERY_FAILED, EXPIRED }
    private long token;
    private long sampleEpoch;
    private long requestEpoch;
    private PrivilegeState identity;
    private PrivilegeState visibleIdentity;
    private boolean busy;
    private boolean submitted;
    private boolean identityLost;
    private Boolean requested;
    private Long requestedTimeout;
    private IdleTimeoutDuration.Draft durationDraft = IdleTimeoutDuration.Draft.KEEP;
    private Boolean draft;
    private boolean draftEdited;
    private Result result = Result.IDLE;
    private IdleTimeoutReport lastReport;
    private IdleTimeoutReport snapshot;
    private long startedAt;
    private long finishedAt;

    public static boolean authorized(PrivilegeState privilege) {
        return privilege != null && privilege.isReady()
                && (privilege.uid == PrivilegeState.ROOT_UID || privilege.uid == PrivilegeState.SHELL_UID);
    }
    public long begin(PrivilegeState expected, boolean otherBusy, Boolean selected, long now) {
        return begin(expected, otherBusy, selected, null, now);
    }
    public long begin(PrivilegeState expected, boolean otherBusy, Boolean selected, Long timeoutMs, long now) {
        if (!IdleTimeoutDuration.validRequest(timeoutMs) || selected == null && timeoutMs != null)
            throw new IllegalArgumentException("Invalid timeout request");
        if (busy || otherBusy || !authorized(expected)) throw new IllegalStateException("Idle-timeout request unavailable");
        observeIdentity(expected);
        token++;
        identity = expected;
        requested = selected;
        requestedTimeout = timeoutMs;
        requestEpoch = ++sampleEpoch;
        snapshot = null;
        lastReport = null;
        identityLost = false;
        busy = true;
        submitted = false;
        result = Result.PREPARING;
        startedAt = now;
        finishedAt = now;
        return token;
    }
    public boolean owns(long request) { return busy && request == token; }
    public boolean prepared(long request, PrivilegeState current, boolean success, long now) {
        if (!owns(request) || submitted) return false;
        observeIdentity(current);
        if (!success || identityLost || (requested == null && requestEpoch != sampleEpoch)) {
            result = !success || identityLost ? Result.PREPARATION_FAILED : Result.EXPIRED;
            finish(now);
            return false;
        }
        submitted = true;
        result = Result.RUNNING;
        return true;
    }
    public boolean complete(long request, PrivilegeState current, IdleTimeoutReport report, int exitCode, long now) {
        if (!owns(request) || !submitted) return false;
        observeIdentity(current);
        if (identityLost || report == null || !report.matchesRequest(requested, requestedTimeout, identity.uid, exitCode)) {
            result = requested == null ? Result.QUERY_FAILED : submitted ? Result.UNCONFIRMED : Result.PREPARATION_FAILED;
        } else {
            lastReport = report;
            result = Result.REPORT;
            if (requestEpoch == sampleEpoch) {
                snapshot = report;
                if (report.savedEnabled != null && (!draftEdited || (requested != null && report.isSuccess()))) {
                    draft = report.savedEnabled;
                    draftEdited = false;
                }
            }
        }
        finish(now);
        return true;
    }
    public boolean failed(long request, PrivilegeState current, long now) {
        if (!owns(request)) return false;
        if (!submitted) {
            observeIdentity(current);
            result = Result.PREPARATION_FAILED;
            finish(now);
            return true;
        }
        return complete(request, current, null, -1, now);
    }
    private void finish(long now) { busy = false; finishedAt = Math.max(startedAt, now); }
    public void observeIdentity(PrivilegeState current) {
        if (visibleIdentity == current) return;
        visibleIdentity = current;
        expireSnapshots();
        draft = null;
        durationDraft = IdleTimeoutDuration.Draft.KEEP;
        draftEdited = false;
        if (busy && identity != current) identityLost = true;
    }
    /** Does not cancel a submitted save or release the in-flight process lock. */
    public void expireSnapshots() { sampleEpoch++; snapshot = null; }
    public void selectDraft(boolean enabled) {
        if (busy) return;
        draft = enabled;
        draftEdited = true;
    }
    public void selectDuration(IdleTimeoutDuration.Draft selected) {
        if (!busy && selected != null) durationDraft = selected;
    }
    public IdleTimeoutDuration.Draft durationDraft() { return durationDraft; }
    public Long requestedTimeout() { return requestedTimeout; }
    public boolean isBusy() { return busy; }
    public Boolean draft() { return draft; }
    public Boolean requested() { return requested; }
    public Result result() { return result; }
    public IdleTimeoutReport lastReport() { return lastReport; }
    public IdleTimeoutReport snapshot() { return snapshot; }
    public long elapsedSeconds(long now) { return Math.max(0, (busy ? now : finishedAt) - startedAt) / 1000; }
    public long finishedAt() { return finishedAt; }
}
