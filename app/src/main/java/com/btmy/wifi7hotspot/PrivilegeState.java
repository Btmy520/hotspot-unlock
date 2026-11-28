package com.btmy.wifi7hotspot;

/**
 * Immutable identity and availability snapshot of the selected privileged execution channel.
 * 中文：所选特权执行通道的不可变身份与可用性状态快照。
 */
public final class PrivilegeState {
    /**
     * Linux root user ID (0) permitted to execute privileged operations.
     * 中文：允许执行特权操作的 Linux Root UID（0）。
     */
    public static final int ROOT_UID = 0;
    /** Android shell user ID (2000) permitted under Shizuku. 中文：Shizuku 模式下允许的 Android Shell UID（2000）。 */
    public static final int SHELL_UID = 2000;
    /** Sentinel UID (-1) used when execution identity is not verified. 中文：执行身份尚未验证时使用的哨兵 UID（-1）。 */
    public static final int UNKNOWN_UID = -1;

    /**
     * Execution transport channel (ROOT or SHIZUKU), distinct from the remote process UID.
     * 中文：执行传输通道枚举（ROOT 或 SHIZUKU），与远端进程的实际 UID 相互独立。
     */
    public enum Backend { ROOT, SHIZUKU }

    /**
     * Channel lifecycle states: UNCHECKED, CHECKING, READY, NEEDS_PERMISSION, UNAVAILABLE,
     * DENIED, TIMED_OUT, DISCONNECTED, and FAILED. Failure states require explicit retry for Root.
     * 中文：通道生命周期状态枚举（未检测、检测中、就绪、需授权、不可用、已拒绝、超时、已断开、失败）；
     * Root 通道进入失败状态后需显式重试。
     */
    public enum Availability {
        UNCHECKED, CHECKING, READY, NEEDS_PERMISSION, UNAVAILABLE,
        DENIED, TIMED_OUT, DISCONNECTED, FAILED
    }

    /** Selected privilege backend channel. 中文：当前选定的特权后端通道。 */
    public final Backend backend;
    /** Current availability state of the channel. 中文：当前通道的可用性状态。 */
    public final Availability availability;
    /**
     * Verified remote process UID, or {@link #UNKNOWN_UID} when not ready.
     * 中文：已验证的远端进程 UID，未就绪时为 {@link #UNKNOWN_UID}。
     */
    public final int uid;
    /** Diagnostic detail message for non-ready states. 中文：非就绪状态下的诊断详情说明。 */
    public final String detail;

    /**
     * Creates an immutable privilege snapshot; an invalid UID is never accepted as READY.
     * 中文：创建不可变权限快照，非法 UID 绝不会被接受为 READY 状态。
     */
    public PrivilegeState(Backend backend, Availability availability, int uid, String detail) {
        if (availability == Availability.READY && !acceptsUid(backend, uid)) {
            throw new IllegalArgumentException("Unexpected UID for selected privilege channel");
        }
        this.backend = backend;
        this.availability = availability;
        this.uid = uid;
        this.detail = detail;
    }

    /**
     * Validates UID against backend: Root requires UID 0; Shizuku accepts UID 0 or Shell UID 2000.
     * 中文：校验 UID 与后端是否匹配：Root 必须为 UID 0，Shizuku 允许 UID 0 或 Shell UID 2000。
     */
    public static boolean acceptsUid(Backend backend, int uid) {
        return uid == ROOT_UID || (backend == Backend.SHIZUKU && uid == SHELL_UID);
    }

    /**
     * Returns whether this snapshot represents a verified ready execution identity.
     * 中文：返回当前快照是否代表已验证就绪的执行身份。
     */
    public boolean isReady() {
        return availability == Availability.READY;
    }

    /**
     * Returns whether 6 GHz testing is permitted (requires a ready direct-root UID-0 channel).
     * 中文：返回是否允许进行 6 GHz 测试（仅限就绪的直连 Root UID-0 通道）。
     */
    public boolean canUse6Ghz() {
        return backend == Backend.ROOT && isReady() && uid == ROOT_UID;
    }

    /**
     * Returns whether MLO activation is permitted; requires a ready direct-root UID-0 channel.
     * A UID-0 Shizuku session keeps its read-only role and cannot write MLO radio state.
     * 中文：返回是否允许执行 MLO 激活（仅限就绪的直连 Root UID-0 通道；UID-0 Shizuku 保持只读角色）。
     */
    public boolean canUseMloActivation() {
        return backend == Backend.ROOT && isReady() && uid == ROOT_UID;
    }

}
