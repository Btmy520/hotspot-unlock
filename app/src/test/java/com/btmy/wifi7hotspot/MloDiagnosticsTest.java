package com.btmy.wifi7hotspot;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Host-only strict schema and process-local manual lifecycle checks. */
public final class MloDiagnosticsTest {
    private static int checks;
    public static void main(String[] args) {
        evidenceLayers(); malformedReports(); identityReports(); lifecycle();
        System.out.println("PASS: " + checks + " MLO diagnostic assertions");
    }
    static Map<String, Object> fields(Object... pairs) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) map.put((String) pairs[i], pairs[i + 1]);
        return map;
    }
    static Map<String, Object> base() {
        return fields("schema_version", 1, "executor_uid", 0, "identity_status", "ok",
                "framework_gate", fields("state", "reported", "status", "ok"),
                "framework_resources", fields("status", "ok", "max_mlds", 0, "bridged_supported", false),
                "wifi_hal", fields("status", "observed", "interface_version", 1),
                "hostapd_hal", fields("status", "observed", "interface_version", 1),
                "standard_wifi_mlo_api", "version_requirement_unmet",
                "ap_snapshot", fields("state", "no_ap", "status", "ok", "ap_interface_count", 0, "interfaces", new ArrayList<>()),
                "ap_mlo_control", "not_implemented", "hbs_control", "not_implemented", "ap_mlo_runtime", "unknown", "hbs_runtime", "unknown");
    }
    @SuppressWarnings("unchecked") static Map<String, Object> section(Map<String, Object> values, String key) {
        return (Map<String, Object>) values.get(key);
    }
    static Map<String, Object> observedAp() {
        Map<String, Object> values = base();
        List<Object> interfaces = new ArrayList<>();
        interfaces.add(fields("name", "wlan2", "frequency_mhz", 5745, "band", "5g", "channel", 149,
                "width", "80", "center1_mhz", 5775, "center2_mhz", null));
        values.put("ap_snapshot", fields("state", "observed", "status", "ok", "ap_interface_count", 1, "interfaces", interfaces));
        return values;
    }
    static Map<String, Object> nonroot(long uid) {
        Map<String, Object> values = base(); values.put("executor_uid", uid);
        values.put("framework_gate", fields("state", "root_required", "status", "root_required"));
        values.put("framework_resources", fields("status", "root_required", "max_mlds", null, "bridged_supported", null));
        values.put("wifi_hal", fields("status", "root_required", "interface_version", null));
        values.put("hostapd_hal", fields("status", "root_required", "interface_version", null));
        values.put("standard_wifi_mlo_api", "root_required");
        values.put("ap_snapshot", fields("state", "root_required", "status", "root_required", "ap_interface_count", null, "interfaces", new ArrayList<>()));
        return values;
    }
    static Map<String, Object> unknown() {
        Map<String, Object> values = nonroot(2000); values.put("executor_uid", null); values.put("identity_status", "invalid_response");
        for (String key : new String[]{"framework_gate", "framework_resources", "wifi_hal", "hostapd_hal", "ap_snapshot"}) {
            section(values, key).put("status", "not_queried");
        }
        section(values, "framework_gate").put("state", "unknown");
        section(values, "ap_snapshot").put("state", "unknown");
        values.put("standard_wifi_mlo_api", "unknown");
        return values;
    }
    private static MloDiagnosticsReport report(Map<String, Object> map) { return MloDiagnosticsReport.fromValues(map); }
    private static void evidenceLayers() {
        MloDiagnosticsReport r = report(base());
        check(r.maxMlds == 0 && Boolean.FALSE.equals(r.bridgedSupported), "known zero and false preserved");
        check(r.apInterfaceCount == 0 && r.interfaces.isEmpty(), "reliable no AP stays distinct from unknown");
        check("reported".equals(r.gateState) && "version_requirement_unmet".equals(r.standardWifiMloApi), "reported gate does not override unmet standard version prerequisite");
        check("unknown".equals(r.toValues().get("hbs_runtime")), "capabilities cannot prove HBS runtime");
        for (int version : new int[]{1, 2, 3, 4, Integer.MAX_VALUE}) {
            Map<String, Object> values = base(); section(values, "wifi_hal").put("interface_version", version);
            values.put("standard_wifi_mlo_api", version >= 3 ? "version_requirement_met" : "version_requirement_unmet");
            check(report(values).wifiHal.interfaceVersion == version, "exact observed standard version retained");
            section(values, "hostapd_hal").put("interface_version", Integer.MAX_VALUE);
            check(report(values).standardWifiMloApi.equals(values.get("standard_wifi_mlo_api")), "hostapd version cannot imply Wi-Fi MLO prerequisite");
        }
        for (String error : new String[]{"timed_out", "command_failed", "invalid_response"}) {
            Map<String, Object> values = observedAp(); values.put("framework_gate", fields("state", "unknown", "status", error));
            r = report(values);
            check(r.interfaces.size() == 1 && r.wifiHal.interfaceVersion == 1, "gate failure preserves independent sources");
            values.put("framework_resources", fields("status", error, "max_mlds", null, "bridged_supported", null));
            values.put("ap_snapshot", fields("state", "unknown", "status", error, "ap_interface_count", null, "interfaces", new ArrayList<>()));
            r = report(values); check(r.apInterfaceCount == null && r.maxMlds == null, "failed source cannot become zero");
        }
        for (String error : new String[]{"service_unavailable", "unsupported", "permission_denied", "invalid_response", "remote_error", "timed_out", "command_failed"}) {
            Map<String, Object> values = base(); values.put("wifi_hal", fields("status", error, "interface_version", null));
            values.put("standard_wifi_mlo_api", "unknown");
            r = report(values); check(r.wifiHal.interfaceVersion == null && r.hostapdHal.interfaceVersion == 1, "HAL failure preserves other HAL source");
        }
        for (Object max : new Object[]{null, 0, Integer.MAX_VALUE}) {
            Map<String, Object> values = base(); values.put("framework_resources", fields("status", "incomplete", "max_mlds", max, "bridged_supported", null));
            check(report(values).maxMlds == null ? max == null : report(values).maxMlds.equals(max), "partial maximum preserved");
        }
        Map<String, Object> values = base(); values.put("framework_resources", fields("status", "incomplete", "max_mlds", null, "bridged_supported", false));
        check(Boolean.FALSE.equals(report(values).bridgedSupported), "incomplete resource can contain observed false");
        r = report(observedAp()); check(r.interfaces.size() == 1 && r.interfaces.get(0).channel == 149, "AP parser reused");
        values = observedAp(); values.put("ssid", "PRIVATE_SSID"); values.put("password", "PRIVATE_PASSWORD");
        section(values, "framework_gate").put("raw_error", "PRIVATE_ERROR");
        List<?> entries = (List<?>) section(values, "ap_snapshot").get("interfaces");
        @SuppressWarnings("unchecked") Map<String, Object> item = (Map<String, Object>) entries.get(0);
        item.put("mld_address", "PRIVATE_MLD"); item.put("mac", "PRIVATE_MAC");
        Map<String, Object> rebuilt = report(values).toValues();
        check(!rebuilt.toString().contains("PRIVATE_"), "model rebuild strips all nonprotocol/private data");
        check(report(rebuilt).interfaces.size() == 1, "allowlisted map roundtrip");
    }
    private static void malformedReports() {
        for (String key : base().keySet()) {
            Map<String, Object> values = base(); values.remove(key); invalid(values);
        }
        for (String key : new String[]{"framework_gate", "framework_resources", "wifi_hal", "hostapd_hal", "ap_snapshot"}) {
            for (String field : section(base(), key).keySet()) {
                Map<String, Object> values = base(); section(values, key).remove(field); invalid(values);
            }
        }
        for (Object wrong : new Object[]{"1", 1.0, true, 2, null}) {
            Map<String, Object> values = base(); values.put("schema_version", wrong); invalid(values);
        }
        for (Object wrong : new Object[]{"0", 0.0, false, -1, 4294967296L}) {
            Map<String, Object> values = base(); values.put("executor_uid", wrong); invalid(values);
        }
        for (Object wrong : new Object[]{"0", 0.0, false, -1, Long.MAX_VALUE}) {
            Map<String, Object> values = base(); section(values, "framework_resources").put("max_mlds", wrong); invalid(values);
        }
        for (Object wrong : new Object[]{"false", "true", 0, 1, null}) {
            Map<String, Object> values = base(); section(values, "framework_resources").put("bridged_supported", wrong); invalid(values);
        }
        for (Object wrong : new Object[]{"1", 1.0, false, -1, 0, Long.MAX_VALUE, null}) {
            Map<String, Object> values = base(); section(values, "wifi_hal").put("interface_version", wrong); invalid(values);
        }
        for (String key : new String[]{"ap_mlo_control", "hbs_control", "ap_mlo_runtime", "hbs_runtime", "standard_wifi_mlo_api", "identity_status"}) {
            Map<String, Object> values = base(); values.put(key, "new_unknown_value"); invalid(values);
        }
        Map<String, Object> values = base(); values.put("standard_wifi_mlo_api", "version_requirement_met"); invalid(values);
        values = base(); section(values, "framework_gate").put("state", "unknown"); invalid(values);
        values = base(); section(values, "framework_gate").put("status", "incomplete"); invalid(values);
        values = base(); section(values, "framework_resources").put("status", "incomplete"); invalid(values);
        values = base(); section(values, "framework_resources").put("status", "timed_out"); invalid(values);
        values = base(); section(values, "ap_snapshot").put("state", "unknown"); section(values, "ap_snapshot").put("ap_interface_count", null); invalid(values);
        values = base(); section(values, "ap_snapshot").put("ap_interface_count", 1); invalid(values);
        values = observedAp(); section(values, "ap_snapshot").put("ap_interface_count", 2); invalid(values);
        values = observedAp(); section(values, "ap_snapshot").put("status", "invalid_response"); invalid(values);
        for (String key : new String[]{"framework_gate", "framework_resources", "wifi_hal", "hostapd_hal", "ap_snapshot"}) {
            values = base(); section(values, key).put("status", "not_queried"); invalid(values);
        }
        values = observedAp();
        @SuppressWarnings("unchecked") List<Object> entries = (List<Object>) section(values, "ap_snapshot").get("interfaces");
        entries.add(entries.get(0)); section(values, "ap_snapshot").put("ap_interface_count", 2); invalid(values);
    }
    private static void identityReports() {
        for (long uid : new long[]{1, 2000, 10000, 4294967295L}) {
            MloDiagnosticsReport r = report(nonroot(uid));
            check(r.executorUid == uid && r.apInterfaceCount == null && r.wifiHal.interfaceVersion == null, "nonroot identity preserved without querying sources");
            check(!r.matchesRootExecutor(0), "nonroot report cannot satisfy Root request");
            Map<String, Object> values = nonroot(uid); values.put("wifi_hal", fields("status", "observed", "interface_version", 1)); invalid(values);
        }
        for (String error : new String[]{"invalid_response", "command_failed", "timed_out"}) {
            Map<String, Object> values = unknown(); values.put("identity_status", error);
            check(report(values).executorUid == null && report(values).matchesRootExecutor(0), "identity failure preserves unavailable observations");
        }
        Map<String, Object> values = unknown(); values.put("identity_status", "ok"); invalid(values);
        values = base(); values.put("executor_uid", null); invalid(values);
        values = nonroot(0); invalid(values);
    }
    private static PrivilegeState root() { return new PrivilegeState(PrivilegeState.Backend.ROOT, PrivilegeState.Availability.READY, 0, ""); }
    private static void lifecycle() {
        PrivilegeState identity = root();
        PrivilegeState shizukuRoot = new PrivilegeState(PrivilegeState.Backend.SHIZUKU, PrivilegeState.Availability.READY, 0, "");
        PrivilegeState shell = new PrivilegeState(PrivilegeState.Backend.SHIZUKU, PrivilegeState.Availability.READY, 2000, "");
        check(MloDiagnosticsState.authorized(identity) && MloDiagnosticsState.authorized(shizukuRoot), "both verified UID0 transports permitted");
        check(!MloDiagnosticsState.authorized(shell) && !MloDiagnosticsState.authorized(null), "shell/nonready channels denied");
        MloDiagnosticsState state = new MloDiagnosticsState();
        denied(state, shell, false, true); denied(state, identity, true, true); denied(state, identity, false, false);
        check(!state.isBusy() && state.report() == null, "initial rendering does not query");
        long first = state.begin(identity, false, true);
        check(!state.complete(first, identity, true, report(base()), 0, 1) && state.isBusy(), "asset success not diagnostic completion");
        check(state.prepared(first, identity, true, true), "read only after prepared with same foreground identity");
        check(!state.prepared(first, identity, true, true), "duplicate preparation cannot submit second query");
        state.complete(first, identity, true, report(base()), 0, 10);
        check(state.status() == MloDiagnosticsState.Status.READY && state.capturedAtMs() == 10 && !state.isBusy(), "fresh valid report accepted");
        state.expire(); check(state.report() == null && state.capturedAtMs() == 0, "background clears report and export timestamp");
        long request = state.begin(identity, false, true);
        MloDiagnosticsState recreated = state;
        state.expire();
        check(recreated.isBusy(), "recreated Activity retains pending request ownership");
        denied(recreated, identity, false, true);
        check(!state.prepared(request, identity, false, true) && !state.isBusy(), "destroyed/background owner cancels unsubmitted read and releases lock");
        request = state.begin(identity, false, true); state.prepared(request, identity, true, true);
        state.expire(); state.complete(request, identity, false, report(observedAp()), 0, 11);
        check(!recreated.isBusy() && recreated.report() == null && recreated.status() == MloDiagnosticsState.Status.EXPIRED,
                "destroyed Activity completion releases shared ownership without reviving report");
        request = state.begin(identity, false, true); state.prepared(request, identity, true, true);
        state.observeIdentity(shizukuRoot); check(state.isBusy(), "session loss does not release pending read early");
        state.observeIdentity(identity); state.complete(request, identity, true, report(base()), 0, 12);
        check(state.status() == MloDiagnosticsState.Status.EXPIRED, "returning to former identity cannot restore stale query");
        long next = state.begin(shizukuRoot, false, true);
        check(!state.complete(request, identity, true, report(base()), 0, 13) && state.isBusy(), "stale callback cannot release next request");
        state.failed(next, shizukuRoot, true);
        check(state.status() == MloDiagnosticsState.Status.FAILED && !state.isBusy(), "preparation transport error releases lock");
        next = state.begin(identity, false, true); state.prepared(next, identity, true, true);
        state.complete(next, identity, true, report(nonroot(2000)), 0, 14);
        check(state.status() == MloDiagnosticsState.Status.FAILED, "unexpected report identity rejected");
        next = state.begin(identity, false, true); state.prepared(next, identity, true, true);
        state.complete(next, identity, true, report(base()), 1, 15);
        check(state.status() == MloDiagnosticsState.Status.FAILED, "nonzero transport cannot report a fresh snapshot");
        next = state.begin(identity, false, true); state.prepared(next, identity, true, true); state.failed(next, identity, false);
        check(!state.isBusy() && state.status() == MloDiagnosticsState.Status.EXPIRED, "timeout after background releases lock");
        next = state.begin(identity, false, true); state.prepared(next, identity, true, true);
        state.complete(next, identity, true, report(unknown()), 0, 16);
        check(state.report() != null && state.status() == MloDiagnosticsState.Status.READY, "valid source failure envelope retained rather than generic unsupported");
        check(!state.failed(next, identity, true), "duplicate terminal event ignored");
    }
    private static void denied(MloDiagnosticsState state, PrivilegeState identity, boolean other, boolean foreground) {
        try { state.begin(identity, other, foreground); throw new AssertionError("unavailable query accepted"); }
        catch (IllegalStateException expected) { checks++; }
    }
    private static void invalid(Map<String, Object> values) {
        try { report(values); throw new AssertionError("invalid diagnostic accepted: " + values); }
        catch (IllegalArgumentException expected) { checks++; }
    }
    private static void check(boolean value, String message) { checks++; if (!value) throw new AssertionError(message); }
}
