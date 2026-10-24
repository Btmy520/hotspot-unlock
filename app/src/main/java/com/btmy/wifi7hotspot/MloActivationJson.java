package com.btmy.wifi7hotspot;

import java.util.Map;

/** Strict flat-JSON codec for the fixed MLO activation report. */
public final class MloActivationJson {
    private MloActivationJson() {}

    public static MloActivationReport parse(String raw) {
        return MloActivationReport.fromValues(FlatReportJson.parse(raw));
    }

    /** Export only the typed whitelist; raw script output is never echoed. */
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
