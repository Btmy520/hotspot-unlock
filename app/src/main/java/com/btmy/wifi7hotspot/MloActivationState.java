package com.btmy.wifi7hotspot;

/**
 * Process-wide ownership state for one root-only MLO action; evidence expires with the Activity.
 * 中文：单次仅限 Root 的 MLO 操作进程级归属状态机；结果证据随 Activity 生命周期失效。
 */
public final class MloActivationState {
    /**
     * Lifecycle states: IDLE, PREPARING, RUNNING, READY, FAILED, and EXPIRED.
     * 中文：状态枚举：空闲、准备资产、执行中、结果就绪、执行失败与快照已失效。
     */
    public enum Status { IDLE, PREPARING, RUNNING, READY, FAILED, EXPIRED }

    private long token, capturedAt;
    private boolean busy, submitted, valid;
    private PrivilegeState identity, visibleIdentity;
    private MloActivationRequest.Action action;
    private Status status = Status.IDLE;
    private MloActivationReport report;

    /**
     * Returns whether MLO control is authorized via a verified direct-root channel (not UID-0 Shizuku).
     * 中文：返回是否已通过经验证的直连 Root 通道获得 MLO 控制授权（不含 UID-0 Shizuku）。
     */
    public static boolean authorized(PrivilegeState value) {
        return value != null && value.canUseMloActivation();
    }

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
     * Claims exclusive ownership for a new MLO action and returns its correlation token.
     * 中文：为新的 MLO 操作声明独占执行权并返回关联令牌。
     */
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

    /**
     * Returns whether the given token owns the currently active MLO action.
     * 中文：返回给定令牌是否拥有当前正在运行的 MLO 操作。
     */
    public boolean owns(long value) { return busy && token == value; }

    /**
     * Advances an owned action from PREPARING to RUNNING after asset deployment completes.
     * 中文：在资产部署完成后，将已归属的操作从 PREPARING 推进至 RUNNING。
     */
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

    /**
     * Finalizes an owned action with its parsed report, exit code, and capture timestamp.
     * 中文：使用解析后的报告、退出码和捕获时间戳完成已归属的操作。
     */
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

    /**
     * Marks an owned action as FAILED or EXPIRED when execution throws an error.
     * 中文：在执行发生异常时，将已归属的操作标记为 FAILED 或 EXPIRED。
     */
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

    /** Returns whether an MLO activation action is currently running. 中文：返回当前是否有 MLO 激活操作正在执行。 */
    public boolean isBusy() { return busy; }
    /** Returns the current lifecycle status of this state machine. 中文：返回状态机当前的生命周期状态。 */
    public Status status() { return status; }
    /** Returns the latest valid activation report, or null if none. 中文：返回最新的有效激活报告，无则返回 null。 */
    public MloActivationReport report() { return report; }
    /** Returns the epoch timestamp (ms) when the current report was captured. 中文：返回当前报告的捕获时间戳（毫秒）。 */
    public long capturedAtMs() { return capturedAt; }
}
