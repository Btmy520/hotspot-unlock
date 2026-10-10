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
    public int selectedChannel = 36;
    public Security selectedSecurity = Security.WPA3_SAE;
    public boolean wifi7Enabled = true;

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

    public static List<ChannelOption> getChannelOptions(Context context, Band band, int bandwidth) {
        List<ChannelOption> list = new ArrayList<>();
        if (context == null) {
            list.add(new ChannelOption(0, "Auto ACS"));
            return list;
        }

        list.add(new ChannelOption(0, context.getString(R.string.channel_opt_auto_acs)));

        if (band == Band.BAND_24G) {
            list.add(new ChannelOption(1, context.getString(R.string.channel_opt_clean_pattern, 1, 2412)));
            list.add(new ChannelOption(6, context.getString(R.string.channel_opt_clean_pattern, 6, 2437)));
            list.add(new ChannelOption(11, context.getString(R.string.channel_opt_clean_pattern, 11, 2462)));
            for (int i = 2; i <= 5; i++) {
                list.add(new ChannelOption(i, context.getString(R.string.channel_opt_pattern, i, 2407 + i * 5)));
            }
            for (int i = 7; i <= 10; i++) {
                list.add(new ChannelOption(i, context.getString(R.string.channel_opt_pattern, i, 2407 + i * 5)));
            }
            list.add(new ChannelOption(12, context.getString(R.string.channel_opt_pattern, 12, 2467)));
            list.add(new ChannelOption(13, context.getString(R.string.channel_opt_pattern, 13, 2472)));
        } else if (band == Band.BAND_5G) {
            if (bandwidth >= 160) {
                list.add(new ChannelOption(36, context.getString(R.string.channel_opt_160m_anchor_pattern, 36, 5180)));
                list.add(new ChannelOption(40, context.getString(R.string.channel_opt_dfs_pattern, 40, 5200)));
                list.add(new ChannelOption(44, context.getString(R.string.channel_opt_dfs_pattern, 44, 5220)));
                list.add(new ChannelOption(48, context.getString(R.string.channel_opt_dfs_pattern, 48, 5240)));
            } else if (bandwidth >= 80) {
                list.add(new ChannelOption(36, context.getString(R.string.channel_opt_low_clean_pattern, 36, 5180)));
                list.add(new ChannelOption(40, context.getString(R.string.channel_opt_pattern, 40, 5200)));
                list.add(new ChannelOption(44, context.getString(R.string.channel_opt_pattern, 44, 5220)));
                list.add(new ChannelOption(48, context.getString(R.string.channel_opt_pattern, 48, 5240)));
                list.add(new ChannelOption(149, context.getString(R.string.channel_opt_high_penetration_pattern, 149, 5745)));
                list.add(new ChannelOption(153, context.getString(R.string.channel_opt_pattern, 153, 5765)));
                list.add(new ChannelOption(157, context.getString(R.string.channel_opt_pattern, 157, 5785)));
                list.add(new ChannelOption(161, context.getString(R.string.channel_opt_pattern, 161, 5805)));
                list.add(new ChannelOption(165, context.getString(R.string.channel_opt_pattern, 165, 5825)));
            } else {
                int[] channels = new int[]{36, 40, 44, 48, 52, 56, 60, 64, 149, 153, 157, 161, 165};
                for (int c : channels) {
                    list.add(new ChannelOption(c, context.getString(R.string.channel_opt_pattern, c, 5000 + c * 5)));
                }
            }
        } else if (band == Band.BAND_6G) {
            int[] pscChannels = new int[]{5, 21, 37, 53, 69, 85, 101, 117, 133, 149, 165, 181, 197, 213, 229};
            for (int c : pscChannels) {
                list.add(new ChannelOption(c, context.getString(R.string.channel_opt_psc_pattern, c, 5950 + c * 5)));
            }
        }
        return list;
    }

    public String buildShellCommand(Context context) {
        String lang = (context != null && context.getResources().getConfiguration().locale.getLanguage().toLowerCase().startsWith("zh")) ? "zh" : "en";
        return String.format(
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
