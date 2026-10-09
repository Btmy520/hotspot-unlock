package com.btmy.wifi7hotspot;

import java.util.ArrayList;
import java.util.List;

/**
 * Clean data model representing selected RF radio profile.
 * Highly decoupled from Android UI logic.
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
        WPA3_SAE("wpa3", "WPA3-SAE (强化)"),
        WPA2_PSK("wpa2", "WPA2-PSK (兼容)");

        public final String key;
        public final String displayName;

        Security(String key, String displayName) {
            this.key = key;
            this.displayName = displayName;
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

    public static List<ChannelOption> getChannelOptions(Band band, int bandwidth) {
        List<ChannelOption> list = new ArrayList<>();
        list.add(new ChannelOption(0, "自动 ACS 智能选频"));

        if (band == Band.BAND_24G) {
            list.add(new ChannelOption(1, "信道 1 (2412 MHz · 推荐无干扰)"));
            list.add(new ChannelOption(6, "信道 6 (2437 MHz · 推荐无干扰)"));
            list.add(new ChannelOption(11, "信道 11 (2462 MHz · 推荐无干扰)"));
            for (int i = 2; i <= 5; i++) {
                list.add(new ChannelOption(i, "信道 " + i + " (" + (2407 + i * 5) + " MHz)"));
            }
            for (int i = 7; i <= 10; i++) {
                list.add(new ChannelOption(i, "信道 " + i + " (" + (2407 + i * 5) + " MHz)"));
            }
            list.add(new ChannelOption(12, "信道 12 (2467 MHz)"));
            list.add(new ChannelOption(13, "信道 13 (2472 MHz)"));
        } else if (band == Band.BAND_5G) {
            if (bandwidth >= 160) {
                list.add(new ChannelOption(36, "信道 36 (5180 MHz · 160M 推荐起始)"));
                list.add(new ChannelOption(40, "信道 40 (5200 MHz · UNII-1 DFS)"));
                list.add(new ChannelOption(44, "信道 44 (5220 MHz · UNII-1 DFS)"));
                list.add(new ChannelOption(48, "信道 48 (5240 MHz · UNII-1 DFS)"));
            } else if (bandwidth >= 80) {
                list.add(new ChannelOption(36, "信道 36 (5180 MHz · 低频纯净)"));
                list.add(new ChannelOption(40, "信道 40 (5200 MHz)"));
                list.add(new ChannelOption(44, "信道 44 (5220 MHz)"));
                list.add(new ChannelOption(48, "信道 48 (5240 MHz)"));
                list.add(new ChannelOption(149, "信道 149 (5745 MHz · 高频穿透)"));
                list.add(new ChannelOption(153, "信道 153 (5765 MHz)"));
                list.add(new ChannelOption(157, "信道 157 (5785 MHz)"));
                list.add(new ChannelOption(161, "信道 161 (5805 MHz)"));
                list.add(new ChannelOption(165, "信道 165 (5825 MHz)"));
            } else {
                int[] channels = new int[]{36, 40, 44, 48, 52, 56, 60, 64, 149, 153, 157, 161, 165};
                for (int c : channels) {
                    list.add(new ChannelOption(c, "信道 " + c + " (" + (5000 + c * 5) + " MHz)"));
                }
            }
        } else if (band == Band.BAND_6G) {
            int[] pscChannels = new int[]{5, 21, 37, 53, 69, 85, 101, 117, 133, 149, 165, 181, 197, 213, 229};
            for (int c : pscChannels) {
                list.add(new ChannelOption(c, "信道 " + c + " (PSC 首选扫描 " + (5950 + c * 5) + " MHz)"));
            }
        }
        return list;
    }

    public String buildShellCommand() {
        return String.format(
                "sh /data/local/tmp/wifi7.sh apply --band %s --width %d --channel %d --sec %s --be %s",
                selectedBand.key,
                selectedBandwidth,
                selectedChannel,
                selectedSecurity.key,
                String.valueOf(wifi7Enabled)
        );
    }
}
