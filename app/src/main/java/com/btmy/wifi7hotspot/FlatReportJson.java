package com.btmy.wifi7hotspot;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Bounded flat JSON parser for fixed enum/UUID reports; no nested objects or escaped private text.
 * 中文：面向固定枚举与 UUID 报告的有界扁平 JSON 解析器，禁止嵌套对象与转义隐私文本。
 */
public final class FlatReportJson {
    private FlatReportJson() {}
    private static final Pattern FIELD = Pattern.compile(
            "\\s*\"([a-z0-9_-]+)\"\\s*:\\s*(null|true|false|0|[1-9][0-9]*|\"[a-z0-9_-]+\")\\s*([,}])");
    /**
     * Parses a flat JSON object while rejecting Android JSON extensions, duplicate keys, and nesting.
     * 中文：解析扁平 JSON 对象，并在取值前拒绝 Android JSON 扩展语法、重复字段及嵌套结构。
     */
    public static Map<String, Object> parse(String raw) {
        if (raw == null || raw.length() > 4096) throw invalid();
        for (int i = 0; i < raw.length(); i++) {
            char character = raw.charAt(i);
            if (character < 32 && character != '\t' && character != '\r' && character != '\n') throw invalid();
        }
        String input = raw.trim();
        if (!input.startsWith("{")) throw invalid();
        Map<String, Object> values = new LinkedHashMap<>();
        Matcher matcher = FIELD.matcher(input);
        int offset = 1;
        while (offset < input.length()) {
            matcher.region(offset, input.length());
            if (!matcher.lookingAt() || values.containsKey(matcher.group(1))) throw invalid();
            String token = matcher.group(2);
            Object value;
            if (token.startsWith("\"")) value = token.substring(1, token.length() - 1);
            else if ("null".equals(token)) value = null;
            else if ("true".equals(token) || "false".equals(token)) value = Boolean.valueOf(token);
            else {
                try { value = Long.valueOf(token); }
                catch (NumberFormatException invalidNumber) { throw invalid(); }
            }
            values.put(matcher.group(1), value);
            offset = matcher.end();
            if ("}".equals(matcher.group(3))) {
                if (offset != input.length()) throw invalid();
                return values;
            }
        }
        throw invalid();
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("Invalid flat report"); }
}
