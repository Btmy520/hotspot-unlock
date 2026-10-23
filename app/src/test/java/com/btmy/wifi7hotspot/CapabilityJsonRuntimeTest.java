package com.btmy.wifi7hotspot;

import org.json.JSONObject;

/** Runs with Android's real org.json via app_process, without querying or changing Wi-Fi. */
public final class CapabilityJsonRuntimeTest {
    private static int checks;
    private static final String VALID = "{\"schema_version\":1,\"executor_uid\":0,"
            + "\"softap_mlo\":\"not_reported\",\"bridged_ap\":\"not_reported\","
            + "\"dbs\":\"reported\",\"driver_dual_ap\":\"reported\","
            + "\"six_ghz\":{\"state\":\"no_channels\",\"channels\":[]},"
            + "\"ap_mlo_control\":\"not_implemented\",\"hbs_control\":\"not_implemented\","
            + "\"checks\":[{\"source\":\"identity\",\"status\":\"ok\"}]}";

    public static void main(String[] args) throws Exception {
        CapabilityReport report = CapabilityJson.parse(" \n" + VALID + "\n ");
        check(report.hasRootIdentity(), "real JSON numeric UID accepted");
        check(report.softapMlo == CapabilityReport.Feature.NOT_REPORTED, "absence is not unsupported");
        check(report.driverDualAp == CapabilityReport.Feature.REPORTED, "dual AP stays separate from MLO");
        expectInvalid(null);
        expectInvalid("");
        expectInvalid("{");
        expectInvalid("[]");
        expectInvalid("null");
        expectInvalid("{}");
        expectInvalid("warning\n" + VALID);
        expectInvalid(VALID + "trailing output");
        expectInvalid(VALID + VALID);
        expectInvalid(VALID.replace("\"schema_version\":1", "\"schema_version\":2"));
        expectInvalid(VALID.replace("\"schema_version\":1", "\"schema_version\":\"1\""));
        expectInvalid(VALID.replace("\"executor_uid\":0", "\"executor_uid\":\"0\""));
        expectInvalid(VALID.replace("\"executor_uid\":0", "\"executor_uid\":false"));
        expectInvalid(VALID.replace("\"executor_uid\":0", "\"executor_uid\":0.5"));
        expectInvalid(VALID.replace("\"dbs\":\"reported\"", "\"dbs\":true"));
        expectInvalid(VALID.replace("\"softap_mlo\":\"not_reported\"", "\"softap_mlo\":\"unsupported\""));
        expectInvalid(VALID.replace("\"driver_dual_ap\":\"reported\"", "\"driver_dual_ap\":\"enabled\""));
        expectInvalid(VALID.replace("\"hbs_control\":\"not_implemented\"", "\"hbs_control\":\"enabled\""));
        expectInvalid(VALID.replace("\"channels\":[]", "\"channels\":[5]"));
        expectInvalid(VALID.replace("\"state\":\"no_channels\"", "\"state\":\"channels_reported\""));
        expectInvalid(VALID.replace("\"channels\":[]", "\"channels\":null"));
        expectInvalid(VALID.replace("\"status\":\"ok\"", "\"status\":\"ssid-secret\""));
        expectInvalid(VALID.replace("\"source\":\"identity\"", "\"source\":\"password-secret\""));
        String channels = VALID.replace("\"state\":\"no_channels\",\"channels\":[]",
                "\"state\":\"channels_reported\",\"channels\":[5,21]");
        check(CapabilityJson.parse(channels).sixGhzChannels.size() == 2, "valid channel evidence preserved");
        expectInvalid(channels.replace("[5,21]", "[5,5]"));
        expectInvalid(channels.replace("[5,21]", "[\"5\",21]"));
        String shell = VALID.replace("\"executor_uid\":0", "\"executor_uid\":2000")
                .replace("\"driver_dual_ap\":\"reported\"", "\"driver_dual_ap\":\"root_required\"")
                .replace("\"state\":\"no_channels\"", "\"state\":\"root_required\"");
        check(!CapabilityJson.parse(shell).hasRootIdentity(), "shell read access does not grant root");
        String unknown = VALID.replace("\"executor_uid\":0", "\"executor_uid\":null")
                .replace("\"driver_dual_ap\":\"reported\"", "\"driver_dual_ap\":\"unknown\"")
                .replace("\"state\":\"no_channels\"", "\"state\":\"unknown\"");
        check(CapabilityJson.parse(unknown).hasUnknownEvidence(), "unknown executor never becomes root");
        JSONObject injected = new JSONObject(VALID);
        injected.put("ssid", "SSID_SECRET_SENTINEL");
        injected.put("password", "PASSWORD_SECRET_SENTINEL");
        injected.put("mac", "MAC_SECRET_SENTINEL");
        injected.getJSONArray("checks").getJSONObject(0).put("raw_output", "RAW_SECRET_SENTINEL");
        report = CapabilityJson.parse(injected.toString());
        String exported = CapabilityJson.export(report, 123456789L);
        check(!exported.contains("SECRET_SENTINEL"), "raw or unrecognized fields cannot leak into clipboard");
        JSONObject exportedJson = new JSONObject(exported);
        check(exportedJson.getLong("captured_at_epoch_ms") == 123456789L, "capture time is copied");
        check("capability_snapshot_not_runtime".equals(exportedJson.getString("report_scope")), "snapshot scope explicit");
        check(CapabilityJson.parse(exported).dbs == report.dbs, "sanitized report roundtrips known fields");
        String nullExport = CapabilityJson.export(CapabilityJson.parse(unknown), 1);
        check(new JSONObject(nullExport).isNull("executor_uid"), "unknown UID remains JSON null");
        expectInvalid(new String(new char[32769]).replace('\0', ' '));
        System.out.println("PASS: " + checks + " Android JSON capability assertions");
    }
    private static void expectInvalid(String raw) {
        try {
            CapabilityJson.parse(raw);
            throw new AssertionError("Invalid JSON capability report accepted: " + raw);
        } catch (Exception expected) { checks++; }
    }
    private static void check(boolean value, String message) {
        checks++;
        if (!value) throw new AssertionError(message);
    }
}
