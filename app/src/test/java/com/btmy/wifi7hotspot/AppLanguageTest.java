package com.btmy.wifi7hotspot;

import java.util.Locale;

/** Host-only language mapping; no Android locale or device changes. */
public final class AppLanguageTest {
    private static int checks;
    public static void main(String[] args) {
        check(AppLanguage.choice(null) == AppLanguage.Choice.SYSTEM, "absent preference follows system");
        for (String invalid : new String[]{"", "ZH", "zh-CN", "fr", "invalid", "SYSTEM"}) {
            check(AppLanguage.choice(invalid) == AppLanguage.Choice.SYSTEM, "unknown stored preference safely follows system");
        }
        for (AppLanguage.Choice choice : AppLanguage.Choice.values()) {
            check(AppLanguage.choice(choice.key) == choice, "stored key roundtrip");
            check(AppLanguage.at(choice.ordinal()) == choice, "dialog option roundtrip");
        }
        check(AppLanguage.at(-1) == AppLanguage.Choice.SYSTEM && AppLanguage.at(99) == AppLanguage.Choice.SYSTEM, "invalid selection defaults safely");
        for (Locale system : new Locale[]{Locale.ENGLISH, Locale.CHINESE, Locale.TAIWAN, Locale.FRANCE, Locale.ROOT, new Locale("ar")}) {
            check(AppLanguage.locale(AppLanguage.Choice.CHINESE, system).equals(Locale.SIMPLIFIED_CHINESE), "Chinese choice overrides every system locale");
            check(AppLanguage.locale(AppLanguage.Choice.ENGLISH, system).equals(Locale.ENGLISH), "English choice overrides every system locale");
            String expected = "zh".equals(system.getLanguage()) ? "zh" : "en";
            check(AppLanguage.language(AppLanguage.locale(AppLanguage.Choice.SYSTEM, system)).equals(expected), "follow-system maps supported resource language");
        }
        check(AppLanguage.locale(AppLanguage.Choice.SYSTEM, null).equals(Locale.ENGLISH), "missing system locale falls back to English");
        Locale original = Locale.getDefault();
        try {
            Locale.setDefault(Locale.CHINESE);
            check(AppLanguage.coreCommand("stop", Locale.ENGLISH).equals("/data/local/tmp/wifi7core --lang en stop"), "core follows selected resources rather than process default");
            Locale.setDefault(Locale.ENGLISH);
            check(AppLanguage.coreCommand("idle-timeout status --json", Locale.CHINESE).equals("/data/local/tmp/wifi7core --lang zh idle-timeout status --json"), "JSON request still selects log language explicitly");
        } finally { Locale.setDefault(original); }
        check(AppLanguage.coreCommand("status --json", Locale.FRANCE).contains("--lang en"), "core fallback matches English fallback resources");
        System.out.println("PASS: " + checks + " language assertions");
    }
    private static void check(boolean value, String description) {
        checks++;
        if (!value) throw new AssertionError(description);
    }
}
