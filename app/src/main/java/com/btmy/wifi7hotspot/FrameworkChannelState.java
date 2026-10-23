package com.btmy.wifi7hotspot;

/** Classifies an observed frequency only; a channel number alone cannot identify its band. */
public final class FrameworkChannelState {
    public enum Band { UNKNOWN, GHZ_24, GHZ_5, GHZ_6 }
    private FrameworkChannelState() {}
    public static Band bandFromFrequency(int frequencyMhz) {
        if (frequencyMhz >= 2412 && frequencyMhz <= 2484) return Band.GHZ_24;
        if (frequencyMhz >= 5000 && frequencyMhz <= 5895) return Band.GHZ_5;
        if (frequencyMhz == 5935 || (frequencyMhz >= 5955 && frequencyMhz <= 7115)) return Band.GHZ_6;
        return Band.UNKNOWN;
    }
}
