package com.btmy.wifi7hotspot;

import android.content.Context;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.os.LocaleList;
import java.util.Locale;

/** API 29-compatible local language preference, without changing device/process locales. */
public final class LanguageSettings {
    private static final String PREFERENCES = "app_language";
    private static final String CHOICE = "choice";
    private LanguageSettings() {}
    public static AppLanguage.Choice choice(Context context) {
        try {
            return AppLanguage.choice(context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).getString(CHOICE, "system"));
        } catch (ClassCastException invalidPreference) {
            return AppLanguage.Choice.SYSTEM;
        }
    }
    public static void save(Context context, AppLanguage.Choice choice) {
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit().putString(CHOICE, choice.key).apply();
    }
    public static Context wrap(Context context) {
        LocaleList system = Resources.getSystem().getConfiguration().getLocales();
        Locale selected = AppLanguage.locale(choice(context), system.isEmpty() ? Locale.ENGLISH : system.get(0));
        Configuration config = new Configuration(context.getResources().getConfiguration());
        config.setLocales(new LocaleList(selected));
        config.setLayoutDirection(selected);
        return context.createConfigurationContext(config);
    }
    public static String coreCommand(Context context, String arguments) {
        return AppLanguage.coreCommand(arguments, context.getResources().getConfiguration().getLocales().get(0));
    }
    public static int choiceLabel(AppLanguage.Choice choice) {
        switch (choice) {
            case CHINESE: return R.string.language_chinese;
            case ENGLISH: return R.string.language_english;
            default: return R.string.language_system;
        }
    }
    /** Translate local error categories; raw platform exception text is not a user-facing message. */
    public static String errorMessage(Context context, Throwable error) {
        int label = error instanceof ShellSession.CommandTimeoutException ? R.string.local_error_timeout
                : error instanceof SecurityException ? R.string.local_error_permission
                : error instanceof java.io.IOException ? R.string.local_error_channel
                : R.string.local_error_operation;
        return context.getString(label);
    }
}
