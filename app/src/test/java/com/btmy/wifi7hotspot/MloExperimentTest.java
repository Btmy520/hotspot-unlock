package com.btmy.wifi7hotspot;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Host tests for typed schema, command boundaries and lifecycle ownership; no device writes. */
public final class MloExperimentTest {
    private static int checks;
    private static final PrivilegeState ROOT = privilege(PrivilegeState.Backend.ROOT, PrivilegeState.Availability.READY, 0);
    private static final MloExperimentRequest DRAFT = new MloExperimentRequest("36", "160", "149", "80");
    public static void main(String[] args) {
        requests(); reports(); ownership();
        System.out.println("PASS: " + checks + " MLO experiment assertions");
    }
    private static void requests() {
        check(DRAFT.command("plan").equals("mlo-experiment plan --link-a-channel 36 --link-a-width 160 --link-b-channel 149 --link-b-width 80 --json"), "typed command");
        check(DRAFT.command("preflight").startsWith("mlo-experiment preflight "), "preflight command");
        for (String raw : new String[]{"", " 36", "36 ", "+36", "-36", "36;id", "$(id)", "36\n", "0", "1", "35", "37", "166", "999999999", "3.6", null}) {
            invalid(() -> new MloExperimentRequest(raw, "80", "149", "80"));
            invalid(() -> new MloExperimentRequest("36", "80", raw, "80"));
        }
        for (String raw : new String[]{"0", "21", "320", "80;id", "80.0", " 80", null}) {
            invalid(() -> new MloExperimentRequest("36", raw, "149", "80"));
            invalid(() -> new MloExperimentRequest("36", "80", "149", raw));
        }
        for (String operation : new String[]{"apply", "PLAN", "plan;id", null}) invalid(() -> DRAFT.command(operation));
        for (String width : new String[]{"20", "40", "80", "160"}) check(new MloExperimentRequest("36", width, "149", "20").widthA == Integer.parseInt(width), "strict widths");
    }
    private static void reports() {
        MloExperimentReport report = MloExperimentReport.fromValues(valid(false));
        check(report.successful() && report.links.size() == 2 && report.preflight == null, "independent planned links");
        check(report.matches("plan", DRAFT) && !report.matches("preflight", DRAFT), "operation-bound response");
        check(!report.matches("plan", new MloExperimentRequest("40", "160", "149", "80")), "draft-bound response");
        check(report.toValues().equals(MloExperimentReport.fromValues(report.toValues()).toValues()), "plan roundtrip");
        for (String key : new String[]{"schema_version", "operation", "status", "read_only", "activation_supported", "error", "plan", "preflight"}) {
            Map<String, Object> value = valid(false); value.remove(key); badReport(value);
        }
        for (Object bad : new Object[]{"true", 1, 0, null}) {
            Map<String, Object> value = valid(false); value.put("read_only", bad); badReport(value);
            value = valid(false); value.put("activation_supported", bad); badReport(value);
        }
        for (Object bad : new Object[]{"1", 1.0, 2, 0, null}) { Map<String, Object> value = valid(false); value.put("schema_version", bad); badReport(value); }
        Map<String, Object> value = valid(false); value.put("read_only", false); badReport(value);
        value = valid(false); value.put("activation_supported", true); badReport(value);
        value = valid(false); value.put("status", "preflight_complete"); badReport(value);
        value = valid(false); value.put("error", "root_required"); badReport(value);
        for (String key : new String[]{"links", "security", "eht_required", "shared_mld_required", "startup_steps", "recovery_steps", "execution_backend", "recovery_backend"}) {
            value = valid(false); plan(value).remove(key); badReport(value);
        }
        for (String key : new String[]{"request_id", "band", "primary_channel", "width_mhz", "center_frequency_mhz", "subchannels"}) {
            value = valid(false); link(value, 0).remove(key); badReport(value);
        }
        value = valid(false); link(value, 1).put("request_id", "link_a"); badReport(value);
        value = valid(false); link(value, 0).put("primary_channel", 149); badReport(value);
        value = valid(false); link(value, 0).put("width_mhz", 320); badReport(value);
        value = valid(false); link(value, 0).put("center_frequency_mhz", 5251); badReport(value);
        value = valid(false); link(value, 0).put("subchannels", Arrays.asList(36, 40, 44, 48, 52, 56, 60, 60)); badReport(value);
        value = valid(false); link(value, 1).putAll(link(value, 0)); link(value, 1).put("request_id", "link_b"); badReport(value);
        value = valid(false); plan(value).put("execution_backend", "ready"); badReport(value);
        value = valid(false); plan(value).put("recovery_backend", "implemented"); badReport(value);
        value = valid(false); plan(value).put("startup_steps", Arrays.asList("add_link_a", "create_shared_mld")); badReport(value);
        value = valid(true); report = MloExperimentReport.fromValues(value);
        check(report.preflight.phys.get(0).mloSupport && !report.preflight.phys.get(0).addLinkCommand, "capability flag independent of command listing");
        check("partly_listed".equals(report.preflight.requestedChannels), "component membership derives from all constituents");
        for (Object bad : new Object[]{"true", 1, null}) { value = valid(true); phy(value).put("mlo_support", bad); badReport(value); }
        value = valid(true); phy(value).put("index", 4294967295L); check(MloExperimentReport.fromValues(value).preflight.phys.get(0).index == 4294967295L, "full u32 PHY index");
        value = valid(true); phy(value).put("index", 4294967296L); badReport(value);
        value = valid(true); preflight(value).put("phys", new ArrayList<>()); badReport(value);
        value = valid(true); preflight(value).put("wiphy_status", "timed_out"); badReport(value);
        value = valid(true); preflight(value).put("sap_status", "unavailable"); badReport(value);
        value = valid(true); preflight(value).put("requested_channels", "all_listed"); badReport(value);
        value = valid(true); preflight(value).put("sap_channels", Arrays.asList(36, 36)); badReport(value);
        value = valid(true); preflight(value).put("sap_channels", Arrays.asList(36, 37)); badReport(value);
        value = valid(true); preflight(value).put("sap_channels", new ArrayList<>()); preflight(value).put("requested_channels", "none_listed");
        check("none_listed".equals(MloExperimentReport.fromValues(value).preflight.requestedChannels), "empty observed SAP distinct from unknown");
        value = valid(true); preflight(value).put("wiphy_status", "unavailable"); preflight(value).put("phys", new ArrayList<>());
        preflight(value).put("sap_status", "timed_out"); preflight(value).put("sap_channels", new ArrayList<>()); preflight(value).put("requested_channels", "unknown");
        check(MloExperimentReport.fromValues(value).successful(), "complete means attempt finished, not passed");
        for (String error : new String[]{"root_required", "invalid_channel", "invalid_width", "overlapping_links", "local_execution_required"}) {
            Map<String, Object> failure = failure(error); report = MloExperimentReport.fromValues(failure);
            check(!report.successful() && report.matches("plan", DRAFT) && report.links.isEmpty(), "typed failure without fabricated plan");
            failure.put("plan", valid(false).get("plan")); badReport(failure);
        }
        value = failure("root_required"); value.put("error", "invalid_channel"); badReport(value);
        value = valid(true); value.put("password", "PRIVATE"); phy(value).put("address", "PRIVATE");
        check(!MloExperimentReport.fromValues(value).toValues().toString().contains("PRIVATE"), "export reconstructs whitelist");
    }
    private static void ownership() {
        MloExperimentReport report = MloExperimentReport.fromValues(valid(false));
        for (PrivilegeState denied : new PrivilegeState[]{null, privilege(PrivilegeState.Backend.SHIZUKU, PrivilegeState.Availability.READY, 2000),
                privilege(PrivilegeState.Backend.ROOT, PrivilegeState.Availability.CHECKING, -1)}) {
            invalid(() -> new MloExperimentState().begin(denied, false, true, "plan", DRAFT));
        }
        invalid(() -> new MloExperimentState().begin(ROOT, true, true, "plan", DRAFT));
        invalid(() -> new MloExperimentState().begin(ROOT, false, false, "plan", DRAFT));
        MloExperimentState state = new MloExperimentState();
        long first = state.begin(ROOT, false, true, "plan", DRAFT);
        check(state.isBusy(), "preparation owns request");
        invalid(() -> state.begin(ROOT, false, true, "plan", DRAFT));
        check(!state.complete(first, ROOT, true, report, 0, 1), "cannot complete before submission");
        check(state.prepared(first, ROOT, true, true), "deployment validated");
        check(!state.prepared(first, ROOT, true, true), "no duplicate submit");
        check(state.complete(first, ROOT, true, report, 0, 10), "current response accepted");
        check(!state.isBusy() && state.report() == report && state.capturedAtMs() == 10, "release and retain result");
        long second = state.begin(ROOT, false, true, "plan", DRAFT);
        check(!state.failed(first, ROOT, true) && state.isBusy(), "old completion cannot release new owner");
        state.expire();
        check(state.isBusy() && state.report() == null, "background expiry retains ownership");
        check(!state.prepared(second, ROOT, true, true) && !state.isBusy(), "expired preparation releases without submitting");
        long third = state.begin(ROOT, false, true, "plan", DRAFT);
        state.prepared(third, ROOT, true, true); state.expire();
        check(state.complete(third, ROOT, false, report, 0, 10) && !state.isBusy() && state.report() == null, "destroyed Activity completion releases ownership, not evidence");
        long fourth = state.begin(ROOT, false, true, "plan", DRAFT);
        state.prepared(fourth, ROOT, true, true);
        PrivilegeState replacement = privilege(PrivilegeState.Backend.ROOT, PrivilegeState.Availability.READY, 0);
        state.observeIdentity(replacement);
        check(state.isBusy(), "same UID new session retains running owner");
        state.complete(fourth, replacement, true, report, 0, 10);
        check(state.status() == MloExperimentState.Status.EXPIRED && state.report() == null && !state.isBusy(), "new session rejects old evidence");
        for (int exit : new int[]{1, 124, -1}) {
            long request = state.begin(ROOT, false, true, "plan", DRAFT); state.prepared(request, ROOT, true, true);
            state.complete(request, ROOT, true, report, exit, 10);
            check(state.status() == MloExperimentState.Status.FAILED && state.report() == null, "partial output with failed exit rejected");
        }
        long request = state.begin(ROOT, false, true, "preflight", DRAFT); state.prepared(request, ROOT, true, true);
        state.complete(request, ROOT, true, report, 0, 10); check(state.report() == null, "wrong operation rejected by owner");
        request = state.begin(ROOT, false, true, "plan", DRAFT); state.prepared(request, ROOT, true, true);
        state.complete(request, ROOT, true, MloExperimentReport.fromValues(failure("overlapping_links")), 1, 10);
        check(state.report() != null && !state.report().successful(), "known typed CLI error may be displayed");
        PrivilegeState shizukuRoot = privilege(PrivilegeState.Backend.SHIZUKU, PrivilegeState.Availability.READY, 0);
        check(MloExperimentState.authorized(shizukuRoot), "read-only Root Shizuku permitted by verified UID");
        CapabilityQueryState capability = new CapabilityQueryState();
        long capRequest = capability.begin(ROOT); capability.expire();
        check(capability.isBusy(), "capability expiry keeps shared ownership");
        invalid(() -> capability.begin(ROOT));
        check(capability.finish(capRequest, ROOT, false, null, 1) && !capability.isBusy(), "old Activity capability callback releases before view checks");
    }
    static Map<String, Object> valid(boolean preflight) {
        Map<String, Object> plan = fields("links", new ArrayList<>(Arrays.asList(
                fields("request_id", "link_a", "band", "5g", "primary_channel", 36, "width_mhz", 160, "center_frequency_mhz", 5250,
                        "subchannels", Arrays.asList(36,40,44,48,52,56,60,64)),
                fields("request_id", "link_b", "band", "5g", "primary_channel", 149, "width_mhz", 80, "center_frequency_mhz", 5775,
                        "subchannels", Arrays.asList(149,153,157,161)))),
                "security", "wpa3_sae", "eht_required", true, "shared_mld_required", true,
                "startup_steps", Arrays.asList("snapshot_current_hotspot", "create_shared_mld", "add_link_a", "add_link_b", "verify_shared_mld_links", "verify_client_negotiation"),
                "recovery_steps", Arrays.asList("remove_created_links", "remove_created_mld", "restore_saved_hotspot", "verify_restored_hotspot"),
                "execution_backend", "not_implemented", "recovery_backend", "not_implemented");
        return fields("schema_version", 1, "operation", preflight ? "preflight" : "plan", "status", preflight ? "preflight_complete" : "planned",
                "read_only", true, "activation_supported", false, "error", null, "plan", plan,
                "preflight", preflight ? fields("wiphy_status", "observed", "phys", new ArrayList<>(Arrays.asList(fields("index", 0,
                        "mlo_support", true, "add_link_command", false, "remove_link_command", false))), "sap_status", "observed",
                        "sap_channels", Arrays.asList(36,40,44,48,149,153,157,161), "requested_channels", "partly_listed") : null);
    }
    static Map<String, Object> failure(String error) {
        Map<String, Object> value = valid(false);
        value.put("plan", null); value.put("error", error);
        value.put("status", "root_required".equals(error) || "local_execution_required".equals(error) ? error : "invalid_request");
        return value;
    }
    @SuppressWarnings("unchecked") private static Map<String, Object> plan(Map<String, Object> value) { return (Map<String, Object>) value.get("plan"); }
    @SuppressWarnings("unchecked") private static Map<String, Object> preflight(Map<String, Object> value) { return (Map<String, Object>) value.get("preflight"); }
    @SuppressWarnings("unchecked") private static Map<String, Object> link(Map<String, Object> value, int index) { return (Map<String, Object>) ((List<?>) plan(value).get("links")).get(index); }
    @SuppressWarnings("unchecked") private static Map<String, Object> phy(Map<String, Object> value) { return (Map<String, Object>) ((List<?>) preflight(value).get("phys")).get(0); }
    private static Map<String, Object> fields(Object... pairs) {
        Map<String, Object> value = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) value.put((String) pairs[i], pairs[i + 1]);
        return value;
    }
    private static PrivilegeState privilege(PrivilegeState.Backend backend, PrivilegeState.Availability availability, int uid) { return new PrivilegeState(backend, availability, uid, ""); }
    private static void badReport(Map<String, Object> value) { invalid(() -> MloExperimentReport.fromValues(value)); }
    private static void invalid(Runnable action) { try { action.run(); throw new AssertionError("Invalid input accepted"); } catch (IllegalArgumentException | IllegalStateException expected) { checks++; } }
    private static void check(boolean value, String message) { checks++; if (!value) throw new AssertionError(message); }
}
