package com.btmy.wifi7hotspot;

import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;
import java.util.HashMap;
import java.util.Map;

/** Strict typed JSON adapter. Raw configuration and exception text are never exposed. */
public final class IdleTimeoutJson {
    private IdleTimeoutJson() {}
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
