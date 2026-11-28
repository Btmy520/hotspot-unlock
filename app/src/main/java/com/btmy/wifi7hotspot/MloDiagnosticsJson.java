package com.btmy.wifi7hotspot;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

/**
 * Bounded typed JSON adapter for MLO diagnostics. Exports exclude addresses, credentials, and raw errors.
 * 中文：有界强类型的 MLO 诊断 JSON 适配器，重构导出结果不包含地址、凭据与原始错误文本。
 */
public final class MloDiagnosticsJson {
    private MloDiagnosticsJson() {}
    /**
     * Parses a bounded diagnostic JSON payload into a validated {@link MloDiagnosticsReport}.
     * 中文：将有界诊断 JSON 载荷解析并校验为 {@link MloDiagnosticsReport}。
     */
    public static MloDiagnosticsReport parse(String raw) throws JSONException {
        if (raw == null || raw.length() > 32768) throw new JSONException("Invalid MLO diagnostic response");
        JSONTokener tokens = new JSONTokener(raw);
        Object value = tokens.nextValue();
        if (!(value instanceof JSONObject) || tokens.nextClean() != 0) throw new JSONException("Invalid MLO diagnostic response");
        JSONObject json = (JSONObject) value;
        Map<String, Object> values = fields(json, "schema_version", "executor_uid", "identity_status", "standard_wifi_mlo_api",
                "ap_mlo_control", "hbs_control", "ap_mlo_runtime", "hbs_runtime");
        values.put("framework_gate", fields(json.getJSONObject("framework_gate"), "state", "status"));
        values.put("framework_resources", fields(json.getJSONObject("framework_resources"), "status", "max_mlds", "bridged_supported"));
        for (String key : new String[]{"wifi_hal", "hostapd_hal"}) {
            values.put(key, fields(json.getJSONObject(key), "status", "interface_version"));
        }
        JSONObject rawAp = json.getJSONObject("ap_snapshot");
        Map<String, Object> ap = fields(rawAp, "state", "status", "ap_interface_count");
        JSONArray rawInterfaces = rawAp.getJSONArray("interfaces");
        if (rawInterfaces.length() > 32) throw new JSONException("Too many AP interfaces");
        List<Object> interfaces = new ArrayList<>();
        for (int i = 0; i < rawInterfaces.length(); i++) interfaces.add(fields(rawInterfaces.getJSONObject(i),
                "name", "frequency_mhz", "band", "channel", "width", "center1_mhz", "center2_mhz"));
        ap.put("interfaces", interfaces);
        values.put("ap_snapshot", ap);
        return MloDiagnosticsReport.fromValues(values);
    }
    private static Map<String, Object> fields(JSONObject json, String... keys) throws JSONException {
        Map<String, Object> values = new LinkedHashMap<>();
        for (String key : keys) {
            Object value = json.get(key);
            values.put(key, value == JSONObject.NULL ? null : value);
        }
        return values;
    }
    /**
     * Reconstructs a bounded, sanitized JSON export with scope metadata and capture timestamp.
     * 中文：重构并导出有界脱敏的诊断 JSON 字符串，附加范围标识与捕获时间戳。
     */
    public static String export(MloDiagnosticsReport report, long capturedAtMs) throws JSONException {
        if (capturedAtMs < 0) throw new JSONException("Invalid snapshot time");
        Map<String, Object> values = report.toValues();
        values.put("report_scope", "mlo_diagnostic_snapshot_not_activation");
        values.put("captured_at_epoch_ms", capturedAtMs);
        String result = encode(values).toString();
        if (result.length() > 32768) throw new JSONException("Diagnostic export too large");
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
