package com.btmy.wifi7hotspot;

/**
 * Main-thread state for one manual query; expired results cannot revive an AP-interface snapshot.
 * 中文：单次手动 AP 接口观测查询的主线程状态机；已过期的结果无法恢复或覆盖观测快照。
 */
public final class LinkQueryState {
    /**
     * Lifecycle status of an AP-interface query ({@code IDLE}, {@code RUNNING}, {@code READY},
     * {@code FAILED}, {@code EXPIRED}).
     * 中文：AP 接口查询的生命周期状态（空闲、运行中、就绪、失败、已过期）。
     */
    public enum Status { IDLE, RUNNING, READY, FAILED, EXPIRED }
    private long generation;
    private Object identity;
    private boolean inFlight;
    private boolean valid;
    private Status status = Status.IDLE;
    private LinkReport report;
    private long capturedAtMs;

    /**
     * Starts a new AP-interface query bound to the expected identity and returns its generation token.
     * 中文：为指定权限身份开启一次新的 AP 接口查询并返回其代际令牌。
     */
    public long begin(Object expectedIdentity) {
        if (inFlight || expectedIdentity == null) throw new IllegalStateException("Query already active or identity missing");
        generation++;
        identity = expectedIdentity;
        inFlight = true;
        valid = true;
        report = null;
        status = Status.RUNNING;
        return generation;
    }

    /**
     * Checks whether the in-flight request still matches the active generation, identity, and foreground state.
     * 中文：检查进行中的请求是否仍与当前代际、权限身份及前台状态一致。
     */
    public boolean mayContinue(long request, Object currentIdentity, boolean foreground) {
        return inFlight && valid && request == generation && currentIdentity == identity && foreground;
    }

    /**
     * Releases the request even after backgrounding, but only accepts current foreground evidence.
     * 中文：即使应用退至后台也会释放该请求，但仅接收当前前台且身份匹配的观测证据。
     */
    public boolean finish(long request, Object currentIdentity, boolean foreground,
            LinkReport result, long capturedAt) {
        if (!inFlight || request != generation) return false;
        boolean accept = mayContinue(request, currentIdentity, foreground);
        inFlight = false;
        report = accept ? result : null;
        capturedAtMs = report == null ? 0 : capturedAt;
        status = !accept ? Status.EXPIRED : report == null ? Status.FAILED : Status.READY;
        return true;
    }

    /**
     * Backgrounding clears the visible sample without releasing an executing command.
     * 中文：退至后台时清空当前可见观测样本，但不会释放仍在执行中的命令占用状态。
     */
    public void expire() {
        valid = false;
        report = null;
        capturedAtMs = 0;
        if (status != Status.IDLE) status = Status.EXPIRED;
    }

    /**
     * A new privilege session or destroyed activity revokes every old request.
     * 中文：新的权限会话或页面销毁时撤销所有旧请求并重置为空闲状态。
     */
    public void reset() {
        generation++;
        identity = null;
        inFlight = false;
        valid = false;
        report = null;
        capturedAtMs = 0;
        status = Status.IDLE;
    }

    /** Returns the current query lifecycle status. 中文：返回当前 AP 接口查询状态。 */
    public Status status() { return status; }
    /** Returns the active foreground link report, or {@code null}. 中文：返回当前有效的 AP 接口观测报告，无则为 {@code null}。 */
    public LinkReport report() { return report; }
    /** Returns the capture timestamp in epoch milliseconds, or {@code 0}. 中文：返回快照采集时间戳（毫秒），无效时为 {@code 0}。 */
    public long capturedAtMs() { return capturedAtMs; }
}
