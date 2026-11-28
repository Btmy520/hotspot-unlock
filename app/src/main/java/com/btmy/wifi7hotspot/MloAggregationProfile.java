package com.btmy.wifi7hotspot;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Fixed MLO aggregation profiles shared by the App and the root control script.
 * Channel/width values are table-driven; callers never submit arbitrary radio parameters.
 * Primary target is 2.4 GHz + 5 GHz; 5.2 + 5.8 is retired; 5 + 6 is reserved until 6 GHz is enabled.
 * 中文：App 与 Root 控制脚本共享的固定 MLO 聚合配置表。信道与带宽由查表驱动，
 * 调用方不可提交任意射频参数；主目标为 2.4 GHz + 5 GHz，双 5 GHz 已退役，5 + 6 GHz 预留。
 */
public final class MloAggregationProfile {
    /**
     * Radio frequency bands used in profiles: BAND_2G4 (2.4 GHz), BAND_5G (5 GHz), BAND_6G (6 GHz).
     * 中文：聚合配置使用的射频频段枚举：BAND_2G4（2.4 GHz）、BAND_5G（5 GHz）与 BAND_6G（6 GHz）。
     */
    public enum Band {
        BAND_2G4("2g4"), BAND_5G("5g"), BAND_6G("6g");

        /** Canonical wire key for this frequency band. 中文：该频段的规范序列化键值。 */
        public final String key;

        Band(String key) {
            this.key = key;
        }
    }

    /**
     * Immutable validated radio link entry within an MLO aggregation profile.
     * 中文：MLO 聚合配置中经过校验的不可变射频链路条目。
     */
    public static final class Link {
        /** Operating frequency band for this link. 中文：该链路的工作频段。 */
        public final Band band;
        /**
         * Primary channel number, channel width in MHz, and center frequency in MHz.
         * 中文：主信道号、信道带宽（MHz）与中心频率（MHz）。
         */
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

    /**
     * Table-driven MLO link aggregation profiles shared with the control script.
     * 中文：与控制脚本共享的表驱动 MLO 链路聚合配置枚举。
     */
    public enum Profile {
        /** Single 5 GHz low-band link (ch 36, 80 MHz). 中文：单链路 5 GHz 低频段配置（36 信道，80 MHz）。 */
        SINGLE_5G_LOW("single_5g_low", link(Band.BAND_5G, 36, 80, 5210)),
        // Retired: dual-5 GHz has no independent 5 GHz client path on the
        // current hardware; kept only for historical experiments.
        /** Retired dual 5 GHz low+high profile (ch 36/80 + ch 149/80). 中文：已退役的双 5 GHz 低高组合配置。 */
        DUAL_5G_LOW_HIGH("dual_5g_low_high",
                link(Band.BAND_5G, 36, 80, 5210), link(Band.BAND_5G, 149, 80, 5775)),
        /** Primary 2.4 GHz + 5 GHz dual-band profile (ch 6/20 + ch 36/80). 中文：主力 2.4 GHz + 5 GHz 双频配置。 */
        DUAL_2G4_5G("dual_2g4_5g",
                link(Band.BAND_2G4, 6, 20, 2437), link(Band.BAND_5G, 36, 80, 5210)),
        // Reserved: 36/160 needs DFS 52-64 and dual-5GHz concurrency; not a
        // current acceptance target.
        /** Reserved dual 5 GHz 160+80 MHz profile (ch 36/160 + ch 149/80). 中文：预留的双 5 GHz 160+80 MHz 配置。 */
        DUAL_5G_LOW_HIGH_160("dual_5g_low_high_160",
                link(Band.BAND_5G, 36, 160, 5250), link(Band.BAND_5G, 149, 80, 5775)),
        /** Experimental triple 5 GHz profile (ch 36/80 + ch 149/80 + ch 165/20). 中文：实验性三 5 GHz 链路配置。 */
        TRIPLE_5G("triple_5g",
                link(Band.BAND_5G, 36, 80, 5210), link(Band.BAND_5G, 149, 80, 5775),
                link(Band.BAND_5G, 165, 20, 5825));

        /** Canonical profile identifier passed to the control script. 中文：传递给控制脚本的规范配置标识键。 */
        public final String key;
        /** Unmodifiable list of radio links defined by this profile. 中文：该配置包含的不可变射频链路列表。 */
        public final List<Link> links;

        Profile(String key, Link... links) {
            if (key == null || key.isEmpty()) throw new IllegalArgumentException("Missing key");
            if (links.length < 1 || links.length > 3) throw new IllegalArgumentException("Invalid link count");
            this.key = key;
            this.links = Collections.unmodifiableList(java.util.Arrays.asList(links));
        }
    }

    private MloAggregationProfile() {}

    /**
     * Returns the current primary MLO target profile (2.4 GHz + 5.2 GHz).
     * 中文：返回当前主目标 MLO 聚合配置（2.4 GHz + 5.2 GHz）。
     */
    public static Profile primary() {
        return Profile.DUAL_2G4_5G;
    }

    /**
     * Resolves an aggregation profile by its canonical key, throwing if unknown.
     * 中文：根据规范键值查找对应的 MLO 聚合配置，未知时抛出异常。
     */
    public static Profile fromKey(String key) {
        for (Profile profile : Profile.values()) {
            if (profile.key.equals(key)) return profile;
        }
        throw new IllegalArgumentException("Unknown MLO aggregation profile");
    }

    /**
     * Returns an unmodifiable list of all defined profile keys in declaration order.
     * 中文：按声明顺序返回所有已定义聚合配置键值的不可变列表。
     */
    public static List<String> keys() {
        List<String> result = new ArrayList<>();
        for (Profile profile : Profile.values()) result.add(profile.key);
        return Collections.unmodifiableList(result);
    }

    private static Link link(Band band, int channel, int widthMhz, int centerMhz) {
        return new Link(band, channel, widthMhz, centerMhz);
    }
}
