package com.btmy.wifi7hotspot;

import android.content.Context;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.os.LocaleList;
import java.util.Locale;

/**
 * API 29-compatible local language preference, without changing device or process locales.
 * 中文：兼容 API 29 的应用内语言偏好工具，仅作用于本地配置而不修改设备或进程全局区域设置。
 */
public final class LanguageSettings {
    private static final String PREFERENCES = "app_language";
    private static final String CHOICE = "choice";
    private LanguageSettings() {}
    /**
     * Loads the saved {@link AppLanguage.Choice} from preferences, defaulting to Chinese.
     * 中文：从本地偏好设置读取已保存的语言选项，缺失或类型异常时默认使用中文。
     */
    public static AppLanguage.Choice choice(Context context) {
        try {
            return AppLanguage.choice(context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).getString(CHOICE, "zh"));
        } catch (ClassCastException invalidPreference) {
            return AppLanguage.Choice.CHINESE;
        }
    }
    /**
     * Persists the selected {@link AppLanguage.Choice} asynchronously in private preferences.
     * 中文：将用户选择的语言选项异步持久化到应用私有偏好设置中。
     */
    public static void save(Context context, AppLanguage.Choice choice) {
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit().putString(CHOICE, choice.key).apply();
    }
    /**
     * Wraps a base {@link Context} with a localized {@link Configuration} matching the user's choice.
     * 中文：按用户语言选择为基准 {@link Context} 包装本地化 {@link Configuration}。
     */
    public static Context wrap(Context context) {
        LocaleList system = Resources.getSystem().getConfiguration().getLocales();
        Locale selected = AppLanguage.locale(choice(context), system.isEmpty() ? Locale.ENGLISH : system.get(0));
        Configuration config = new Configuration(context.getResources().getConfiguration());
        config.setLocales(new LocaleList(selected));
        config.setLayoutDirection(selected);
        return context.createConfigurationContext(config);
    }
    /**
     * Formats a {@code wifi7core} command line using the active locale of {@code context}.
     * 中文：使用 {@code context} 当前生效的区域设置构造 {@code wifi7core} 命令行。
     */
    public static String coreCommand(Context context, String arguments) {
        return AppLanguage.coreCommand(arguments, context.getResources().getConfiguration().getLocales().get(0));
    }
    /**
     * Returns the string resource ID describing the given language {@code choice}.
     * 中文：返回指定语言选项对应的界面显示文案资源 ID。
     */
    public static int choiceLabel(AppLanguage.Choice choice) {
        switch (choice) {
            case CHINESE: return R.string.language_chinese;
            case ENGLISH: return R.string.language_english;
            default: return R.string.language_system;
        }
    }
    /**
     * Translates local error categories into localized UI text; raw platform exception text is never shown.
     * 中文：将本地异常类别映射为本地化界面提示，绝不直接向用户展示原始平台异常文本。
     */
    public static String errorMessage(Context context, Throwable error) {
        int label = error instanceof ShellSession.CommandTimeoutException ? R.string.local_error_timeout
                : error instanceof SecurityException ? R.string.local_error_permission
                : error instanceof java.io.IOException ? R.string.local_error_channel
                : R.string.local_error_operation;
        return context.getString(label);
    }
}
