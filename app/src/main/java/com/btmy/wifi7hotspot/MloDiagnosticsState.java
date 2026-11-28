package com.btmy.wifi7hotspot;

/**
 * Process-local ownership for MLO diagnostics. Background or identity changes expire evidence
 * without releasing running work.
 * 中文：MLO 诊断的进程级归属状态机；退至后台或身份变更会使证据失效，但不会中断运行中任务。
 */
public final class MloDiagnosticsState {
    /**
     * Lifecycle states: IDLE, PREPARING, READING, READY, FAILED, and EXPIRED.
     * 中文：状态枚举：空闲、准备资产、读取中、结果就绪、执行失败与快照已失效。
     */
    public enum Status { IDLE, PREPARING, READING, READY, FAILED, EXPIRED }
    private long token;
    private PrivilegeState identity, visibleIdentity;
    private boolean busy, submitted, valid;
    private Status status = Status.IDLE;
    private MloDiagnosticsReport report;
    private long capturedAt;
    /**
     * Returns whether the privilege state is ready with UID 0 for diagnostic reads.
     * 中文：返回当前权限状态是否已就绪且为 UID 0，从而可执行诊断读取。
     */
    public static boolean authorized(PrivilegeState value) { return value != null && value.isReady() && value.uid == 0; }
    /**
     * Records the current privilege snapshot and expires cached evidence if identity changed.
     * 中文：记录当前权限快照，若权限身份发生变化则立即使缓存证据失效。
     */
    public void observeIdentity(PrivilegeState current) {
        if (visibleIdentity == current) return;
        visibleIdentity = current;
        expire();
    }
    /**
     * Claims exclusive ownership for a new diagnostic read and returns its correlation token.
     * 中文：为新的诊断读取声明独占执行权并返回关联令牌。
     */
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
    /**
     * Returns whether the given token owns the currently active diagnostic request.
     * 中文：返回给定令牌是否拥有当前正在运行的诊断请求。
     */
    public boolean owns(long request) { return busy && token == request; }
    /**
     * Advances an owned request from PREPARING to READING after asset deployment finishes.
     * 中文：在资产部署完成后，将已归属的诊断请求从 PREPARING 推进至 READING。
     */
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
    /**
     * Finalizes an owned diagnostic request with its parsed report, exit code, and capture time.
     * 中文：使用解析后的诊断报告、退出码和捕获时间戳完成已归属的请求。
     */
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
    /**
     * Marks an owned diagnostic request as FAILED or EXPIRED on execution error.
     * 中文：在执行发生异常时，将已归属的诊断请求标记为 FAILED 或 EXPIRED。
     */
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
    /** Returns whether a diagnostic read is currently running. 中文：返回当前是否有诊断读取正在执行。 */
    public boolean isBusy() { return busy; }
    /** Returns the current lifecycle status of this state machine. 中文：返回状态机当前的生命周期状态。 */
    public Status status() { return status; }
    /** Returns the latest valid diagnostic report, or null if none. 中文：返回最新的有效诊断报告，无则返回 null。 */
    public MloDiagnosticsReport report() { return report; }
    /** Returns the epoch timestamp (ms) when the current report was captured. 中文：返回当前报告的捕获时间戳（毫秒）。 */
    public long capturedAtMs() { return capturedAt; }
}
