package com.btmy.wifi7hotspot;

import android.content.Context;

import java.util.ArrayList;
import java.util.List;

/**
 * Clean data model representing the selected RF radio profile.
 * All user-facing strings are resolved via Android Context resources.
 * 中文：表示所选射频配置的数据模型，所有面向用户的文案均通过 Android Context 资源解析。
 */
public class RadioConfig {

    /**
     * Supported Wi-Fi hotspot operating frequency bands.
     * 中文：支持的 Wi-Fi 热点工作频段枚举。
     */
    public enum Band {
        /** 2.4 GHz ISM frequency band. 中文：2.4 GHz 频段。 */
        BAND_24G("2.4g", "2.4 GHz"),
        /** 5 GHz UNII frequency band. 中文：5 GHz 频段。 */
        BAND_5G("5g", "5 GHz"),
        /** 6 GHz frequency band (Wi-Fi 6E/7). 中文：6 GHz 频段（Wi-Fi 6E/7）。 */
        BAND_6G("6g", "6 GHz");

        /** Canonical CLI/storage key for this band. 中文：该频段的规范命令行与存储键值。 */
        public final String key;
        /** Human-readable display label for this band. 中文：该频段的可读显示名称。 */
        public final String displayName;

        Band(String key, String displayName) {
            this.key = key;
            this.displayName = displayName;
        }

        /**
         * Computes the center frequency in MHz for a primary channel, including 6 GHz channel 2.
         * 中文：计算核心返回的主信道对应的显示中心频率（MHz），包含 6 GHz 2 信道特例。
         */
        public int frequencyMhz(int channel) {
            if (this == BAND_6G && channel == 2) return 5935;
            int base = this == BAND_24G ? 2407 : this == BAND_6G ? 5950 : 5000;
            return base + channel * 5;
        }

        /**
         * Returns whether the channel is a 6 GHz Preferred Scanning Channel (PSC), not the full 6 GHz set.
         * 中文：判断信道是否为 6 GHz 优先扫描信道（PSC）；PSC 仅为扫描偏好而非全部 6 GHz 主信道。
         */
        public boolean isPreferredScanningChannel(int channel) {
            return this == BAND_6G && channel >= 5 && channel <= 229 && (channel - 5) % 16 == 0;
        }
    }

    /**
     * Supported hotspot WPA security modes and resource mappings.
     * 中文：支持的热点 WPA 安全模式及对应资源映射枚举。
     */
    public enum Security {
        /** WPA2-Personal (PSK) security mode. 中文：WPA2-Personal（PSK）安全模式。 */
        WPA2_PSK("wpa2", R.string.chip_sec_wpa2, R.string.sec_wpa2_psk, R.string.metric_sec_desc_wpa2),
        /** WPA2/WPA3 transition (mixed) security mode. 中文：WPA2/WPA3 过渡混合安全模式。 */
        WPA2_WPA3_MIXED("wpa2_wpa3", R.string.chip_sec_mixed, R.string.sec_mixed, R.string.metric_sec_desc_mixed),
        /** Pure WPA3-Personal (SAE) security mode. 中文：纯 WPA3-Personal（SAE）安全模式。 */
        WPA3_SAE("wpa3", R.string.chip_sec_wpa3, R.string.sec_wpa3_sae, R.string.metric_sec_desc_wpa3);

        private static final String OPEN_KEY = "open";
        /** Canonical CLI/storage key for this security mode. 中文：该安全模式的规范命令行与存储键值。 */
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

        /**
         * Resolves the localized UI choice label for this security mode.
         * 中文：解析该安全模式的本地化界面选项名称。
         */
        public String getDisplayName(Context context) {
            return context == null ? key.toUpperCase(java.util.Locale.ROOT) : context.getString(choiceLabel);
        }

        /**
         * Returns whether this security mode is permitted on the band (6 GHz requires pure WPA3-SAE).
         * 中文：返回该安全模式是否允许用于指定频段（6 GHz 仅允许纯 WPA3-SAE）。
         */
        public boolean allowedOn(Band band) {
            return band != null && (band != Band.BAND_6G || this == WPA3_SAE);
        }

        /**
         * Looks up a security mode by its canonical CLI/draft key, or null if unknown.
         * 中文：按规范命令行/草稿键值查找对应的安全模式，未知时返回 null。
         */
        public static Security fromKey(String key) {
            for (Security mode : values()) {
                if (mode.key.equals(key)) return mode;
            }
            return null;
        }

        /**
         * Maps a reported security key (including "open") to its status label string resource ID.
         * 中文：将上报的安全模式键值（含 "open"）映射为状态标题字符串资源 ID。
         */
        public static int statusLabelResource(String key) {
            Security mode = fromKey(key);
            if (mode != null) return mode.statusLabel;
            return OPEN_KEY.equals(key) ? R.string.sec_open : R.string.security_unknown;
        }

        /**
         * Maps a reported security key (including "open") to its status description string resource ID.
         * 中文：将上报的安全模式键值（含 "open"）映射为状态描述字符串资源 ID。
         */
        public static int statusDescriptionResource(String key) {
            Security mode = fromKey(key);
            if (mode != null) return mode.statusDescription;
            return OPEN_KEY.equals(key) ? R.string.metric_sec_desc_open : R.string.security_unconfirmed;
        }
    }

    /**
     * Spinner item pairing a numeric channel (0 for Auto/ACS) with its localized display label.
     * 中文：将信道号（0 表示自动/ACS）与本地化展示文案配对的下拉选项模型。
     */
    public static class ChannelOption {
        /** Primary channel number, or 0 for automatic selection (ACS). 中文：主信道号，0 表示自动选择（ACS）。 */
        public final int channel;
        /** Localized display title rendered in channel pickers. 中文：信道选择器中展示的本地化标题。 */
        public final String title;

        /**
         * Creates a channel picker option for the given channel number and title.
         * 中文：使用给定信道号与展示标题创建信道选项。
         */
        public ChannelOption(int channel, String title) {
            this.channel = channel;
            this.title = title;
        }

        /**
         * Returns the localized display title for adapter rendering.
         * 中文：返回用于列表适配器渲染的本地化标题。
         */
        @Override
        public String toString() {
            return title;
        }
    }

    /** Currently selected operating frequency band. 中文：当前选中的工作频段。 */
    public Band selectedBand = Band.BAND_5G;
    /** Currently selected channel bandwidth in MHz. 中文：当前选中的信道带宽（MHz）。 */
    public int selectedBandwidth = 160; // 20, 40, 80, 160, 320
    /** Currently selected primary channel (0 for Auto/ACS). 中文：当前选中的主信道（0 表示自动/ACS）。 */
    public int selectedChannel = 0;
    /** Currently selected hotspot WPA security mode. 中文：当前选中的热点 WPA 安全模式。 */
    public Security selectedSecurity = Security.WPA3_SAE;
    /** Whether IEEE 802.11be (Wi-Fi 7) is enabled in the draft. 中文：草稿中是否启用 IEEE 802.11be（Wi-Fi 7）。 */
    public boolean wifi7Enabled = true;
    /** Whether the hotspot SSID should be hidden. 中文：是否隐藏热点 SSID 广播。 */
    public boolean hiddenSsid = false;

    /**
     * Restores a complete, validated UI draft without issuing any device command.
     * 中文：仅恢复完整且有效的界面草稿配置，不向设备下发任何命令。
     */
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

    /**
     * Updates the selected security mode if permitted on the current band; rejects disallowed modes.
     * 中文：若当前频段允许则更新安全模式，否则保持现有草稿不变并返回 false。
     */
    public boolean selectSecurity(Security security) {
        if (security == null || !security.allowedOn(selectedBand)) return false;
        selectedSecurity = security;
        return true;
    }

    /**
     * Returns the supported channel bandwidths (MHz) for the specified frequency band.
     * 中文：返回指定频段支持的信道带宽列表（MHz）。
     */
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

    /**
     * Returns standard default primary channels for the given band and bandwidth.
     * 中文：返回指定频段与带宽下的标准默认主信道列表。
     */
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

    /**
     * Formats the core's device-filtered primary channels into localized picker options.
     * 中文：将核心返回的设备过滤后主信道格式化为本地化下拉选项，界面不维护第二套信道表。
     */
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

    /**
     * Builds the validated wifi7core apply shell command using the locale from Context (or English).
     * 中文：根据 Context 语言环境（空时默认英文）构造经过校验的 wifi7core apply Shell 命令。
     */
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

    /**
     * Builds the validated wifi7core apply shell command with the default English locale.
     * 中文：使用默认英文语言参数构造经过校验的 wifi7core apply Shell 命令。
     */
    public String buildShellCommand() {
        return buildShellCommand(null);
    }
}
