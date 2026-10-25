package com.btmy.wifi7hotspot;

/** Host-only regression for the root-only MLO control contract. */
public final class MloActivationTest {
    private static final String STARTED = "{\"schema_version\":1,\"operation\":\"start\",\"executor_uid\":0,"
            + "\"status\":\"started\",\"iface\":\"hmloabc12345\",\"ifindex\":120,\"wiphy\":11,"
            + "\"ssid\":\"hotspot-unlock-mlo-abc123\",\"password\":\"0123456789abcdef0123456789abcdef\","
            + "\"channel\":36,\"width_mhz\":80,\"mld_id\":17,\"mld_link_id\":0,\"native_state\":\"enabled\","
            + "\"kernel_link_present\":true,\"kernel_frequency_mhz\":5180,\"kernel_width_enum\":3,"
            + "\"kernel_center1_mhz\":5210}";

    public static void main(String[] args) {
        commands();
        gating();
        profiles();
        parsing();
        lifecycle();
        System.out.println("MloActivationTest passed");
    }

    private static void commands() {
        check(MloActivationRequest.Action.START != null, "start action");
        MloActivationRequest start = new MloActivationRequest(MloActivationRequest.Action.START);
        check("/data/adb/hu-mlo/mlo-control.sh start".equals(start.command()), "fixed start command");
        check(start.timeoutMs() >= 60000, "start deadline");
        check("/data/adb/hu-mlo/mlo-control.sh stop"
                .equals(new MloActivationRequest(MloActivationRequest.Action.STOP).command()), "fixed stop command");
        check("/data/adb/hu-mlo/mlo-control.sh status"
                .equals(new MloActivationRequest(MloActivationRequest.Action.STATUS).command()), "fixed status command");
        try {
            new MloActivationRequest(null);
            fail("null action accepted");
        } catch (IllegalArgumentException expected) {
        }
    }

    private static void gating() {
        PrivilegeState root = new PrivilegeState(PrivilegeState.Backend.ROOT,
                PrivilegeState.Availability.READY, 0, "");
        PrivilegeState shizukuRoot = new PrivilegeState(PrivilegeState.Backend.SHIZUKU,
                PrivilegeState.Availability.READY, 0, "");
        PrivilegeState shizukuShell = new PrivilegeState(PrivilegeState.Backend.SHIZUKU,
                PrivilegeState.Availability.READY, 2000, "");
        check(root.canUseMloActivation(), "direct root allowed");
        check(!shizukuRoot.canUseMloActivation(), "uid-0 Shizuku must not activate");
        check(!shizukuShell.canUseMloActivation(), "shell must not activate");
        check(MloActivationState.authorized(root), "state uses direct root gate");
        check(!MloActivationState.authorized(shizukuRoot), "state rejects uid-0 Shizuku");
        MloActivationState state = new MloActivationState();
        try {
            state.begin(shizukuRoot, false, true, MloActivationRequest.Action.START);
            fail("Shizuku activation accepted");
        } catch (IllegalStateException expected) {
        }
        try {
            state.begin(root, false, false, MloActivationRequest.Action.START);
            fail("background activation accepted");
        } catch (IllegalStateException expected) {
        }
        try {
            state.begin(root, true, true, MloActivationRequest.Action.START);
            fail("concurrent activation accepted");
        } catch (IllegalStateException expected) {
        }
    }

    private static void profiles() {
        check("dual_2g4_5g".equals(MloAggregationProfile.primary().key), "primary is 2.4+5");
        check(MloAggregationProfile.primary().links.size() == 2, "dual primary link count");
        check(MloAggregationProfile.primary().links.get(0).band == MloAggregationProfile.Band.BAND_2G4
                && MloAggregationProfile.primary().links.get(0).channel == 6, "2.4 link");
        check(MloAggregationProfile.primary().links.get(1).band == MloAggregationProfile.Band.BAND_5G
                && MloAggregationProfile.primary().links.get(1).channel == 36, "5.2 link");
        MloAggregationProfile.Profile twoFour = MloAggregationProfile.fromKey("dual_2g4_5g");
        check(twoFour.links.get(0).band == MloAggregationProfile.Band.BAND_2G4, "2.4 link");
        check(twoFour.links.get(0).widthMhz == 20, "2.4 width");
        check(MloAggregationProfile.fromKey("single_5g_low").links.size() == 1, "single profile");
        check(MloAggregationProfile.fromKey("triple_5g").links.size() == 3, "triple profile");
        java.util.HashSet<String> keys = new java.util.HashSet<>(MloAggregationProfile.keys());
        check(keys.size() == MloAggregationProfile.Profile.values().length, "profile keys unique");
        try {
            MloAggregationProfile.fromKey("arbitrary");
            fail("unknown profile accepted");
        } catch (IllegalArgumentException expected) {
        }
    }

    private static void parsing() {
        MloActivationReport report = MloActivationJson.parse(STARTED);
        check(report.successful(), "started report successful");
        check(report.matches(MloActivationRequest.Action.START), "start matches");
        check(report.kernelLinkPresent, "kernel link kept");
        check(Integer.valueOf(5180).equals(report.kernelFrequencyMhz), "kernel frequency");
        String exported = MloActivationJson.export(report);
        check(exported.contains("\"ssid\":null"), "export redacts ssid");
        check(exported.contains("\"password\":null"), "export redacts password");
        check(exported.contains("\"kernel_frequency_mhz\":5180"), "export keeps kernel evidence");
        MloActivationReport stopped = MloActivationJson.parse("{\"schema_version\":1,\"operation\":\"stop\","
                + "\"executor_uid\":0,\"status\":\"stopped\",\"baseline_restored\":true}");
        check(stopped.successful() && stopped.matches(MloActivationRequest.Action.STOP), "stopped report");
        MloActivationReport noAp = MloActivationJson.parse("{\"schema_version\":1,\"operation\":\"status\","
                + "\"executor_uid\":0,\"status\":\"no_ap\"}");
        check(noAp.successful() && noAp.matches(MloActivationRequest.Action.STATUS), "no_ap report");
        MloActivationReport failed = MloActivationJson.parse("{\"schema_version\":1,\"operation\":\"start\","
                + "\"executor_uid\":0,\"status\":\"failed\",\"error\":\"kernel_link_missing\","
                + "\"detail\":\"mlo_link_not_observed\"}");
        check(!failed.successful() && failed.matches(MloActivationRequest.Action.START), "failed report");
        reject(STARTED.replace("\"kernel_link_present\":true", "\"kernel_link_present\":false"));
        reject(STARTED.replace("\"ifindex\":120", "\"ifindex\":0"));
        reject(STARTED.replace("\"password\":\"0123456789abcdef0123456789abcdef\"", "\"password\":\"short\""));
        reject(STARTED.replace("\"channel\":36", "\"channel\":149"));
        reject(STARTED.replace("\"executor_uid\":0", "\"executor_uid\":2000"));
        reject("{\"schema_version\":1,\"operation\":\"start\",\"executor_uid\":0,\"status\":\"failed\"}");
    }

    private static void lifecycle() {
        PrivilegeState root = new PrivilegeState(PrivilegeState.Backend.ROOT,
                PrivilegeState.Availability.READY, 0, "");
        MloActivationState state = new MloActivationState();
        long token = state.begin(root, false, true, MloActivationRequest.Action.START);
        check(state.isBusy() && state.owns(token), "busy owned");
        check(state.prepared(token, root, true, true), "prepared");
        MloActivationReport report = MloActivationJson.parse(STARTED);
        check(state.complete(token, root, true, report, 0, 1234L), "complete accepted");
        check(!state.isBusy() && state.report() == report, "report retained");
        check(state.capturedAtMs() == 1234L, "timestamp");
        state.observeIdentity(new PrivilegeState(PrivilegeState.Backend.SHIZUKU,
                PrivilegeState.Availability.READY, 2000, ""));
        check(state.report() == null, "identity change expires evidence");
        long second = state.begin(root, false, true, MloActivationRequest.Action.STOP);
        check(state.prepared(second, root, true, true), "second prepared");
        MloActivationReport stopped = MloActivationJson.parse("{\"schema_version\":1,\"operation\":\"stop\","
                + "\"executor_uid\":0,\"status\":\"stopped\",\"baseline_restored\":true}");
        check(state.complete(second, root, true, stopped, 0, 9L), "stop accepted");
        long third = state.begin(root, false, true, MloActivationRequest.Action.START);
        check(state.prepared(third, root, true, true), "third prepared");
        MloActivationReport failed = MloActivationJson.parse("{\"schema_version\":1,\"operation\":\"start\","
                + "\"executor_uid\":0,\"status\":\"failed\",\"error\":\"kernel_link_missing\","
                + "\"detail\":\"mlo_link_not_observed\"}");
        check(state.complete(third, root, true, failed, 1, 10L), "failure accepted with exit 1");
        check(!state.report().successful(), "failure not successful");
    }

    private static void reject(String raw) {
        try {
            MloActivationJson.parse(raw);
            fail("invalid report accepted: " + raw);
        } catch (IllegalArgumentException expected) {
        }
    }

    private static void check(boolean condition, String label) {
        if (!condition) fail(label);
    }

    private static void fail(String label) {
        throw new AssertionError(label);
    }
}
