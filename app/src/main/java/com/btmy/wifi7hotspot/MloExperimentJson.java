package com.btmy.wifi7hotspot;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

/**
 * Bounded Android JSON adapter for MLO experiment reports; semantic validation is shared with host tests.
 * 中文：用于 MLO 实验报告的有界 Android JSON 适配器，其语义校验同时受主机端测试覆盖。
 */
public final class MloExperimentJson {
    private MloExperimentJson() {}
    /**
     * Validates strict JSON syntax/nesting and parses a raw payload into {@link MloExperimentReport}.
     * 中文：校验严格的 JSON 语法与嵌套深度，并将原始载荷解析为 {@link MloExperimentReport}。
     */
    public static MloExperimentReport parse(String raw) throws JSONException {
        if (raw == null || raw.length() > 32768) throw new JSONException("Invalid experiment response");
        validateNesting(raw);
        JSONTokener tokens = new JSONTokener(raw);
        Object value = tokens.nextValue();
        if (!(value instanceof JSONObject) || tokens.nextClean() != 0) throw new JSONException("Invalid experiment response");
        return MloExperimentReport.fromValues(object((JSONObject) value, 0));
    }
    // Android JSONTokener descends eagerly; bound nesting before it reaches the Java stack.
    private static void validateNesting(String raw) throws JSONException {
        int depth = 0;
        char quote = 0;
        char previous = 0;
        boolean escaped = false;
        for (int i = 0; i < raw.length(); i++) {
            char character = raw.charAt(i);
            if (quote != 0) {
                if (escaped) escaped = false;
                else if (character == '\\') escaped = true;
                else if (character == quote) quote = 0;
            } else if (character == '/' || character == '#') {
                // Core emits canonical JSON. Android comments can otherwise hide quotes/depth.
                throw new JSONException("Experiment comments are not allowed");
            } else if (character == '\'') {
                throw new JSONException("Experiment strings require double quotes");
            } else if (character == '"') {
                // Android accepts quotes inside bare names. Only real string starts count here.
                if (previous != 0 && previous != '{' && previous != '[' && previous != ':' && previous != ',') {
                    throw new JSONException("Invalid experiment string boundary");
                }
                quote = character;
            } else if (character == '{' || character == '[') {
                if (++depth > 7) throw new JSONException("Experiment nesting limit");
            } else if (character == '}' || character == ']') {
                if (--depth < 0) throw new JSONException("Invalid experiment nesting");
            }
            if (character != ' ' && character != '\t' && character != '\r' && character != '\n') previous = character;
        }
        if (depth != 0 || quote != 0) throw new JSONException("Invalid experiment nesting");
    }
    private static Map<String, Object> object(JSONObject value, int depth) throws JSONException {
        if (depth > 6 || value.length() > 32) throw new JSONException("Experiment object limit");
        Map<String, Object> result = new LinkedHashMap<>();
        Iterator<String> keys = value.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            result.put(key, decode(value.get(key), depth + 1));
        }
        return result;
    }
    private static Object decode(Object value, int depth) throws JSONException {
        if (depth > 6) throw new JSONException("Experiment nesting limit");
        if (value == JSONObject.NULL) return null;
        if (value instanceof JSONObject) return object((JSONObject) value, depth);
        if (value instanceof JSONArray) {
            JSONArray array = (JSONArray) value;
            if (array.length() > 32) throw new JSONException("Experiment array limit");
            List<Object> result = new ArrayList<>();
            for (int i = 0; i < array.length(); i++) result.add(decode(array.get(i), depth + 1));
            return result;
        }
        return value;
    }
    /**
     * Reconstructs a bounded, whitelisted JSON export with read-only scope and capture timestamp.
     * 中文：重构并导出有界白名单的实验报告 JSON 字符串，附加只读范围标识与捕获时间戳。
     */
    public static String export(MloExperimentReport report, long capturedAtMs) throws JSONException {
        if (capturedAtMs < 0) throw new JSONException("Invalid snapshot time");
        Map<String, Object> values = report.toValues();
        values.put("report_scope", "ap_mlo_plan_and_read_only_preflight_not_activation");
        values.put("captured_at_epoch_ms", capturedAtMs);
        String result = encode(values).toString();
        if (result.length() > 32768) throw new JSONException("Experiment export limit");
        return result;
    }
    private static Object encode(Object value) throws JSONException {
        if (value == null) return JSONObject.NULL;
        if (value instanceof Map) {
            JSONObject result = new JSONObject();
            for (Map.Entry<?, ?> entry : ((Map<?, ?>) value).entrySet()) result.put((String) entry.getKey(), encode(entry.getValue()));
            return result;
        }
        if (value instanceof List) {
            JSONArray result = new JSONArray();
            for (Object item : (List<?>) value) result.put(encode(item));
            return result;
        }
        return value;
    }
}
