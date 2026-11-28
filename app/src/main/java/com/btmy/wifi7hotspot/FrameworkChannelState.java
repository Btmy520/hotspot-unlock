package com.btmy.wifi7hotspot;

/**
 * Classifies an observed frequency only; a channel number alone cannot identify its band.
 * 中文：仅依据实测频率判定频段；单独的信道号无法唯一确定其所属频段。
 */
public final class FrameworkChannelState {
    /**
     * Wi-Fi frequency band classification ({@code UNKNOWN}, {@code GHZ_24}, {@code GHZ_5}, {@code GHZ_6}).
     * 中文：Wi-Fi 频段分类枚举（未知、2.4 GHz、5 GHz、6 GHz）。
     */
    public enum Band { UNKNOWN, GHZ_24, GHZ_5, GHZ_6 }
    private FrameworkChannelState() {}
    /**
     * Maps an observed center frequency in MHz to its Wi-Fi {@link Band}, or {@link Band#UNKNOWN}.
     * 中文：将观测到的中心频率（MHz）映射为对应的 Wi-Fi 频段，未落入已知范围时返回 {@link Band#UNKNOWN}。
     */
    public static Band bandFromFrequency(int frequencyMhz) {
        if (frequencyMhz >= 2412 && frequencyMhz <= 2484) return Band.GHZ_24;
        if (frequencyMhz >= 5000 && frequencyMhz <= 5895) return Band.GHZ_5;
        if (frequencyMhz == 5935 || (frequencyMhz >= 5955 && frequencyMhz <= 7115)) return Band.GHZ_6;
        return Band.UNKNOWN;
    }
}
