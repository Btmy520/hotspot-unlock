package com.btmy.wifi7hotspot;

/**
 * Process-wide checkpoint request ownership survives Activity recreation; evidence does not.
 * 中文：进程级检查点状态机；请求占用权可跨越 Activity 重建保持，但快照证据不跨会话保留。
 */
public final class CheckpointState {
    /**
     * Lifecycle status of a checkpoint request ({@code IDLE}, {@code PREPARING}, {@code READING},
     * {@code READY}, {@code FAILED}, {@code EXPIRED}).
     * 中文：检查点请求的生命周期状态（空闲、准备中、读取中、就绪、失败、已过期）。
     */
    public enum Status { IDLE, PREPARING, READING, READY, FAILED, EXPIRED }
    private long token, capturedAt;
    private boolean busy, submitted, valid;
    private PrivilegeState identity, visibleIdentity;
    private String operation;
    private Status status = Status.IDLE;
    private CheckpointReport report;
    /**
     * Returns whether the given privilege state is ready and running as root (UID 0).
     * 中文：判断给定权限状态是否已就绪且以 Root（UID 0）身份运行。
     */
    public static boolean authorized(PrivilegeState value) { return value != null && value.isReady() && value.uid == 0; }
    /**
     * Tracks the visible privilege identity and expires any cached report when it changes.
     * 中文：记录当前可见权限身份，若身份变更则使已缓存的检查点报告失效。
     */
    public void observeIdentity(PrivilegeState current) {
        if (current == visibleIdentity) return;
        visibleIdentity = current;
        expire();
    }
    /**
     * Starts a new checkpoint operation under root privilege and returns its request token.
     * 中文：在 Root 权限下启动一次新的检查点操作并返回其请求令牌。
     */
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
    /** Returns whether the given token matches the currently active request. 中文：判断给定令牌是否归属当前进行中的请求。 */
    public boolean owns(long value) { return busy && token == value; }
    /**
     * Transitions an active request from asset preparation to command execution if still valid.
     * 中文：在请求仍有效且资源准备成功时，将其从准备阶段推进至命令执行阶段。
     */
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
    /**
     * Finalizes a submitted request with its parsed report, exit code, and capture timestamp.
     * 中文：使用解析后的报告、退出码及采集时间完成已提交的检查点请求。
     */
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
    /**
     * Marks the active request as failed or expired after an execution or preparation error.
     * 中文：在准备或执行出错后，将当前进行中的请求标记为失败或已过期。
     */
    public boolean failed(long value, PrivilegeState current, boolean foreground) {
        if (!owns(value)) return false;
        observeIdentity(current);
        finish(mayAccept(current, foreground) ? Status.FAILED : Status.EXPIRED);
        return true;
    }
    private boolean mayAccept(PrivilegeState current, boolean foreground) { return valid && foreground && current == identity && authorized(current); }
    private void finish(Status next) { busy = false; status = next; }
    /**
     * Clears any visible report and marks the state expired when idle.
     * 中文：清空当前可见的检查点报告，并在空闲时将状态置为已过期。
     */
    public void expire() {
        valid = false;
        report = null;
        capturedAt = 0;
        if (!busy && status != Status.IDLE) status = Status.EXPIRED;
    }
    /** Returns whether a checkpoint request is currently in flight. 中文：返回当前是否有检查点请求正在进行。 */
    public boolean isBusy() { return busy; }
    /** Returns the current checkpoint state-machine status. 中文：返回当前检查点状态机的状态。 */
    public Status status() { return status; }
    /** Returns the valid checkpoint report, or {@code null}. 中文：返回当前有效的检查点报告，无则为 {@code null}。 */
    public CheckpointReport report() { return report; }
    /** Returns the report capture timestamp in epoch milliseconds. 中文：返回报告采集时间戳（毫秒）。 */
    public long capturedAtMs() { return capturedAt; }
}
