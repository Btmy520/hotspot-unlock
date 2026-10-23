package android.os;

/** Host-only exception name fixture; never included in production bridge sources. */
public final class BadParcelableException extends RuntimeException {
    public BadParcelableException(String message) { super(message); }
}
