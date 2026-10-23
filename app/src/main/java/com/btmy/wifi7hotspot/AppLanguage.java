package com.btmy.wifi7hotspot;

import java.util.Locale;

/** Stable stored choices and the language shared by App resources and core commands. */
public final class AppLanguage {
    public enum Choice { SYSTEM("system"), CHINESE("zh"), ENGLISH("en");
        public final String key;
        Choice(String key) { this.key = key; }
    }
    private AppLanguage() {}
    public static Choice choice(String stored) {
        for (Choice choice : Choice.values()) if (choice.key.equals(stored)) return choice;
        return Choice.SYSTEM;
    }
    public static Choice at(int position) {
        return position >= 0 && position < Choice.values().length ? Choice.values()[position] : Choice.SYSTEM;
    }
    /** Only languages shipped by the App may be selected for core messages. */
    public static String language(Locale locale) {
        return locale != null && "zh".equalsIgnoreCase(locale.getLanguage()) ? "zh" : "en";
    }
    public static Locale locale(Choice choice, Locale system) {
        if (choice == Choice.CHINESE) return Locale.SIMPLIFIED_CHINESE;
        if (choice == Choice.ENGLISH) return Locale.ENGLISH;
        return "zh".equals(language(system)) ? Locale.SIMPLIFIED_CHINESE : Locale.ENGLISH;
    }
    public static String coreCommand(String arguments, Locale locale) {
        return "/data/local/tmp/wifi7core --lang " + language(locale) + " " + arguments;
    }
}
