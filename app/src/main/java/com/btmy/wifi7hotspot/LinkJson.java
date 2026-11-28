package com.btmy.wifi7hotspot;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * JSON boundary for AP interface observations; unknown fields and raw output never reach the clipboard.
 * 中文：AP 接口观测数据的 JSON 边界适配层，未知字段与原始命令输出绝不会被复制到剪贴板。
 */
public final class LinkJson {
    private LinkJson() {}
    /**
     * Parses and validates a bounded {@code iw dev} AP-interface JSON payload into a {@link LinkReport}.
     * 中文：解析并校验有界的 AP 接口观测 JSON 响应，生成 {@link LinkReport}。
     */
    public static LinkReport parse(String raw) throws JSONException {
        if (raw == null || raw.length() > 32768) throw new JSONException("Invalid link response");
        JSONTokener tokens = new JSONTokener(raw);
        Object value = tokens.nextValue();
        if (!(value instanceof JSONObject) || tokens.nextClean() != 0) throw new JSONException("Invalid link response");
        JSONObject json = (JSONObject) value;
        Map<String, Object> values = fields(json, "schema_version", "executor_uid", "state", "ap_interface_count",
                "ap_mlo_runtime", "hbs_runtime");
        JSONArray rawInterfaces = json.getJSONArray("interfaces");
        if (rawInterfaces.length() > 32) throw new JSONException("Too many interfaces");
        List<Object> interfaces = new ArrayList<>();
        for (int i = 0; i < rawInterfaces.length(); i++) {
            interfaces.add(fields(rawInterfaces.getJSONObject(i), "name", "frequency_mhz", "band", "channel",
                    "width", "center1_mhz", "center2_mhz"));
        }
        values.put("interfaces", interfaces);
        JSONArray rawChecks = json.getJSONArray("checks");
        if (rawChecks.length() > 2) throw new JSONException("Too many checks");
        List<Object> checks = new ArrayList<>();
        for (int i = 0; i < rawChecks.length(); i++) checks.add(fields(rawChecks.getJSONObject(i), "source", "status"));
        values.put("checks", checks);
        return LinkReport.fromValues(values);
    }

    private static Map<String, Object> fields(JSONObject json, String... keys) throws JSONException {
        Map<String, Object> values = new HashMap<>();
        for (String key : keys) {
            Object value = json.get(key);
            values.put(key, value == JSONObject.NULL ? null : value);
        }
        return values;
    }

    /**
     * Exports only allowlisted observation fields; draft settings and private Wi-Fi identity are excluded.
     * 中文：仅按白名单导出观测字段，排除草稿设置及 SSID、密码、MAC 等隐私 Wi-Fi 身份信息。
     */
    public static String export(LinkReport report, long capturedAtMs) throws JSONException {
        JSONObject json = new JSONObject();
        json.put("schema_version", 1);
        json.put("report_scope", "ap_interface_snapshot_not_mlo_links");
        json.put("source", "iw dev");
        json.put("captured_at_epoch_ms", capturedAtMs);
        json.put("executor_uid", nullable(report.executorUid));
        json.put("state", report.state.wire);
        json.put("ap_interface_count", nullable(report.apInterfaceCount));
        JSONArray interfaces = new JSONArray();
        for (LinkReport.InterfaceObservation observation : report.interfaces) {
            JSONObject item = new JSONObject();
            item.put("name", observation.name);
            item.put("frequency_mhz", nullable(observation.frequencyMhz));
            item.put("band", nullable(observation.band));
            item.put("channel", nullable(observation.channel));
            item.put("width", nullable(observation.width));
            item.put("center1_mhz", nullable(observation.center1Mhz));
            item.put("center2_mhz", nullable(observation.center2Mhz));
            interfaces.put(item);
        }
        json.put("interfaces", interfaces);
        json.put("ap_mlo_runtime", "unknown");
        json.put("hbs_runtime", "unknown");
        JSONArray checks = new JSONArray();
        for (LinkReport.Check check : report.checks) {
            JSONObject item = new JSONObject();
            item.put("source", check.source);
            item.put("status", check.status);
            checks.put(item);
        }
        json.put("checks", checks);
        return json.toString(2);
    }
    private static Object nullable(Object value) { return value == null ? JSONObject.NULL : value; }
}
