package android.os;

/** Host-only exception name fixture; never included in production bridge sources. */
public final class ParcelFormatException extends RuntimeException {
    public ParcelFormatException(String message) { super(message); }
}
