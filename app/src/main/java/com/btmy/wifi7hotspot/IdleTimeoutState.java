package com.btmy.wifi7hotspot;

/**
 * Process-local manual request ownership, three-state draft, and independently expiring samples.
 * 中文：空闲超时手动请求状态机，维护进程级请求占用权、三态开关草稿与独立过期的观测快照。
 */
public final class IdleTimeoutState {
    /**
     * High-level request lifecycle and outcome status ({@code IDLE}, {@code PREPARING}, {@code RUNNING},
     * {@code REPORT}, {@code PREPARATION_FAILED}, {@code UNCONFIRMED}, {@code QUERY_FAILED}, {@code EXPIRED}).
     * 中文：空闲超时请求生命周期与结果状态枚举（空闲、准备中、执行中、已出报告、准备失败、未确认、查询失败、已过期）。
     */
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

    /**
     * Returns whether the privilege state is ready and runs as root (UID 0) or shell (UID 2000).
     * 中文：判断权限状态是否已就绪且以 Root（UID 0）或 Shell（UID 2000）身份运行。
     */
    public static boolean authorized(PrivilegeState privilege) {
        return privilege != null && privilege.isReady()
                && (privilege.uid == PrivilegeState.ROOT_UID || privilege.uid == PrivilegeState.SHELL_UID);
    }
    /**
     * Starts a read or enabled-only write request and returns its monotonic request token.
     * 中文：启动一次读取或仅修改开关状态的写入请求，并返回单调递增的请求令牌。
     */
    public long begin(PrivilegeState expected, boolean otherBusy, Boolean selected, long now) {
        return begin(expected, otherBusy, selected, null, now);
    }
    /**
     * Starts a read or write request with an optional timeout override and returns its request token.
     * 中文：启动一次带可选超时参数的读取或写入请求，并返回请求令牌。
     */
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
    /** Returns whether {@code request} matches the currently active token. 中文：判断令牌是否属于当前运行中的请求。 */
    public boolean owns(long request) { return busy && request == token; }
    /**
     * Transitions an active request from asset preparation to command execution if still authorized and fresh.
     * 中文：在权限与样本代际仍有效且准备成功时，将请求从准备阶段推进至命令执行阶段。
     */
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
    /**
     * Finalizes a submitted request with its parsed report, updating snapshots and unmodified drafts if fresh.
     * 中文：使用解析后的报告完成已提交请求；若快照未过期则更新可见观测值及未手动编辑的草稿。
     */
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
    /**
     * Marks an active request as preparation-failed, query-failed, or unconfirmed after a transport error.
     * 中文：在准备或传输异常后，按阶段将当前请求标记为准备失败、查询失败或未确认。
     */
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
    /**
     * Tracks privilege identity changes, expiring snapshots, clearing drafts, and flagging in-flight loss.
     * 中文：监听权限身份变化；身份变更时使快照失效、重置草稿并标记进行中请求的身份丢失。
     */
    public void observeIdentity(PrivilegeState current) {
        if (visibleIdentity == current) return;
        visibleIdentity = current;
        expireSnapshots();
        draft = null;
        durationDraft = IdleTimeoutDuration.Draft.KEEP;
        draftEdited = false;
        if (busy && identity != current) identityLost = true;
    }
    /**
     * Expires visible snapshots without canceling a submitted save or releasing the in-flight process lock.
     * 中文：使当前可见快照失效，但不会取消已提交的保存操作或释放进行中的进程级锁。
     */
    public void expireSnapshots() { sampleEpoch++; snapshot = null; }
    /**
     * Updates the user-edited enabled draft while no request is in flight.
     * 中文：在空闲状态下更新用户编辑的空闲关闭开关草稿。
     */
    public void selectDraft(boolean enabled) {
        if (busy) return;
        draft = enabled;
        draftEdited = true;
    }
    /**
     * Updates the selected duration preset draft while no request is in flight.
     * 中文：在空闲状态下更新用户选择的空闲超时时长草稿选项。
     */
    public void selectDuration(IdleTimeoutDuration.Draft selected) {
        if (!busy && selected != null) durationDraft = selected;
    }
    /** Returns the currently selected duration draft preset. 中文：返回当前选中的超时时长草稿选项。 */
    public IdleTimeoutDuration.Draft durationDraft() { return durationDraft; }
    /** Returns the timeout value requested, or {@code null}. 中文：返回当前或上次请求的超时毫秒值，无则为 {@code null}。 */
    public Long requestedTimeout() { return requestedTimeout; }
    /** Returns whether an idle-timeout request is currently in flight. 中文：返回当前是否有空闲超时请求正在执行。 */
    public boolean isBusy() { return busy; }
    /** Returns the three-state enabled draft, or {@code null} when unset. 中文：返回三态开关草稿，未设定时为 {@code null}。 */
    public Boolean draft() { return draft; }
    /** Returns the requested enabled flag, or {@code null} for a read. 中文：返回请求的开关目标值，读取操作时为 {@code null}。 */
    public Boolean requested() { return requested; }
    /** Returns the current request lifecycle or outcome status. 中文：返回当前请求生命周期或结果状态。 */
    public Result result() { return result; }
    /** Returns the last validated report regardless of snapshot expiry. 中文：返回最近一次经校验的报告（不受快照过期影响）。 */
    public IdleTimeoutReport lastReport() { return lastReport; }
    /** Returns the fresh observation snapshot, or {@code null}. 中文：返回当前未过期的观测快照，无则为 {@code null}。 */
    public IdleTimeoutReport snapshot() { return snapshot; }
    /** Returns elapsed request time in seconds relative to {@code now}. 中文：返回相对于 {@code now} 的请求已耗时秒数。 */
    public long elapsedSeconds(long now) { return Math.max(0, (busy ? now : finishedAt) - startedAt) / 1000; }
    /** Returns the monotonic timestamp when the last request finished. 中文：返回最近一次请求结束时的单调时间戳。 */
    public long finishedAt() { return finishedAt; }
}
