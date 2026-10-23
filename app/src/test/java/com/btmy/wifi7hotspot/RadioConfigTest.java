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

    private static void draftRestoration() {
        for (RadioConfig.Band band : RadioConfig.Band.values()) {
            for (int width : RadioConfig.getAvailableBandwidths(band)) {
                for (boolean enabled : new boolean[]{false, true}) {
                    RadioConfig config = new RadioConfig();
                    int channel = band == RadioConfig.Band.BAND_24G ? 6 : band == RadioConfig.Band.BAND_5G ? 149 : 37;
                    RadioConfig.Security security = band == RadioConfig.Band.BAND_6G
                            ? RadioConfig.Security.WPA3_SAE : RadioConfig.Security.WPA2_PSK;
                    check(config.restoreDraft(band.key, width, channel, security.key, enabled), "valid complete draft restores");
                    check(config.selectedBand == band && config.selectedBandwidth == width && config.selectedChannel == channel
                            && config.selectedSecurity == security && config.wifi7Enabled == enabled, "every draft field retained");
                }
            }
        }
        RadioConfig config = new RadioConfig();
        check(!config.restoreDraft("invalid", 160, 149, "wpa3", false), "unknown band rejected");
        check(!config.restoreDraft(null, 160, 149, "wpa3", false), "missing band rejected");
        check(!config.restoreDraft("5g", 320, 149, "wpa3", false), "invalid width rejected");
        check(!config.restoreDraft("6g", 320, 37, "wpa2", false), "6 GHz WPA2 rejected");
        check(!config.restoreDraft("5g", 160, -1, "wpa3", false), "negative channel rejected");
        check(!config.restoreDraft("6g", 160, 234, "wpa3", false), "out of bounds channel rejected");
        check(!config.restoreDraft("2.4g", 20, 149, "wpa3", false), "2.4 GHz channel bounds checked");
        check(!config.restoreDraft("5g", 160, 149, "unknown", false), "unknown security rejected");
        check(config.selectedBand == RadioConfig.Band.BAND_5G && config.selectedBandwidth == 160 && config.selectedChannel == 0
                && config.selectedSecurity == RadioConfig.Security.WPA3_SAE && config.wifi7Enabled, "invalid restore is atomic and leaves defaults unchanged");
        check(config.restoreDraft("5g", 80, 0, "wpa2", false) && config.selectedChannel == 0, "ACS zero is a known draft value");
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
        draftRestoration();
        System.out.println("PASS: " + assertions + " radio display assertions");
    }
}
