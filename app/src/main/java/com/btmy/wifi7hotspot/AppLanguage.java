package com.btmy.wifi7hotspot;

import java.util.Locale;

/**
 * Stable stored choices and the language shared by App resources and core commands.
 * 中文：提供稳定的语言持久化选项，并统一应用资源与核心命令使用的语言。
 */
public final class AppLanguage {
    /**
     * Persisted language choices: {@code SYSTEM}, {@code CHINESE}, and {@code ENGLISH}.
     * 中文：持久化的语言选项枚举：跟随系统（{@code SYSTEM}）、中文（{@code CHINESE}）与英文（{@code ENGLISH}）。
     */
    public enum Choice { SYSTEM("system"), CHINESE("zh"), ENGLISH("en");
        /** Stable preference storage key for this choice. 中文：该选项对应的稳定存储键。 */
        public final String key;
        Choice(String key) { this.key = key; }
    }
    private AppLanguage() {}
    /**
     * Resolves a stored key to a {@link Choice}, defaulting to {@link Choice#SYSTEM}.
     * 中文：将存储键值解析为语言选项，未匹配时默认回退为 {@link Choice#SYSTEM}。
     */
    public static Choice choice(String stored) {
        for (Choice choice : Choice.values()) if (choice.key.equals(stored)) return choice;
        return Choice.SYSTEM;
    }
    /**
     * Returns the {@link Choice} at the given ordinal index, or {@link Choice#SYSTEM} if out of range.
     * 中文：按序号返回对应的语言选项，索引越界时返回 {@link Choice#SYSTEM}。
     */
    public static Choice at(int position) {
        return position >= 0 && position < Choice.values().length ? Choice.values()[position] : Choice.SYSTEM;
    }
    /**
     * Resolves a locale to a supported core language code ({@code "zh"} or {@code "en"}).
     * Only languages shipped by the App may be selected for core messages.
     * 中文：将区域设置映射为核心命令支持的语言代码（{@code "zh"} 或 {@code "en"}），仅允许使用应用内置语言。
     */
    public static String language(Locale locale) {
        return locale != null && "zh".equalsIgnoreCase(locale.getLanguage()) ? "zh" : "en";
    }
    /**
     * Resolves the effective app {@link Locale} from a user choice and the system locale.
     * 中文：结合用户语言选项与系统区域设置，计算应用实际生效的 {@link Locale}。
     */
    public static Locale locale(Choice choice, Locale system) {
        if (choice == Choice.CHINESE) return Locale.SIMPLIFIED_CHINESE;
        if (choice == Choice.ENGLISH) return Locale.ENGLISH;
        return "zh".equals(language(system)) ? Locale.SIMPLIFIED_CHINESE : Locale.ENGLISH;
    }
    /**
     * Builds a {@code wifi7core} command line prefixed with the resolved {@code --lang} flag.
     * 中文：构造带有解析后 {@code --lang} 参数的 {@code wifi7core} 核心命令行。
     */
    public static String coreCommand(String arguments, Locale locale) {
        return "/data/local/tmp/wifi7core --lang " + language(locale) + " " + arguments;
    }
}
