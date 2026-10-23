package com.btmy.wifi7hotspot;

import java.util.Arrays;
import java.util.List;

/** Host regression checks for frequency display and PSC classification. */
public final class RadioConfigTest {
    private static int assertions;

    private static void check(boolean condition, String message) {
        assertions++;
        if (!condition) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        RadioConfig.Band sixGhz = RadioConfig.Band.BAND_6G;
        List<Integer> preferred = Arrays.asList(5, 21, 37, 53, 69, 85, 101, 117,
                133, 149, 165, 181, 197, 213, 229);
        for (int primary = 0; primary <= 255; primary++) {
            check(sixGhz.isPreferredScanningChannel(primary) == preferred.contains(primary),
                    "PSC classification " + primary);
        }
        check(sixGhz.frequencyMhz(1) == 5955, "first regular primary");
        check(sixGhz.frequencyMhz(2) == 5935, "special primary");
        check(sixGhz.frequencyMhz(5) == 5975, "first PSC");
        check(sixGhz.frequencyMhz(233) == 7115, "last regular primary");
        check(RadioConfig.Band.BAND_5G.frequencyMhz(149) == 5745, "5 GHz unchanged");
        check(RadioConfig.Band.BAND_24G.frequencyMhz(6) == 2437, "2.4 GHz unchanged");
        check(!RadioConfig.Band.BAND_5G.isPreferredScanningChannel(149), "5 GHz is not PSC");
        check(!RadioConfig.Band.BAND_24G.isPreferredScanningChannel(5), "2.4 GHz is not PSC");
        System.out.println("PASS: " + assertions + " radio display assertions");
    }
}
