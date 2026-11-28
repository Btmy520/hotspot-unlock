package com.btmy.wifi7hotspot.compat;

/**
 * Compile-time and D8/R8 desugaring verification contract for JDK 25 language features targeting
 * Android 13+ (minSdk 33). Uses only desugar-safe syntax (records, sealed types, switch patterns,
 * unnamed variables, and JEP 513 flexible constructor bodies) without calling ART-missing APIs.
 *
 * <p>中文：面向 Android 13+（minSdk 33）的 JDK 25 语言特性与 D8/R8 脱糖验证契约。
 * 仅使用可安全脱糖的编译期语法（record、sealed、switch 模式匹配、未命名变量与 JEP 513
 * 构造体前置校验），不触碰低版本 Android ART 缺失的运行时标准库 API。
 */
public final class Jdk25SyntaxContract {

    private Jdk25SyntaxContract() {}

    /**
     * Sealed RF tier descriptor exercised through Java 21-25 pattern-matching switch.
     * 中文：用于验证 Java 21-25 sealed 类型与 switch 模式匹配脱糖的射频档位模型。
     */
    public sealed interface BandTier permits LegacyBand, HighSpeedBand {}

    /**
     * Base descriptor demonstrating JEP 513 flexible constructor validation prior to {@code super()}.
     * 中文：用于演示 JDK 25（JEP 513）在 {@code super()} 之前执行参数校验的基类。
     */
    public abstract static class ValidatedLabel {
        private final String normalizedLabel;

        protected ValidatedLabel(String normalizedLabel) {
            this.normalizedLabel = normalizedLabel;
        }

        public final String normalizedLabel() {
            return normalizedLabel;
        }
    }

    /**
     * Concrete subclass invoking validation before {@code super(...)} (JDK 25 JEP 513).
     * 中文：利用 JDK 25 灵活构造体在 {@code super(...)} 调用前完成非空裁剪与校验的子类。
     */
    public static final class SafeBandLabel extends ValidatedLabel {
        public SafeBandLabel(String raw) {
            // JDK 25 (JEP 513): validate and normalize before delegating to super(...).
            if (raw == null || raw.isBlank()) {
                throw new IllegalArgumentException("Band label must not be blank");
            }
            var trimmed = raw.trim();
            super(trimmed);
        }
    }

    /** 2.4 GHz legacy compatibility band record. 中文：2.4 GHz 兼容频段记录类型。 */
    public record LegacyBand(int maxWidthMhz) implements BandTier {}

    /** 5/6 GHz wide-channel band record. 中文：5/6 GHz 宽频段记录类型。 */
    public record HighSpeedBand(String bandKey, int maxWidthMhz, boolean requiresRoot)
            implements BandTier {}

    /**
     * Formats a compact descriptor using switch pattern matching and unnamed variables ({@code _}).
     * 中文：使用 switch 模式匹配与未命名变量（{@code _}）格式化频段摘要。
     */
    public static String describe(BandTier tier) {
        return switch (tier) {
            case LegacyBand(int width) -> "2.4g/" + width + "MHz";
            case HighSpeedBand(var key, int width, _) -> key + "/" + width + "MHz";
        };
    }
}
