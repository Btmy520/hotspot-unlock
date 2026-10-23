package com.btmy.wifi7hotspot;

import org.json.JSONObject;

/** Uses Android's real org.json via app_process; it performs no radio or root commands. */
public final class LinkJsonRuntimeTest {
    private static int checks;
    private static final String VALID = "{\"schema_version\":1,\"executor_uid\":0,\"state\":\"observed\","
            + "\"ap_interface_count\":1,\"interfaces\":[{\"name\":\"wlan2\",\"frequency_mhz\":5745,"
            + "\"band\":\"5g\",\"channel\":149,\"width\":\"80\",\"center1_mhz\":5775,\"center2_mhz\":null}],"
            + "\"ap_mlo_runtime\":\"unknown\",\"hbs_runtime\":\"unknown\","
            + "\"checks\":[{\"source\":\"identity\",\"status\":\"ok\"},{\"source\":\"iw_dev\",\"status\":\"ok\"}]}";
    public static void main(String[] args) throws Exception {
        LinkReport report = LinkJson.parse(" \n" + VALID + "\n");
        check(report.state == LinkReport.State.OBSERVED && report.apInterfaceCount == 1, "real JSON observation decoded");
        check(report.interfaces.get(0).channel == 149 && "80".equals(report.interfaces.get(0).width), "actual radio values preserved");
        check(report.interfaces.get(0).center2Mhz == null, "missing second center remains unknown");
        expectInvalid(null);
        expectInvalid("");
        expectInvalid("{");
        expectInvalid("{}");
        expectInvalid("[]");
        expectInvalid("null");
        expectInvalid("warning\n" + VALID);
        expectInvalid(VALID + "extra output");
        expectInvalid(VALID + VALID);
        expectInvalid(VALID.replace("\"schema_version\":1", "\"schema_version\":2"));
        expectInvalid(VALID.replace("\"schema_version\":1", "\"schema_version\":\"1\""));
        expectInvalid(VALID.replace("\"executor_uid\":0", "\"executor_uid\":\"0\""));
        expectInvalid(VALID.replace("\"executor_uid\":0", "\"executor_uid\":2000"));
        expectInvalid(VALID.replace("\"executor_uid\":0", "\"executor_uid\":null"));
        expectInvalid(VALID.replace("\"ap_interface_count\":1", "\"ap_interface_count\":0"));
        expectInvalid(VALID.replace("\"ap_interface_count\":1", "\"ap_interface_count\":2"));
        expectInvalid(VALID.replace("\"ap_interface_count\":1", "\"ap_interface_count\":\"1\""));
        expectInvalid(VALID.replace("\"state\":\"observed\"", "\"state\":\"no_ap\""));
        expectInvalid(VALID.replace("\"channel\":149", "\"channel\":\"149\""));
        expectInvalid(VALID.replace("\"frequency_mhz\":5745", "\"frequency_mhz\":0"));
        expectInvalid(VALID.replace("\"width\":\"80\"", "\"width\":80"));
        expectInvalid(VALID.replace("\"frequency_mhz\":5745", "\"frequency_mhz\":5180"));
        expectInvalid(VALID.replace("\"band\":\"5g\"", "\"band\":\"6g\""));
        expectInvalid(VALID.replace("\"channel\":149", "\"channel\":36"));
        expectInvalid(VALID.replace("\"width\":\"80\"", "\"width\":\"80 MHz\""));
        expectInvalid(VALID.replace("\"ap_mlo_runtime\":\"unknown\"", "\"ap_mlo_runtime\":\"running\""));
        expectInvalid(VALID.replace("\"hbs_runtime\":\"unknown\"", "\"hbs_runtime\":\"unsupported\""));
        expectInvalid(VALID.replace("\"name\":\"wlan2\"", "\"name\":\"aa:bb:cc:dd:ee\""));
        expectInvalid(VALID.replace("\"source\":\"iw_dev\"", "\"source\":\"SECRET_SOURCE\""));
        expectInvalid(VALID.replace("\"status\":\"ok\"", "\"status\":\"RAW_SECRET\""));
        JSONObject contradictory = new JSONObject(VALID);
        contradictory.getJSONArray("checks").getJSONObject(1).put("status", "command_failed");
        expectInvalid(contradictory.toString());
        contradictory = new JSONObject(VALID);
        contradictory.getJSONArray("checks").getJSONObject(0).put("status", "invalid_response");
        expectInvalid(contradictory.toString());
        contradictory = new JSONObject(VALID);
        contradictory.put("checks", new org.json.JSONArray());
        expectInvalid(contradictory.toString());
        JSONObject missing = new JSONObject(VALID);
        missing.getJSONArray("interfaces").getJSONObject(0).remove("center2_mhz");
        expectInvalid(missing.toString());
        JSONObject noChannel = new JSONObject(VALID);
        JSONObject item = noChannel.getJSONArray("interfaces").getJSONObject(0);
        for (String key : new String[]{"frequency_mhz", "band", "channel", "width", "center1_mhz", "center2_mhz"}) {
            item.put(key, JSONObject.NULL);
        }
        report = LinkJson.parse(noChannel.toString());
        check(report.state == LinkReport.State.OBSERVED && report.interfaces.get(0).isPartial(), "AP exists without a current channel");
        check(report.interfaces.get(0).width == null, "absent width does not fall back to form selection");
        JSONObject dual = new JSONObject(VALID);
        dual.put("ap_interface_count", 2);
        JSONObject second = new JSONObject(dual.getJSONArray("interfaces").getJSONObject(0).toString());
        second.put("name", "wlan1");
        second.put("width", "80+80");
        second.put("center2_mhz", 5210);
        dual.getJSONArray("interfaces").put(second);
        report = LinkJson.parse(dual.toString());
        check(report.interfaces.size() == 2 && "80+80".equals(report.interfaces.get(1).width), "independent AP observations keep their width");
        second.put("name", "wlan2");
        expectInvalid(dual.toString());
        JSONObject empty = new JSONObject(VALID);
        empty.put("state", "no_ap");
        empty.put("ap_interface_count", 0);
        empty.put("interfaces", new org.json.JSONArray());
        check(LinkJson.parse(empty.toString()).state == LinkReport.State.NO_AP, "reliable empty snapshot distinct from unknown");
        empty.put("state", "unknown");
        empty.put("executor_uid", JSONObject.NULL);
        empty.put("ap_interface_count", JSONObject.NULL);
        empty.getJSONArray("checks").getJSONObject(0).put("status", "command_failed");
        empty.getJSONArray("checks").getJSONObject(1).put("status", "not_queried");
        report = LinkJson.parse(empty.toString());
        check(report.apInterfaceCount == null, "unknown sample has no AP count");
        JSONObject privateInput = new JSONObject(VALID);
        privateInput.put("ssid", "SSID_SECRET_SENTINEL");
        privateInput.put("password", "PASSWORD_SECRET_SENTINEL");
        privateInput.put("form_draft", "DRAFT_SECRET_SENTINEL");
        privateInput.getJSONArray("interfaces").getJSONObject(0).put("mac", "MAC_SECRET_SENTINEL");
        privateInput.getJSONArray("checks").getJSONObject(0).put("raw_output", "RAW_SECRET_SENTINEL");
        String exported = LinkJson.export(LinkJson.parse(privateInput.toString()), 123456789L);
        check(!exported.contains("SECRET_SENTINEL"), "export strips private/unknown fields and form intent");
        JSONObject exportedJson = new JSONObject(exported);
        check(exportedJson.getLong("captured_at_epoch_ms") == 123456789L, "timestamp copied");
        check("iw dev".equals(exportedJson.getString("source")), "driver observation source explicit");
        check("ap_interface_snapshot_not_mlo_links".equals(exportedJson.getString("report_scope")), "count scope explicit");
        check("unknown".equals(exportedJson.getString("hbs_runtime")), "AP count never claims HBS");
        check("unknown".equals(exportedJson.getString("ap_mlo_runtime")), "AP count never claims MLO");
        check(LinkJson.parse(exported).apInterfaceCount == 1, "sanitized JSON roundtrip");
        JSONObject nullExport = new JSONObject(LinkJson.export(report, 1));
        check(nullExport.isNull("executor_uid") && nullExport.isNull("ap_interface_count"), "unknown values stay null");
        expectInvalid(new String(new char[32769]).replace('\0', ' '));
        System.out.println("PASS: " + checks + " Android JSON link assertions");
    }
    private static void expectInvalid(String raw) {
        try { LinkJson.parse(raw); throw new AssertionError("Invalid link JSON accepted: " + raw); }
        catch (Exception expected) { checks++; }
    }
    private static void check(boolean value, String description) {
        checks++;
        if (!value) throw new AssertionError(description);
    }
}
