package com.btmy.wifi7hotspot;

/** Immutable identity and availability of the selected execution channel. */
public final class PrivilegeState {
    /** Android identities permitted to execute the hotspot engine. */
    public static final int ROOT_UID = 0;
    public static final int SHELL_UID = 2000;
    public static final int UNKNOWN_UID = -1;

    /** Transport selection is distinct from the UID of its remote process. */
    public enum Backend { ROOT, SHIZUKU }

    /** Failure states require an explicit retry for the root channel. */
    public enum Availability {
        UNCHECKED, CHECKING, READY, NEEDS_PERMISSION, UNAVAILABLE,
        DENIED, TIMED_OUT, DISCONNECTED, FAILED
    }

    public final Backend backend;
    public final Availability availability;
    public final int uid;
    public final String detail;

    /** Creates a snapshot; an invalid privileged identity is never considered ready. */
    public PrivilegeState(Backend backend, Availability availability, int uid, String detail) {
        if (availability == Availability.READY && !acceptsUid(backend, uid)) {
            throw new IllegalArgumentException("Unexpected UID for selected privilege channel");
        }
        this.backend = backend;
        this.availability = availability;
        this.uid = uid;
        this.detail = detail;
    }

    /** Root must be UID 0; Shizuku may run as root or Android shell. */
    public static boolean acceptsUid(Backend backend, int uid) {
        return uid == ROOT_UID || (backend == Backend.SHIZUKU && uid == SHELL_UID);
    }

    /** Whether this snapshot represents a verified execution identity. */
    public boolean isReady() {
        return availability == Availability.READY;
    }

    /** 6 GHz testing is exposed only through a ready direct-root channel. */
    public boolean canUse6Ghz() {
        return backend == Backend.ROOT && isReady() && uid == ROOT_UID;
    }

    /**
     * MLO activation writes radio state and is exposed only through a ready
     * direct-root channel. A UID-0 Shizuku session keeps its read-only role.
     */
    public boolean canUseMloActivation() {
        return backend == Backend.ROOT && isReady() && uid == ROOT_UID;
    }

}
