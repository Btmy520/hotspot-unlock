package com.btmy.wifi7hotspot;

import android.content.Context;

import java.util.ArrayList;
import java.util.List;

/**
 * Clean data model representing selected RF radio profile.
 * All user-facing strings are resolved via Android Context resources.
 */
public class RadioConfig {

    public enum Band {
        BAND_24G("2.4g", "2.4 GHz"),
        BAND_5G("5g", "5 GHz"),
        BAND_6G("6g", "6 GHz");

        public final String key;
        public final String displayName;

        Band(String key, String displayName) {
            this.key = key;
            this.displayName = displayName;
        }

        /** Display frequency for a primary returned by the core, including 6 GHz channel 2. */
        public int frequencyMhz(int channel) {
            if (this == BAND_6G && channel == 2) return 5935;
            int base = this == BAND_24G ? 2407 : this == BAND_6G ? 5950 : 5000;
            return base + channel * 5;
        }

        /** PSC is a scan preference, not the complete set of 6 GHz primaries. */
        public boolean isPreferredScanningChannel(int channel) {
            return this == BAND_6G && channel >= 5 && channel <= 229 && (channel - 5) % 16 == 0;
        }
    }

    public enum Security {
        WPA3_SAE("wpa3"),
        WPA2_PSK("wpa2");

        public final String key;

        Security(String key) {
            this.key = key;
        }

        public String getDisplayName(Context context) {
            if (context == null) {
                return key.toUpperCase();
            }
            if (this == WPA3_SAE) {
                return context.getString(R.string.chip_sec_wpa3);
            } else {
                return context.getString(R.string.chip_sec_wpa2);
            }
        }
    }

    public static class ChannelOption {
        public final int channel;
        public final String title;

        public ChannelOption(int channel, String title) {
            this.channel = channel;
            this.title = title;
        }

        @Override
        public String toString() {
            return title;
        }
    }

    public Band selectedBand = Band.BAND_5G;
    public int selectedBandwidth = 160; // 20, 40, 80, 160, 320
    public int selectedChannel = 0;
    public Security selectedSecurity = Security.WPA3_SAE;
    public boolean wifi7Enabled = true;

    /** Restore only a complete, valid UI draft. This does not issue any device command. */
    public boolean restoreDraft(String bandKey, int width, int channel, String securityKey, boolean enabled) {
        Band band = null;
        Security security = null;
        for (Band item : Band.values()) if (item.key.equals(bandKey)) band = item;
        for (Security item : Security.values()) if (item.key.equals(securityKey)) security = item;
        if (band == null || security == null || !getAvailableBandwidths(band).contains(width)
                || channel < 0 || channel > 233 || (band == Band.BAND_24G && channel > 14)
                || (band == Band.BAND_6G && security != Security.WPA3_SAE)) return false;
        selectedBand = band;
        selectedBandwidth = width;
        selectedChannel = channel;
        selectedSecurity = security;
        wifi7Enabled = enabled;
        return true;
    }

    public static List<Integer> getAvailableBandwidths(Band band) {
        List<Integer> list = new ArrayList<>();
        list.add(20);
        list.add(40);
        if (band == Band.BAND_5G) {
            list.add(80);
            list.add(160);
        } else if (band == Band.BAND_6G) {
            list.add(80);
            list.add(160);
            list.add(320);
        }
        return list;
    }

    /** Formats the core's device-filtered primaries; no second channel table lives in the UI. */
    public static List<ChannelOption> getChannelOptions(Context context, Band band, List<Integer> channels) {
        List<ChannelOption> options = new ArrayList<>();
        options.add(new ChannelOption(0, context.getString(R.string.channel_opt_auto_acs)));
        for (int channel : channels) {
            int format = band.isPreferredScanningChannel(channel) ? R.string.channel_opt_psc_pattern
                    : R.string.channel_opt_pattern;
            options.add(new ChannelOption(channel, context.getString(format, channel, band.frequencyMhz(channel))));
        }
        return options;
    }

    public String buildShellCommand(Context context) {
        String lang = context != null && "zh".equals(context.getResources().getConfiguration().getLocales().get(0).getLanguage()) ? "zh" : "en";
        return String.format(java.util.Locale.ROOT,
                "/data/local/tmp/wifi7core apply --band %s --width %d --channel %d --sec %s --be %s --lang %s",
                selectedBand.key,
                selectedBandwidth,
                selectedChannel,
                selectedSecurity.key,
                String.valueOf(wifi7Enabled),
                lang
        );
    }

    public String buildShellCommand() {
        return buildShellCommand(null);
    }
}
