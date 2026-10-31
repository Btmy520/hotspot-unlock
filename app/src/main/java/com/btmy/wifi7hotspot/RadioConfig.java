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
        WPA2_PSK("wpa2", R.string.chip_sec_wpa2, R.string.sec_wpa2_psk, R.string.metric_sec_desc_wpa2),
        WPA2_WPA3_MIXED("wpa2_wpa3", R.string.chip_sec_mixed, R.string.sec_mixed, R.string.metric_sec_desc_mixed),
        WPA3_SAE("wpa3", R.string.chip_sec_wpa3, R.string.sec_wpa3_sae, R.string.metric_sec_desc_wpa3);

        private static final String OPEN_KEY = "open";
        public final String key;
        private final int choiceLabel;
        private final int statusLabel;
        private final int statusDescription;

        Security(String key, int choiceLabel, int statusLabel, int statusDescription) {
            this.key = key;
            this.choiceLabel = choiceLabel;
            this.statusLabel = statusLabel;
            this.statusDescription = statusDescription;
        }

        public String getDisplayName(Context context) {
            return context == null ? key.toUpperCase(java.util.Locale.ROOT) : context.getString(choiceLabel);
        }

        /** 6 GHz permits pure SAE; transition mode still permits WPA2 clients. */
        public boolean allowedOn(Band band) {
            return band != null && (band != Band.BAND_6G || this == WPA3_SAE);
        }

        /** Stored drafts and CLI commands use one canonical key per security mode. */
        public static Security fromKey(String key) {
            for (Security mode : values()) {
                if (mode.key.equals(key)) return mode;
            }
            return null;
        }

        public static int statusLabelResource(String key) {
            Security mode = fromKey(key);
            if (mode != null) return mode.statusLabel;
            return OPEN_KEY.equals(key) ? R.string.sec_open : R.string.security_unknown;
        }

        public static int statusDescriptionResource(String key) {
            Security mode = fromKey(key);
            if (mode != null) return mode.statusDescription;
            return OPEN_KEY.equals(key) ? R.string.metric_sec_desc_open : R.string.security_unconfirmed;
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
    public boolean hiddenSsid = false;

    /** Restore only a complete, valid UI draft. This does not issue any device command. */
    public boolean restoreDraft(String bandKey, int width, int channel, String securityKey, boolean enabled) {
        Band band = null;
        Security security = Security.fromKey(securityKey);
        for (Band item : Band.values()) if (item.key.equals(bandKey)) band = item;
        if (band == null || security == null || !getAvailableBandwidths(band).contains(width)
                || channel < 0 || channel > 233 || (band == Band.BAND_24G && channel > 14)
                || !security.allowedOn(band)) return false;
        selectedBand = band;
        selectedBandwidth = width;
        selectedChannel = channel;
        selectedSecurity = security;
        wifi7Enabled = enabled;
        return true;
    }

    /** Reject a disallowed selection without changing the current draft. */
    public boolean selectSecurity(Security security) {
        if (security == null || !security.allowedOn(selectedBand)) return false;
        selectedSecurity = security;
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

    /** Returns standard channels for the band and bandwidth. */
    public static List<Integer> getDefaultChannels(Band band, int bandwidth) {
        List<Integer> list = new ArrayList<>();
        if (band == Band.BAND_24G) {
            for (int i = 1; i <= 13; i++) list.add(i);
        } else if (band == Band.BAND_5G) {
            if (bandwidth == 160) {
                int[] chs = {36, 40, 44, 48, 52, 56, 60, 64, 100, 104, 108, 112, 116, 120, 124, 128};
                for (int c : chs) list.add(c);
            } else if (bandwidth >= 40) {
                int[] chs = {36, 40, 44, 48, 52, 56, 60, 64, 100, 104, 108, 112, 116, 120, 124, 128, 132, 136, 140, 144, 149, 153, 157, 161};
                for (int c : chs) list.add(c);
            } else {
                int[] chs = {36, 40, 44, 48, 52, 56, 60, 64, 100, 104, 108, 112, 116, 120, 124, 128, 132, 136, 140, 144, 149, 153, 157, 161, 165};
                for (int c : chs) list.add(c);
            }
        } else if (band == Band.BAND_6G) {
            if (bandwidth == 20) {
                list.add(1);
                list.add(2);
                for (int c = 5; c <= 233; c += 4) list.add(c);
            } else if (bandwidth == 40) {
                list.add(1);
                for (int c = 5; c <= 229; c += 4) list.add(c);
            } else { // 80, 160, 320
                list.add(1);
                for (int c = 5; c <= 221; c += 4) list.add(c);
            }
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
        if (selectedSecurity == null || !selectedSecurity.allowedOn(selectedBand)) {
            throw new IllegalStateException("Security mode is not allowed on the selected band");
        }
        String lang = context != null && "zh".equals(context.getResources().getConfiguration().getLocales().get(0).getLanguage()) ? "zh" : "en";
        boolean hidden = hiddenSsid;
        return String.format(java.util.Locale.ROOT,
                "/data/local/tmp/wifi7core apply --band %s --width %d --channel %d --sec %s --be %s --lang %s --hidden-ssid %s",
                selectedBand.key,
                selectedBandwidth,
                selectedChannel,
                selectedSecurity.key,
                String.valueOf(wifi7Enabled),
                lang,
                String.valueOf(hidden)
        );
    }

    public String buildShellCommand() {
        return buildShellCommand(null);
    }
}
