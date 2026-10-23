package android.os;

/** Host-only exception name fixture; never included in production bridge sources. */
public final class DeadObjectException extends Exception {
    public DeadObjectException(String message) { super(message); }
}
