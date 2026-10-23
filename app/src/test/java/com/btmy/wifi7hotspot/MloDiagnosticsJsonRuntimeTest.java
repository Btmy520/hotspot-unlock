package com.btmy.wifi7hotspot;

import java.io.BufferedReader;
import java.io.FileReader;
import org.json.JSONArray;
import org.json.JSONObject;

/** Run against Android org.json; optional args are files of shared core JSONL reports. No device mutations. */
public final class MloDiagnosticsJsonRuntimeTest {
    private static int checks;
    private static final String VALID = "{\"schema_version\":1,\"executor_uid\":0,\"identity_status\":\"ok\","
            + "\"framework_gate\":{\"state\":\"not_reported\",\"status\":\"ok\"},"
            + "\"framework_resources\":{\"status\":\"ok\",\"max_mlds\":0,\"bridged_supported\":false},"
            + "\"wifi_hal\":{\"status\":\"observed\",\"interface_version\":1},"
            + "\"hostapd_hal\":{\"status\":\"observed\",\"interface_version\":1},"
            + "\"standard_wifi_mlo_api\":\"version_requirement_unmet\","
            + "\"ap_snapshot\":{\"state\":\"observed\",\"status\":\"ok\",\"ap_interface_count\":1,\"interfaces\":["
            + "{\"name\":\"wlan2\",\"frequency_mhz\":5745,\"band\":\"5g\",\"channel\":149,\"width\":\"80\",\"center1_mhz\":5775,\"center2_mhz\":null}]},"
            + "\"ap_mlo_control\":\"not_implemented\",\"hbs_control\":\"not_implemented\",\"ap_mlo_runtime\":\"unknown\",\"hbs_runtime\":\"unknown\"}";
    public static void main(String[] args) throws Exception {
        MloDiagnosticsReport report = MloDiagnosticsJson.parse(" \n" + VALID + "\n");
        check(report.maxMlds == 0 && Boolean.FALSE.equals(report.bridgedSupported), "real JSON zero and false preserved");
        check(report.interfaces.get(0).channel == 149 && report.interfaces.get(0).center2Mhz == null, "AP fields and null preserved");
        for (String bad : new String[]{null, "", "{", "[]", "{}", "null", "log\n" + VALID, VALID + "\nerror", VALID + VALID}) invalid(bad);
        for (String key : new String[]{"schema_version", "executor_uid", "identity_status", "framework_gate", "framework_resources",
                "wifi_hal", "hostapd_hal", "standard_wifi_mlo_api", "ap_snapshot", "ap_mlo_control", "hbs_control", "ap_mlo_runtime", "hbs_runtime"}) {
            JSONObject json = new JSONObject(VALID); json.remove(key); invalid(json.toString());
        }
        for (String key : new String[]{"wifi_hal", "hostapd_hal"}) {
            for (String field : new String[]{"status", "interface_version"}) {
                JSONObject json = new JSONObject(VALID); json.getJSONObject(key).remove(field); invalid(json.toString());
            }
        }
        for (String field : new String[]{"name", "frequency_mhz", "band", "channel", "width", "center1_mhz", "center2_mhz"}) {
            JSONObject json = new JSONObject(VALID); json.getJSONObject("ap_snapshot").getJSONArray("interfaces").getJSONObject(0).remove(field); invalid(json.toString());
        }
        for (Object invalid : new Object[]{"false", "true", 0, 1, JSONObject.NULL}) {
            JSONObject json = new JSONObject(VALID); json.getJSONObject("framework_resources").put("bridged_supported", invalid); invalid(json.toString());
        }
        for (Object invalid : new Object[]{"0", false, 0.5, -1, 4294967296L, JSONObject.NULL}) {
            JSONObject json = new JSONObject(VALID); json.put("executor_uid", invalid); invalid(json.toString());
        }
        for (Object invalid : new Object[]{"1", true, 1.5, 0, -1, 2147483648L, JSONObject.NULL}) {
            JSONObject json = new JSONObject(VALID); json.getJSONObject("wifi_hal").put("interface_version", invalid); invalid(json.toString());
        }
        JSONObject json = new JSONObject(VALID); json.put("standard_wifi_mlo_api", "version_requirement_met"); invalid(json.toString());
        json.getJSONObject("wifi_hal").put("interface_version", 3);
        check("version_requirement_met".equals(MloDiagnosticsJson.parse(json.toString()).standardWifiMloApi), "version prerequisite exact at 3");
        json.getJSONObject("hostapd_hal").put("interface_version", Integer.MAX_VALUE);
        check("unknown".equals(MloDiagnosticsJson.parse(json.toString()).toValues().get("hbs_runtime")), "large hostapd version cannot imply HBS");
        json = new JSONObject(VALID); json.getJSONObject("framework_gate").put("state", "unknown").put("status", "timed_out");
        json.getJSONObject("framework_resources").put("status", "incomplete").put("max_mlds", JSONObject.NULL);
        report = MloDiagnosticsJson.parse(json.toString());
        check(report.maxMlds == null && Boolean.FALSE.equals(report.bridgedSupported) && report.interfaces.size() == 1, "partial source failure preserves independent evidence");
        for (String error : new String[]{"service_unavailable", "unsupported", "permission_denied", "invalid_response", "remote_error", "timed_out", "command_failed"}) {
            json = new JSONObject(VALID); json.getJSONObject("wifi_hal").put("status", error).put("interface_version", JSONObject.NULL);
            json.put("standard_wifi_mlo_api", "unknown");
            check(error.equals(MloDiagnosticsJson.parse(json.toString()).wifiHal.status), "source reason preserved: " + error);
        }
        json = new JSONObject(VALID); json.getJSONObject("wifi_hal").put("status", "invalid_request"); invalid(json.toString());
        json = new JSONObject(VALID); json.getJSONObject("ap_snapshot").put("ap_interface_count", 2); invalid(json.toString());
        json = new JSONObject(VALID); json.getJSONObject("ap_snapshot").put("state", "unknown").put("ap_interface_count", JSONObject.NULL).put("interfaces", new JSONArray()); invalid(json.toString());
        json.getJSONObject("ap_snapshot").put("status", "invalid_response");
        check(MloDiagnosticsJson.parse(json.toString()).apInterfaceCount == null, "failed AP is not zero/no_ap");
        json = new JSONObject(VALID); json.getJSONObject("ap_snapshot").put("ap_interface_count", 0).put("state", "no_ap").put("interfaces", new JSONArray());
        check(MloDiagnosticsJson.parse(json.toString()).apInterfaceCount == 0, "reliable empty AP distinct from unknown");
        for (long uid : new long[]{2000, 4294967295L}) {
            report = MloDiagnosticsJson.parse(nonroot(uid).toString());
            check(report.executorUid == uid && report.wifiHal.interfaceVersion == null, "real u32 nonroot envelope retains null evidence");
        }
        JSONObject unknown = nonroot(2000).put("executor_uid", JSONObject.NULL).put("identity_status", "timed_out");
        for (String key : new String[]{"framework_gate", "framework_resources", "wifi_hal", "hostapd_hal", "ap_snapshot"}) unknown.getJSONObject(key).put("status", "not_queried");
        unknown.getJSONObject("framework_gate").put("state", "unknown"); unknown.getJSONObject("ap_snapshot").put("state", "unknown");
        unknown.put("standard_wifi_mlo_api", "unknown");
        report = MloDiagnosticsJson.parse(unknown.toString());
        check(report.executorUid == null && report.maxMlds == null && report.apInterfaceCount == null, "unknown executor never fabricates capability values");
        json = new JSONObject(VALID).put("ssid", "PRIVATE_SSID").put("password", "PRIVATE_PASSWORD").put("serial", "PRIVATE_SERIAL");
        json.getJSONObject("framework_gate").put("stderr", "PRIVATE_ERROR");
        json.getJSONObject("ap_snapshot").getJSONArray("interfaces").getJSONObject(0).put("mac", "PRIVATE_MAC").put("mld_address", "PRIVATE_MLD");
        String exported = MloDiagnosticsJson.export(MloDiagnosticsJson.parse(json.toString()), 123456789L);
        check(!exported.contains("PRIVATE_"), "export removes every private or nonprotocol field");
        JSONObject exportJson = new JSONObject(exported);
        check("mlo_diagnostic_snapshot_not_activation".equals(exportJson.getString("report_scope")), "scope states no activation proof");
        check(exportJson.getLong("captured_at_epoch_ms") == 123456789L, "snapshot timestamp retained");
        check(MloDiagnosticsJson.parse(exported).interfaces.size() == 1, "export parses with explicit metadata fields");
        String unknownExport = MloDiagnosticsJson.export(report, 0);
        check(new JSONObject(unknownExport).isNull("executor_uid"), "null survives actual JSON export");
        check(MloDiagnosticsJson.parse(unknownExport).executorUid == null, "null roundtrip stable");
        invalid(new String(new char[32769]).replace('\0', ' '));
        for (String path : args) {
            int rows = 0;
            try (BufferedReader input = new BufferedReader(new FileReader(path))) {
                for (String line; (line = input.readLine()) != null; ) {
                    if (line.trim().isEmpty()) continue;
                    MloDiagnosticsReport shared = MloDiagnosticsJson.parse(line);
                    MloDiagnosticsReport roundtrip = MloDiagnosticsJson.parse(MloDiagnosticsJson.export(shared, 1));
                    check(shared.toValues().equals(roundtrip.toValues()), "shared core fixture report roundtrip");
                    rows++;
                }
            }
            check(rows > 0, "shared core fixture contains reports");
        }
        System.out.println("PASS: " + checks + " Android JSON MLO diagnostic assertions");
    }
    private static JSONObject nonroot(long uid) throws Exception {
        JSONObject json = new JSONObject(VALID).put("executor_uid", uid);
        json.getJSONObject("framework_gate").put("state", "root_required").put("status", "root_required");
        json.getJSONObject("framework_resources").put("status", "root_required").put("max_mlds", JSONObject.NULL).put("bridged_supported", JSONObject.NULL);
        for (String key : new String[]{"wifi_hal", "hostapd_hal"}) json.getJSONObject(key).put("status", "root_required").put("interface_version", JSONObject.NULL);
        json.put("standard_wifi_mlo_api", "root_required");
        json.getJSONObject("ap_snapshot").put("state", "root_required").put("status", "root_required").put("ap_interface_count", JSONObject.NULL).put("interfaces", new JSONArray());
        return json;
    }
    private static void invalid(String raw) {
        try { MloDiagnosticsJson.parse(raw); throw new AssertionError("Invalid JSON accepted"); }
        catch (Exception expected) { checks++; }
    }
    private static void check(boolean value, String message) { checks++; if (!value) throw new AssertionError(message); }
}
