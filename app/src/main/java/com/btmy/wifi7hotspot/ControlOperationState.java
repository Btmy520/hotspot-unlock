package com.btmy.wifi7hotspot;

/**
 * Process-local operation facts. This model never claims the current hotspot state.
 * 中文：进程内控制操作事实状态机，仅记录命令执行事实，绝不直接断言热点当前运行状态。
 */
public final class ControlOperationState {
    /**
     * Control operation kind ({@code APPLY} or {@code STOP}).
     * 中文：控制操作类型（{@code APPLY} 应用配置或 {@code STOP} 停止热点）。
     */
    public enum Kind { APPLY, STOP }
    /**
     * Execution phase of a control operation ({@code PREPARING}, {@code EXECUTING}, {@code FINISHED}).
     * 中文：控制操作执行阶段（准备中、执行中、已结束）。
     */
    public enum Phase { PREPARING, EXECUTING, FINISHED }
    /**
     * Final recorded outcome of a control operation ({@code NONE}, {@code COMMAND_OK},
     * {@code COMMAND_FAILED}, {@code PREPARATION_FAILED}, {@code UNCONFIRMED}).
     * 中文：控制操作最终结果分类（无、命令成功、命令失败、准备失败、结果未确认）。
     */
    public enum Outcome { NONE, COMMAND_OK, COMMAND_FAILED, PREPARATION_FAILED, UNCONFIRMED }
    /**
     * Failure cause category ({@code NONE}, {@code TIMEOUT}, {@code CHANNEL_CHANGED}, {@code OTHER}).
     * 中文：操作失败原因分类（无、超时、权限通道变更、其他错误）。
     */
    public enum Failure { NONE, TIMEOUT, CHANNEL_CHANGED, OTHER }
    /**
     * Post-stop readback observation ({@code NONE}, {@code PENDING}, {@code SYSTEM_RUNNING},
     * {@code SNAPSHOT_NO_ACTIVE}, {@code UNKNOWN}).
     * 中文：停止操作后的状态回读结果（无、待回读、系统仍运行、快照无活动热点、未知）。
     */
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

    /**
     * Starts a new control operation bound to an identity and returns its monotonic token.
     * 中文：绑定权限身份并启动一次新的控制操作，返回单调递增的操作令牌。
     */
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

    /** Returns whether the token owns the active operation. 中文：判断给定令牌是否属于当前运行中的操作。 */
    public boolean owns(long request) { return busy && request == token; }

    /**
     * Permission changes revoke success claims but keep the lock until the old callback terminates.
     * 中文：权限身份变化时会撤销成功认定，但在旧回调结束前仍保持进程级互斥锁。
     */
    public void observeIdentity(Object currentIdentity) {
        if (identity == null || currentIdentity == identity) return;
        if (busy) {
            confirmationLost = true;
            failure = Failure.CHANNEL_CHANGED;
            outcome = phase == Phase.PREPARING ? Outcome.PREPARATION_FAILED : Outcome.UNCONFIRMED;
        }
        if (readback == StopReadback.PENDING) readback = StopReadback.UNKNOWN;
    }

    /**
     * Advances a preparing operation to execution; preparation failure means no control command was submitted.
     * 中文：推进准备阶段的操作进入执行阶段；若准备失败则表明尚未提交任何控制命令。
     */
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

    /**
     * Records command completion; an exit status is an operation fact, not proof of radio state.
     * 中文：记录命令退出结果；退出码仅为操作事实，不能作为热点可发现性、连接或射频关闭的证明。
     */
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

    /**
     * Records an abnormal failure; missing completion can leave external effects behind, even after timeout.
     * 中文：记录异常失败；即便发生本地超时，未完成回调的操作仍可能已产生外部副作用。
     */
    public boolean failed(long request, Object currentIdentity, Failure reason, long now) {
        if (!owns(request)) return false;
        observeIdentity(currentIdentity);
        outcome = phase == Phase.PREPARING ? Outcome.PREPARATION_FAILED : Outcome.UNCONFIRMED;
        failure = reason;
        finish(now);
        return true;
    }

    /**
     * Explicitly cancels an in-flight operation requested by the user, invalidating stale callbacks.
     * 中文：按用户请求显式取消进行中的操作，并递增令牌以使过期回调失效。
     */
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

    /**
     * Backgrounding does not cancel or retry a submitted operation; only an unread status sample expires.
     * 中文：退至后台不会取消或重试已提交的操作，仅会使尚未读取的停止回读状态失效。
     */
    public void backgrounded() {
        if (readback == StopReadback.PENDING) readback = StopReadback.UNKNOWN;
    }

    /**
     * Annotates a successful stop request with one independent foreground status query result.
     * 中文：使用一次独立的前台状态查询结果，补充标注成功的停止请求回读结论。
     */
    public boolean observedStop(long request, Object currentIdentity, Boolean running) {
        if (request != token || busy || currentIdentity != identity || kind != Kind.STOP
                || outcome != Outcome.COMMAND_OK || readback != StopReadback.PENDING) return false;
        readback = running == null ? StopReadback.UNKNOWN
                : running ? StopReadback.SYSTEM_RUNNING : StopReadback.SNAPSHOT_NO_ACTIVE;
        return true;
    }

    /** Returns elapsed operation time in seconds relative to {@code now}. 中文：返回相对于 {@code now} 的已耗时秒数。 */
    public long elapsedSeconds(long now) { return kind == null ? 0 : Math.max(0, (busy ? now : endedAt) - startedAt) / 1000; }
    /** Returns whether a control operation is currently running. 中文：返回当前是否有控制操作正在运行。 */
    public boolean isBusy() { return busy; }
    /** Returns the current monotonic operation token. 中文：返回当前单调递增的操作令牌。 */
    public long token() { return token; }
    /** Returns the current or last operation kind. 中文：返回当前或最近一次操作类型。 */
    public Kind kind() { return kind; }
    /** Returns the current operation execution phase. 中文：返回当前操作执行阶段。 */
    public Phase phase() { return phase; }
    /** Returns the recorded outcome of the operation. 中文：返回已记录的操作结果。 */
    public Outcome outcome() { return outcome; }
    /** Returns the recorded failure reason category. 中文：返回已记录的失败原因分类。 */
    public Failure failure() { return failure; }
    /** Returns the command exit code of the last completed execution. 中文：返回最近一次完成执行的命令退出码。 */
    public int exitCode() { return exitCode; }
    /** Returns the post-stop status readback observation. 中文：返回停止操作后的状态回读结果。 */
    public StopReadback stopReadback() { return readback; }
}
