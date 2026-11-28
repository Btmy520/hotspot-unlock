package com.btmy.wifi7hotspot;

import java.util.Arrays;
import java.util.List;

/** Host regression checks for radio drafts, security choices and displayed evidence. */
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
                    for (RadioConfig.Security security : RadioConfig.Security.values()) {
                        RadioConfig config = new RadioConfig();
                        int channel = band == RadioConfig.Band.BAND_24G ? 6 : band == RadioConfig.Band.BAND_5G ? 149 : 37;
                        boolean allowed = band != RadioConfig.Band.BAND_6G || security == RadioConfig.Security.WPA3_SAE;
                        check(config.restoreDraft(band.key, width, channel, security.key, enabled) == allowed,
                                "draft accepts exactly the supported band/security combinations");
                        if (allowed) {
                            check(config.selectedBand == band && config.selectedBandwidth == width && config.selectedChannel == channel
                                    && config.selectedSecurity == security && config.wifi7Enabled == enabled,
                                    "every draft field retained across recreation or language changes");
                        } else {
                            check(config.selectedBand == RadioConfig.Band.BAND_5G
                                    && config.selectedSecurity == RadioConfig.Security.WPA3_SAE,
                                    "6 GHz rejects both WPA2 and mixed drafts without partial restoration");
                        }
                    }
                }
            }
        }
        RadioConfig config = new RadioConfig();
        check(!config.restoreDraft("invalid", 160, 149, "wpa3", false), "unknown band rejected");
        check(!config.restoreDraft(null, 160, 149, "wpa3", false), "missing band rejected");
        check(!config.restoreDraft("5g", 320, 149, "wpa3", false), "invalid width rejected");
        check(!config.restoreDraft("6g", 320, 37, "wpa2", false), "6 GHz WPA2 rejected");
        check(!config.restoreDraft("6g", 320, 37, "wpa2_wpa3", false), "6 GHz mixed rejected");
        check(!config.restoreDraft("5g", 160, -1, "wpa3", false), "negative channel rejected");
        check(!config.restoreDraft("6g", 160, 234, "wpa3", false), "out of bounds channel rejected");
        check(!config.restoreDraft("2.4g", 20, 149, "wpa3", false), "2.4 GHz channel bounds checked");
        check(!config.restoreDraft("5g", 160, 149, "unknown", false), "unknown security rejected");
        check(config.selectedBand == RadioConfig.Band.BAND_5G && config.selectedBandwidth == 160 && config.selectedChannel == 0
                && config.selectedSecurity == RadioConfig.Security.WPA3_SAE && config.wifi7Enabled, "invalid restore is atomic and leaves defaults unchanged");
        check(config.restoreDraft("5g", 80, 0, "wpa2", false) && config.selectedChannel == 0, "ACS zero is a known draft value");
    }

    private static void securityModes() {
        RadioConfig.Security[] modes = {RadioConfig.Security.WPA2_PSK,
                RadioConfig.Security.WPA2_WPA3_MIXED, RadioConfig.Security.WPA3_SAE};
        String[] keys = {"wpa2", "wpa2_wpa3", "wpa3"};
        int[] labels = {R.string.sec_wpa2_psk, R.string.sec_mixed, R.string.sec_wpa3_sae};
        int[] descriptions = {R.string.metric_sec_desc_wpa2, R.string.metric_sec_desc_mixed,
                R.string.metric_sec_desc_wpa3};
        for (int i = 0; i < modes.length; i++) {
            RadioConfig config = new RadioConfig();
            check(config.restoreDraft("5g", 80, 36, keys[i], false), "canonical security key restores");
            check(config.selectedSecurity == modes[i], "pure and mixed modes remain distinct");
            check(config.buildShellCommand().equals("/data/local/tmp/wifi7core apply --band 5g --width 80 --channel 36 --sec "
                    + keys[i] + " --be false --lang en --hidden-ssid false"), "CLI receives the exact selected security mode");
            check(RadioConfig.Security.statusLabelResource(keys[i]) == labels[i], "runtime mode has its own label");
            check(RadioConfig.Security.statusDescriptionResource(keys[i]) == descriptions[i], "runtime mode has its own explanation");
            for (RadioConfig.Band band : RadioConfig.Band.values()) {
                config.selectedBand = band;
                config.selectedSecurity = RadioConfig.Security.WPA3_SAE;
                boolean allowed = band != RadioConfig.Band.BAND_6G || modes[i] == RadioConfig.Security.WPA3_SAE;
                check(config.selectSecurity(modes[i]) == allowed, "UI choice enforces 6 GHz pure SAE");
                check(config.selectedSecurity == (allowed ? modes[i] : RadioConfig.Security.WPA3_SAE),
                        "rejected selection preserves pure SAE");
            }
        }
        for (String invalid : new String[]{null, "", "mixed", "wpa2/wpa3", "unexpected"}) {
            check(RadioConfig.Security.fromKey(invalid) == null, "unknown draft key rejected");
            check(RadioConfig.Security.statusLabelResource(invalid) == R.string.security_unknown,
                    "unknown runtime key is not guessed as a security mode");
            check(RadioConfig.Security.statusDescriptionResource(invalid) == R.string.security_unconfirmed,
                    "unknown runtime key keeps evidence unconfirmed");
        }
        check(RadioConfig.Security.statusLabelResource("open") == R.string.sec_open, "observed open network remains visible");
        check(RadioConfig.Security.statusDescriptionResource("open") == R.string.metric_sec_desc_open, "open evidence has correct explanation");
        RadioConfig invalid = new RadioConfig();
        invalid.selectedBand = RadioConfig.Band.BAND_6G;
        for (RadioConfig.Security prohibited : new RadioConfig.Security[]{RadioConfig.Security.WPA2_PSK,
                RadioConfig.Security.WPA2_WPA3_MIXED}) {
            invalid.selectedSecurity = prohibited;
            boolean rejected = false;
            try { invalid.buildShellCommand(); }
            catch (IllegalStateException expected) { rejected = true; }
            check(rejected, "invalid 6 GHz draft cannot emit a WPA2 or mixed command");
        }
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
        securityModes();
        System.out.println("PASS: " + assertions + " radio draft, security and display assertions");
    }
}
