package com.btmy.wifi7hotspot;

/** Process-local operation facts. This model never claims the current hotspot state. */
public final class ControlOperationState {
    public enum Kind { APPLY, STOP }
    public enum Phase { PREPARING, EXECUTING, FINISHED }
    public enum Outcome { NONE, COMMAND_OK, COMMAND_FAILED, PREPARATION_FAILED, UNCONFIRMED }
    public enum Failure { NONE, TIMEOUT, CHANNEL_CHANGED, OTHER }
    public enum StopReadback { NONE, PENDING, SYSTEM_RUNNING, SNAPSHOT_NO_ACTIVE, UNKNOWN }
    private long token;
    private Object identity;
    private Kind kind;
    private Phase phase = Phase.FINISHED;
    private Outcome outcome = Outcome.NONE;
    private Failure failure = Failure.NONE;
    private StopReadback readback = StopReadback.NONE;
    private boolean busy;
    private boolean confirmationLost;
    private long startedAt;
    private long endedAt;
    private int exitCode;

    public long begin(Kind nextKind, Object expectedIdentity, long now, boolean needsPreparation) {
        if (busy || nextKind == null || expectedIdentity == null) throw new IllegalStateException("Operation unavailable");
        token++;
        identity = expectedIdentity;
        kind = nextKind;
        phase = needsPreparation ? Phase.PREPARING : Phase.EXECUTING;
        outcome = Outcome.NONE;
        failure = Failure.NONE;
        readback = StopReadback.NONE;
        busy = true;
        confirmationLost = false;
        startedAt = now;
        endedAt = now;
        exitCode = 0;
        return token;
    }

    public boolean owns(long request) { return busy && request == token; }

    /** Permission changes revoke success claims but keep the lock until the old callback terminates. */
    public void observeIdentity(Object currentIdentity) {
        if (identity == null || currentIdentity == identity) return;
        if (busy) {
            confirmationLost = true;
            failure = Failure.CHANNEL_CHANGED;
            outcome = phase == Phase.PREPARING ? Outcome.PREPARATION_FAILED : Outcome.UNCONFIRMED;
        }
        if (readback == StopReadback.PENDING) readback = StopReadback.UNKNOWN;
    }

    /** A preparation failure means the control command has not been submitted by this operation. */
    public boolean prepared(long request, Object currentIdentity, boolean success, Failure reason, long now) {
        if (!owns(request) || phase != Phase.PREPARING) return false;
        observeIdentity(currentIdentity);
        if (!success || confirmationLost) {
            outcome = Outcome.PREPARATION_FAILED;
            if (!confirmationLost) failure = reason;
            finish(now);
            return false;
        }
        phase = Phase.EXECUTING;
        return true;
    }

    /** An exit status is an operation fact, not proof of discoverability, association, or radio shutdown. */
    public boolean completed(long request, Object currentIdentity, int code, long now) {
        if (!owns(request) || phase != Phase.EXECUTING) return false;
        observeIdentity(currentIdentity);
        exitCode = code;
        if (code != 0) outcome = Outcome.COMMAND_FAILED;
        else if (!confirmationLost) outcome = Outcome.COMMAND_OK;
        if (outcome == Outcome.COMMAND_OK && kind == Kind.STOP) readback = StopReadback.PENDING;
        finish(now);
        return true;
    }

    /** Missing completion can leave external effects behind, even after a local timeout. */
    public boolean failed(long request, Object currentIdentity, Failure reason, long now) {
        if (!owns(request)) return false;
        observeIdentity(currentIdentity);
        outcome = phase == Phase.PREPARING ? Outcome.PREPARATION_FAILED : Outcome.UNCONFIRMED;
        failure = reason;
        finish(now);
        return true;
    }

    /** Explicitly cancels an in-flight operation requested by the user, invalidating stale callbacks. */
    public boolean cancel(long now) {
        if (!busy) return false;
        token++;
        outcome = Outcome.NONE;
        failure = Failure.NONE;
        readback = StopReadback.NONE;
        confirmationLost = false;
        finish(now);
        return true;
    }

    private void finish(long now) {
        busy = false;
        phase = Phase.FINISHED;
        endedAt = Math.max(startedAt, now);
    }

    /** Backgrounding does not cancel or retry a submitted operation. Only an unread status sample expires. */
    public void backgrounded() {
        if (readback == StopReadback.PENDING) readback = StopReadback.UNKNOWN;
    }

    /** One independent foreground status query may annotate a successful stop request. */
    public boolean observedStop(long request, Object currentIdentity, Boolean running) {
        if (request != token || busy || currentIdentity != identity || kind != Kind.STOP
                || outcome != Outcome.COMMAND_OK || readback != StopReadback.PENDING) return false;
        readback = running == null ? StopReadback.UNKNOWN
                : running ? StopReadback.SYSTEM_RUNNING : StopReadback.SNAPSHOT_NO_ACTIVE;
        return true;
    }

    public long elapsedSeconds(long now) { return kind == null ? 0 : Math.max(0, (busy ? now : endedAt) - startedAt) / 1000; }
    public boolean isBusy() { return busy; }
    public long token() { return token; }
    public Kind kind() { return kind; }
    public Phase phase() { return phase; }
    public Outcome outcome() { return outcome; }
    public Failure failure() { return failure; }
    public int exitCode() { return exitCode; }
    public StopReadback stopReadback() { return readback; }
}
