package com.btmy.wifi7hotspot;

import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;
import java.util.HashMap;
import java.util.Map;

/**
 * Strict typed JSON adapter for idle-timeout reports; raw configuration and exception text are never exposed.
 * 中文：空闲超时报告的严格类型 JSON 适配层，绝不暴露原始配置内容或异常堆栈文本。
 */
public final class IdleTimeoutJson {
    private IdleTimeoutJson() {}
    /**
     * Parses and validates a bounded idle-timeout JSON response into an {@link IdleTimeoutReport}.
     * 中文：解析并校验有界的空闲超时 JSON 响应，生成 {@link IdleTimeoutReport}。
     */
    public static IdleTimeoutReport parse(String raw) throws JSONException {
        if (raw == null || raw.length() > 16384) throw new JSONException("Invalid idle-timeout response");
        JSONTokener tokens = new JSONTokener(raw);
        Object item = tokens.nextValue();
        if (!(item instanceof JSONObject) || tokens.nextClean() != 0) throw new JSONException("Invalid idle-timeout response");
        JSONObject json = (JSONObject) item;
        Map<String, Object> values = fields(json, "schema_version", "operation", "executor_uid", "requested_enabled",
                "write_state", "readback_state", "saved_enabled", "saved_timeout_ms", "error");
        if (json.has("requested_timeout_ms")) {
            Object timeout = json.get("requested_timeout_ms");
            values.put("requested_timeout_ms", timeout == JSONObject.NULL ? null : timeout);
        }
        values.put("runtime", fields(json.getJSONObject("runtime"), "state", "enabled", "timeout_ms", "source"));
        return IdleTimeoutReport.fromValues(values);
    }
    private static Map<String, Object> fields(JSONObject object, String... keys) throws JSONException {
        Map<String, Object> values = new HashMap<>();
        for (String key : keys) {
            Object value = object.get(key);
            values.put(key, value == JSONObject.NULL ? null : value);
        }
        return values;
    }
}
