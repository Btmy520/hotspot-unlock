package com.btmy.wifi7hotspot;

/**
 * Process-wide transaction request ownership survives Activity recreation; evidence does not.
 * 中文：配置事务请求的进程级归属状态机；归属权可跨 Activity 重建保留，但结果证据不会保留。
 */
public final class TransactionState {
    /**
     * Lifecycle states: IDLE, PREPARING, READING, READY, FAILED, and EXPIRED.
     * 中文：状态枚举：空闲、准备资产、执行中、结果就绪、执行失败与快照已失效。
     */
    public enum Status { IDLE, PREPARING, READING, READY, FAILED, EXPIRED }
    private long token, capturedAt;
    private boolean busy, submitted, valid;
    private PrivilegeState identity, visibleIdentity;
    private TransactionRequest request;
    private Status status = Status.IDLE;
    private TransactionReport report;
    /**
     * Returns whether the privilege state is ready with UID 0 for configuration transactions.
     * 中文：返回当前权限状态是否已就绪且为 UID 0，从而可执行配置事务。
     */
    public static boolean authorized(PrivilegeState value) { return value != null && value.isReady() && value.uid == 0; }
    /**
     * Records the current privilege snapshot and expires cached evidence if identity changed.
     * 中文：记录当前权限快照，若权限身份发生变化则立即使缓存证据失效。
     */
    public void observeIdentity(PrivilegeState current) {
        if (current == visibleIdentity) return;
        visibleIdentity = current;
        expire();
    }
    /**
     * Claims exclusive ownership for a new transaction request and returns its correlation token.
     * 中文：为新的配置事务请求声明独占执行权并返回关联令牌。
     */
    public long begin(PrivilegeState expected, boolean otherBusy, boolean foreground, TransactionRequest request) {
        if (busy || otherBusy || !foreground || !authorized(expected)) throw new IllegalStateException("Transaction unavailable");
        if (request == null) throw new IllegalArgumentException("Missing transaction request");
        observeIdentity(expected);
        this.identity = expected;
        this.request = request;
        valid = true;
        busy = true;
        submitted = false;
        report = null;
        capturedAt = 0;
        status = Status.PREPARING;
        return ++token;
    }
    /**
     * Returns whether the given token owns the currently active transaction request.
     * 中文：返回给定令牌是否拥有当前正在运行的配置事务请求。
     */
    public boolean owns(long value) { return busy && token == value; }
    /**
     * Advances an owned request from PREPARING to READING after asset deployment finishes.
     * 中文：在资产部署完成后，将已归属的事务请求从 PREPARING 推进至 READING。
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
     * Finalizes an owned transaction request with its parsed report, exit code, and capture time.
     * 中文：使用解析后的事务报告、退出码和捕获时间戳完成已归属的请求。
     */
    public boolean complete(long value, PrivilegeState current, boolean foreground, TransactionReport result, int exitCode, long time) {
        if (!owns(value) || !submitted) return false;
        observeIdentity(current);
        if (!mayAccept(current, foreground)) finish(Status.EXPIRED);
        else if (result == null || !result.matches(request) || (result.successful() ? exitCode != 0 : exitCode != 1)) finish(Status.FAILED);
        else {
            report = result;
            capturedAt = Math.max(0, time);
            finish(Status.READY);
        }
        return true;
    }
    /**
     * Marks an owned transaction request as FAILED or EXPIRED on execution error.
     * 中文：在执行发生异常时，将已归属的事务请求标记为 FAILED 或 EXPIRED。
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
     * Invalidates any cached report and transitions idle non-initial state to EXPIRED.
     * 中文：清除已缓存的报告，并在空闲且非初始状态时转为 EXPIRED。
     */
    public void expire() {
        valid = false;
        report = null;
        capturedAt = 0;
        if (!busy && status != Status.IDLE) status = Status.EXPIRED;
    }
    /** Returns whether a transaction operation is currently running. 中文：返回当前是否有配置事务操作正在执行。 */
    public boolean isBusy() { return busy; }
    /** Returns the current lifecycle status of this state machine. 中文：返回状态机当前的生命周期状态。 */
    public Status status() { return status; }
    /** Returns the latest valid transaction report, or null if none. 中文：返回最新的有效事务报告，无则返回 null。 */
    public TransactionReport report() { return report; }
    /** Returns the epoch timestamp (ms) when the current report was captured. 中文：返回当前报告的捕获时间戳（毫秒）。 */
    public long capturedAtMs() { return capturedAt; }
}
