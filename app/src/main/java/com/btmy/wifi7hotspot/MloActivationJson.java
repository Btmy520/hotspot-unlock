package com.btmy.wifi7hotspot;

import java.util.Map;

/**
 * Strict flat-JSON codec for the fixed MLO activation report.
 * 中文：用于固定 MLO 激活报告的严格扁平 JSON 编解码器。
 */
public final class MloActivationJson {
    private MloActivationJson() {}

    /**
     * Parses and validates a raw JSON string into a typed {@link MloActivationReport}.
     * 中文：将原始 JSON 字符串解析并校验为强类型的 {@link MloActivationReport}。
     */
    public static MloActivationReport parse(String raw) {
        return MloActivationReport.fromValues(FlatReportJson.parse(raw));
    }

    /**
     * Exports only the typed whitelist with SSID and password redacted; raw script output is never echoed.
     * 中文：仅导出强类型白名单字段并脱敏 SSID 与密码，绝不回显原始脚本输出。
     */
    public static String export(MloActivationReport report) {
        Map<String, Object> values = report.toValues();
        // Clipboard reports never carry the generated SSID or credential.
        values.put("ssid", null);
        values.put("password", null);
        StringBuilder json = new StringBuilder("{");
        String[] keys = {
                "schema_version", "operation", "executor_uid", "status", "error", "detail",
                "iface", "ifindex", "wiphy", "ssid", "password", "channel", "width_mhz",
                "mld_id", "mld_link_id", "native_state", "kernel_link_present",
                "kernel_frequency_mhz", "kernel_width_enum", "kernel_center1_mhz",
                "baseline_restored"
        };
        for (String key : keys) {
            if (json.length() > 1) json.append(',');
            json.append('"').append(key).append("\":");
            Object value = values.get(key);
            if (value == null) json.append("null");
            else if (value instanceof Boolean || value instanceof Number) json.append(value);
            else json.append(quote(value.toString()));
        }
        return json.append('}').toString();
    }

    private static String quote(String value) {
        StringBuilder result = new StringBuilder("\"");
        for (int i = 0; i < value.length(); i++) {
            char character = value.charAt(i);
            if (character == '"' || character == '\\') result.append('\\');
            result.append(character);
        }
        return result.append('"').toString();
    }
}
