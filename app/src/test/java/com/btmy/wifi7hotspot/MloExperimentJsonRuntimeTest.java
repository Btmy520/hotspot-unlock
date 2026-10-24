package com.btmy.wifi7hotspot;

import java.io.BufferedReader;
import java.io.FileReader;
import org.json.JSONArray;
import org.json.JSONObject;

/** Android org.json regression and shared Rust protocol fixtures; no hotspot writes. */
public final class MloExperimentJsonRuntimeTest {
    private static int checks;
    private static final String PLAN = "{\"schema_version\":1,\"operation\":\"plan\",\"status\":\"planned\",\"read_only\":true,\"activation_supported\":false,\"error\":null,\"plan\":{\"links\":[{\"request_id\":\"link_a\",\"band\":\"5g\",\"primary_channel\":36,\"width_mhz\":160,\"center_frequency_mhz\":5250,\"subchannels\":[36,40,44,48,52,56,60,64]},{\"request_id\":\"link_b\",\"band\":\"5g\",\"primary_channel\":149,\"width_mhz\":80,\"center_frequency_mhz\":5775,\"subchannels\":[149,153,157,161]}],\"security\":\"wpa3_sae\",\"eht_required\":true,\"shared_mld_required\":true,\"startup_steps\":[\"snapshot_current_hotspot\",\"create_shared_mld\",\"add_link_a\",\"add_link_b\",\"verify_shared_mld_links\",\"verify_client_negotiation\"],\"recovery_steps\":[\"remove_created_links\",\"remove_created_mld\",\"restore_saved_hotspot\",\"verify_restored_hotspot\"],\"execution_backend\":\"not_implemented\",\"recovery_backend\":\"not_implemented\"},\"preflight\":null}";
    private static final String PREFLIGHT = "{\"schema_version\":1,\"operation\":\"preflight\",\"status\":\"preflight_complete\",\"read_only\":true,\"activation_supported\":false,\"error\":null,\"plan\":{\"links\":[{\"request_id\":\"link_a\",\"band\":\"5g\",\"primary_channel\":36,\"width_mhz\":160,\"center_frequency_mhz\":5250,\"subchannels\":[36,40,44,48,52,56,60,64]},{\"request_id\":\"link_b\",\"band\":\"5g\",\"primary_channel\":149,\"width_mhz\":80,\"center_frequency_mhz\":5775,\"subchannels\":[149,153,157,161]}],\"security\":\"wpa3_sae\",\"eht_required\":true,\"shared_mld_required\":true,\"startup_steps\":[\"snapshot_current_hotspot\",\"create_shared_mld\",\"add_link_a\",\"add_link_b\",\"verify_shared_mld_links\",\"verify_client_negotiation\"],\"recovery_steps\":[\"remove_created_links\",\"remove_created_mld\",\"restore_saved_hotspot\",\"verify_restored_hotspot\"],\"execution_backend\":\"not_implemented\",\"recovery_backend\":\"not_implemented\"},\"preflight\":{\"wiphy_status\":\"observed\",\"phys\":[{\"index\":0,\"mlo_support\":true,\"add_link_command\":false,\"remove_link_command\":false}],\"sap_status\":\"observed\",\"sap_channels\":[36,40,44,48,149,153,157,161],\"requested_channels\":\"partly_listed\"}}";
    public static void main(String[] args) throws Exception {
        MloExperimentReport report = MloExperimentJson.parse(" \n" + PLAN + "\n");
        check(report.successful() && report.links.get(0).width == 160 && report.links.get(1).channel == 149, "actual JSON two-link plan");
        report = MloExperimentJson.parse(PREFLIGHT);
        check(report.preflight.phys.get(0).mloSupport && !report.preflight.phys.get(0).addLinkCommand, "separate flag and command evidence");
        for (String bad : new String[]{null, "", "{", "[]", "{}", "null", "log\n" + PLAN, PLAN + "\nerror", PLAN + PLAN}) invalid(bad);
        for (String key : new String[]{"schema_version", "operation", "status", "read_only", "activation_supported", "error", "plan", "preflight"}) {
            JSONObject value = new JSONObject(PLAN); value.remove(key); invalid(value.toString());
        }
        for (String key : new String[]{"links", "security", "eht_required", "shared_mld_required", "startup_steps", "recovery_steps", "execution_backend", "recovery_backend"}) {
            JSONObject value = new JSONObject(PLAN); value.getJSONObject("plan").remove(key); invalid(value.toString());
        }
        for (String key : new String[]{"request_id", "band", "primary_channel", "width_mhz", "center_frequency_mhz", "subchannels"}) {
            JSONObject value = new JSONObject(PLAN); link(value, 0).remove(key); invalid(value.toString());
        }
        for (String key : new String[]{"wiphy_status", "phys", "sap_status", "sap_channels", "requested_channels"}) {
            JSONObject value = new JSONObject(PREFLIGHT); value.getJSONObject("preflight").remove(key); invalid(value.toString());
        }
        for (String key : new String[]{"index", "mlo_support", "add_link_command", "remove_link_command"}) {
            JSONObject value = new JSONObject(PREFLIGHT); phy(value).remove(key); invalid(value.toString());
        }
        for (Object bad : new Object[]{"true", "false", 0, 1, JSONObject.NULL}) {
            JSONObject value = new JSONObject(PLAN).put("read_only", bad); invalid(value.toString());
            value = new JSONObject(PLAN).put("activation_supported", bad); invalid(value.toString());
            value = new JSONObject(PREFLIGHT); phy(value).put("mlo_support", bad); invalid(value.toString());
        }
        for (Object bad : new Object[]{"36", false, 36.5, -1, 4294967295L, JSONObject.NULL}) {
            JSONObject value = new JSONObject(PLAN); link(value, 0).put("primary_channel", bad); invalid(value.toString());
        }
        for (Object bad : new Object[]{"0", true, 0.5, -1, 4294967296L, JSONObject.NULL}) {
            JSONObject value = new JSONObject(PREFLIGHT); phy(value).put("index", bad); invalid(value.toString());
        }
        JSONObject value = new JSONObject(PREFLIGHT); phy(value).put("index", 4294967295L);
        check(MloExperimentJson.parse(value.toString()).preflight.phys.get(0).index == 4294967295L, "u32 PHY survives Android number conversion");
        value = new JSONObject(PLAN).put("read_only", false); invalid(value.toString());
        value = new JSONObject(PLAN).put("activation_supported", true); invalid(value.toString());
        value = new JSONObject(PLAN).put("error", "root_required"); invalid(value.toString());
        value = new JSONObject(PLAN).put("preflight", new JSONObject()); invalid(value.toString());
        value = new JSONObject(PLAN); link(value, 1).put("request_id", "link_a"); invalid(value.toString());
        value = new JSONObject(PLAN); link(value, 0).put("center_frequency_mhz", 5251); invalid(value.toString());
        value = new JSONObject(PLAN); link(value, 0).put("subchannels", new JSONArray("[36,40,44,48,52,56,60,60]")); invalid(value.toString());
        value = new JSONObject(PLAN); value.getJSONObject("plan").put("execution_backend", "ready"); invalid(value.toString());
        value = new JSONObject(PREFLIGHT); value.getJSONObject("preflight").put("phys", new JSONArray()); invalid(value.toString());
        value = new JSONObject(PREFLIGHT); value.getJSONObject("preflight").put("wiphy_status", "unavailable"); invalid(value.toString());
        value = new JSONObject(PREFLIGHT); value.getJSONObject("preflight").put("sap_status", "timed_out"); invalid(value.toString());
        value = new JSONObject(PREFLIGHT); value.getJSONObject("preflight").put("requested_channels", "all_listed"); invalid(value.toString());
        value = new JSONObject(PREFLIGHT); value.getJSONObject("preflight").put("sap_channels", new JSONArray("[36,36]")); invalid(value.toString());
        value = new JSONObject(PREFLIGHT).put("password", "PRIVATE_PASSWORD"); phy(value).put("address", "PRIVATE_ADDRESS");
        String exported = MloExperimentJson.export(MloExperimentJson.parse(value.toString()), 123456789L);
        check(!exported.contains("PRIVATE_"), "export removes unknown/private fields");
        JSONObject export = new JSONObject(exported);
        check("ap_mlo_plan_and_read_only_preflight_not_activation".equals(export.getString("report_scope")), "scope explicitly limits activation claim");
        check(export.getLong("captured_at_epoch_ms") == 123456789L, "capture timestamp retained");
        check(MloExperimentJson.parse(exported).toValues().equals(MloExperimentJson.parse(PREFLIGHT).toValues()), "export roundtrip uses whitelist");
        value = new JSONObject(PLAN).put("extra", "braces {{{ [[[ \" \\ in a string");
        check(MloExperimentJson.parse(value.toString()).successful(), "nesting precheck ignores escaped content inside strings");
        invalid(new String(new char[32769]).replace('\0', ' '));
        String nested = new String(new char[1000]).replace('\0', '[') + "0" + new String(new char[1000]).replace('\0', ']');
        invalid("{\"extra\":" + nested + "," + PLAN.substring(1));
        invalid("/*\"*/" + "{\"extra\":" + nested + "," + PLAN.substring(1) + "/*\"*/");
        invalid("{\"extra\":/*\"*/" + nested + "/*\"*/," + PLAN.substring(1));
        invalid("// comment\n" + PLAN);
        invalid("# comment\n" + PLAN);
        invalid("{a\":" + nested + ",b\":0," + PLAN.substring(1));
        invalid("{'extra':0," + PLAN.substring(1));
        invalid("{\"extra\":'a \\' b',\"deep\":" + nested + "," + PLAN.substring(1));
        for (String path : args) {
            int rows = 0;
            try (BufferedReader input = new BufferedReader(new FileReader(path))) {
                for (String line; (line = input.readLine()) != null; ) {
                    if (line.trim().isEmpty()) continue;
                    MloExperimentReport shared = MloExperimentJson.parse(line);
                    MloExperimentReport roundtrip = MloExperimentJson.parse(MloExperimentJson.export(shared, 1));
                    check(shared.toValues().equals(roundtrip.toValues()), "shared Rust fixture roundtrip");
                    rows++;
                }
            }
            check(rows > 0, "shared fixture contains reports");
        }
        System.out.println("PASS: " + checks + " Android JSON MLO experiment assertions");
    }
    private static JSONObject link(JSONObject value, int index) throws Exception { return value.getJSONObject("plan").getJSONArray("links").getJSONObject(index); }
    private static JSONObject phy(JSONObject value) throws Exception { return value.getJSONObject("preflight").getJSONArray("phys").getJSONObject(0); }
    private static void invalid(String raw) {
        try { MloExperimentJson.parse(raw); throw new AssertionError("Invalid JSON accepted"); }
        catch (Exception expected) { checks++; }
    }
    private static void check(boolean value, String message) { checks++; if (!value) throw new AssertionError(message); }
}
