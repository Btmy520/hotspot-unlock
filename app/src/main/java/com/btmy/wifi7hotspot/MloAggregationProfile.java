package com.btmy.wifi7hotspot;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Fixed MLO aggregation profiles shared by the App and the root control script.
 * Channel/width values are table-driven; callers never submit arbitrary radio
 * parameters. The primary target is 2.4 GHz + 5 GHz; 5.2 + 5.8 is retired,
 * and 5 + 6 is reserved until 6 GHz is enabled.
 */
public final class MloAggregationProfile {
    public enum Band {
        BAND_2G4("2g4"), BAND_5G("5g"), BAND_6G("6g");

        public final String key;

        Band(String key) {
            this.key = key;
        }
    }

    public static final class Link {
        public final Band band;
        public final int channel, widthMhz, centerMhz;

        Link(Band band, int channel, int widthMhz, int centerMhz) {
            if (band == null) throw new IllegalArgumentException("Missing band");
            if (band == Band.BAND_2G4) {
                int expectedCenter = channel == 14 ? 2484 : 2407 + channel * 5;
                if (channel < 1 || channel > 14 || widthMhz != 20 || centerMhz != expectedCenter) {
                    throw new IllegalArgumentException("Invalid 2.4 GHz link");
                }
            } else {
                if (channel < 36 || channel > 177) throw new IllegalArgumentException("Invalid channel");
                if (widthMhz != 20 && widthMhz != 40 && widthMhz != 80 && widthMhz != 160) {
                    throw new IllegalArgumentException("Invalid width");
                }
                if (centerMhz < 5000 || centerMhz > 6000) throw new IllegalArgumentException("Invalid center");
            }
            this.band = band;
            this.channel = channel;
            this.widthMhz = widthMhz;
            this.centerMhz = centerMhz;
        }
    }

    public enum Profile {
        SINGLE_5G_LOW("single_5g_low", link(Band.BAND_5G, 36, 80, 5210)),
        // Retired: dual-5 GHz has no independent 5 GHz client path on the
        // current hardware; kept only for historical experiments.
        DUAL_5G_LOW_HIGH("dual_5g_low_high",
                link(Band.BAND_5G, 36, 80, 5210), link(Band.BAND_5G, 149, 80, 5775)),
        DUAL_2G4_5G("dual_2g4_5g",
                link(Band.BAND_2G4, 6, 20, 2437), link(Band.BAND_5G, 36, 80, 5210)),
        // Reserved: 36/160 needs DFS 52-64 and dual-5GHz concurrency; not a
        // current acceptance target.
        DUAL_5G_LOW_HIGH_160("dual_5g_low_high_160",
                link(Band.BAND_5G, 36, 160, 5250), link(Band.BAND_5G, 149, 80, 5775)),
        TRIPLE_5G("triple_5g",
                link(Band.BAND_5G, 36, 80, 5210), link(Band.BAND_5G, 149, 80, 5775),
                link(Band.BAND_5G, 165, 20, 5825));

        public final String key;
        public final List<Link> links;

        Profile(String key, Link... links) {
            if (key == null || key.isEmpty()) throw new IllegalArgumentException("Missing key");
            if (links.length < 1 || links.length > 3) throw new IllegalArgumentException("Invalid link count");
            this.key = key;
            this.links = Collections.unmodifiableList(java.util.Arrays.asList(links));
        }
    }

    private MloAggregationProfile() {}

    /** Current main target: 2.4 GHz + 5.2 GHz. */
    public static Profile primary() {
        return Profile.DUAL_2G4_5G;
    }

    public static Profile fromKey(String key) {
        for (Profile profile : Profile.values()) {
            if (profile.key.equals(key)) return profile;
        }
        throw new IllegalArgumentException("Unknown MLO aggregation profile");
    }

    public static List<String> keys() {
        List<String> result = new ArrayList<>();
        for (Profile profile : Profile.values()) result.add(profile.key);
        return Collections.unmodifiableList(result);
    }

    private static Link link(Band band, int channel, int widthMhz, int centerMhz) {
        return new Link(band, channel, widthMhz, centerMhz);
    }
}
