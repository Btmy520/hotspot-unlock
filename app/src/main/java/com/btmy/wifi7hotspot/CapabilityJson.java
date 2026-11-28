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
 * Android JSON adapter for capability snapshots; the validated model and lifecycle remain host-testable.
 * 中文：能力快照的 Android JSON 适配层；经校验的数据模型与生命周期状态保持可在主机端独立测试。
 */
public final class CapabilityJson {
    private CapabilityJson() {}

    /**
     * Parses and validates a bounded capability JSON payload into a {@link CapabilityReport}.
     * 中文：解析并校验有界的能力查询 JSON 响应，生成 {@link CapabilityReport}。
     */
    public static CapabilityReport parse(String raw) throws JSONException {
        if (raw == null || raw.length() > 32768) throw new JSONException("Invalid capability response");
        JSONTokener tokens = new JSONTokener(raw);
        Object value = tokens.nextValue();
        if (!(value instanceof JSONObject) || tokens.nextClean() != 0) throw new JSONException("Invalid capability response");
        JSONObject json = (JSONObject) value;
        Map<String, Object> values = new HashMap<>();
        for (String key : new String[]{"schema_version", "executor_uid", "softap_mlo", "bridged_ap",
                "dbs", "driver_dual_ap", "ap_mlo_control", "hbs_control"}) {
            Object field = json.get(key);
            values.put(key, field == JSONObject.NULL ? null : field);
        }
        JSONObject six = json.getJSONObject("six_ghz");
        Map<String, Object> sixValues = new HashMap<>();
        sixValues.put("state", six.get("state"));
        JSONArray rawChannels = six.getJSONArray("channels");
        if (rawChannels.length() > 233) throw new JSONException("Too many channels");
        List<Object> channels = new ArrayList<>();
        for (int i = 0; i < rawChannels.length(); i++) channels.add(rawChannels.get(i));
        sixValues.put("channels", channels);
        values.put("six_ghz", sixValues);
        JSONArray rawChecks = json.getJSONArray("checks");
        if (rawChecks.length() > 5) throw new JSONException("Too many checks");
        List<Object> checks = new ArrayList<>();
        for (int i = 0; i < rawChecks.length(); i++) {
            JSONObject rawCheck = rawChecks.getJSONObject(i);
            Map<String, Object> check = new HashMap<>();
            check.put("source", rawCheck.get("source"));
            check.put("status", rawCheck.get("status"));
            checks.add(check);
        }
        values.put("checks", checks);
        return CapabilityReport.fromValues(values);
    }

    /**
     * Rebuilds an allowlisted capability JSON report; SSIDs, passwords, MACs and raw errors are never copied.
     * 中文：按白名单重建可导出的能力 JSON 报告，绝不复制 SSID、密码、MAC 地址或原始错误文本。
     */
    public static String export(CapabilityReport report, long capturedAtMs) throws JSONException {
        JSONObject json = new JSONObject();
        json.put("schema_version", 1);
        json.put("report_scope", "capability_snapshot_not_runtime");
        json.put("captured_at_epoch_ms", capturedAtMs);
        json.put("executor_uid", report.executorUid == null ? JSONObject.NULL : report.executorUid);
        json.put("softap_mlo", report.softapMlo.wire);
        json.put("bridged_ap", report.bridgedAp.wire);
        json.put("dbs", report.dbs.wire);
        json.put("driver_dual_ap", report.driverDualAp.wire);
        JSONObject six = new JSONObject();
        six.put("state", report.sixGhzState.wire);
        six.put("channels", new JSONArray(report.sixGhzChannels));
        json.put("six_ghz", six);
        json.put("ap_mlo_control", "not_implemented");
        json.put("hbs_control", "not_implemented");
        JSONArray checks = new JSONArray();
        for (CapabilityReport.Check check : report.checks) {
            JSONObject item = new JSONObject();
            item.put("source", check.source);
            item.put("status", check.status);
            checks.put(item);
        }
        json.put("checks", checks);
        return json.toString(2);
    }
}
