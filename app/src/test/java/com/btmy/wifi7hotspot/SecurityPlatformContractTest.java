package com.btmy.wifi7hotspot;

import android.net.wifi.SoftApConfiguration;

/** Cross-check Rust's numeric Binder contract against the bundled Android SDK. */
public final class SecurityPlatformContractTest {
    private static void check(int actual, int expected) {
        if (actual != expected) throw new AssertionError("Android security constant changed");
    }

    public static void main(String[] args) {
        check(SoftApConfiguration.SECURITY_TYPE_OPEN, 0);
        check(SoftApConfiguration.SECURITY_TYPE_WPA2_PSK, 1);
        check(SoftApConfiguration.SECURITY_TYPE_WPA3_SAE_TRANSITION, 2);
        check(SoftApConfiguration.SECURITY_TYPE_WPA3_SAE, 3);
        System.out.println("PASS: 4 Android security constant assertions");
    }
}
