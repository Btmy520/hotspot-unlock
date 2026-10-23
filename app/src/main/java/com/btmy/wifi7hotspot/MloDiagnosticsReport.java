package com.btmy.wifi7hotspot;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Three independent evidence layers. No field in this protocol proves MLO/HBS activation. */
public final class MloDiagnosticsReport {
    public final Long executorUid;
    public final String identityStatus;
    public final String gateState, gateStatus, resourcesStatus;
    public final Integer maxMlds;
    public final Boolean bridgedSupported;
    public final Hal wifiHal, hostapdHal;
    public final String standardWifiMloApi;
    public final String apState, apStatus;
    public final Integer apInterfaceCount;
    public final List<LinkReport.InterfaceObservation> interfaces;

    public static final class Hal {
        public final String status;
        public final Integer interfaceVersion;
        private Hal(Map<?, ?> values) {
            status = choice(values.get("status"), "observed", "root_required", "service_unavailable", "unsupported",
                    "permission_denied", "invalid_response", "remote_error", "timed_out", "command_failed", "not_queried");
            interfaceVersion = nullableInt(values, "interface_version", 1, Integer.MAX_VALUE);
            if ("observed".equals(status) != (interfaceVersion != null)) throw invalid();
        }
        private Map<String, Object> values() { return fields("status", status, "interface_version", interfaceVersion); }
    }
    private MloDiagnosticsReport(Map<String, Object> values) {
        if (integer(values.get("schema_version")) != 1) throw invalid();
        executorUid = nullableLong(values, "executor_uid", 0, 4294967295L);
        identityStatus = source(values.get("identity_status"));
        Map<?, ?> gate = map(values.get("framework_gate"));
        gateState = choice(gate.get("state"), "reported", "not_reported", "unknown", "root_required");
        gateStatus = source(gate.get("status"));
        if (("reported".equals(gateState) || "not_reported".equals(gateState)) != "ok".equals(gateStatus)) throw invalid();
        Map<?, ?> resources = map(values.get("framework_resources"));
        resourcesStatus = source(resources.get("status"));
        maxMlds = nullableInt(resources, "max_mlds", 0, Integer.MAX_VALUE);
        bridgedSupported = nullableBoolean(resources, "bridged_supported");
        if ("ok".equals(resourcesStatus)) {
            if (maxMlds == null || bridgedSupported == null) throw invalid();
        } else if ("incomplete".equals(resourcesStatus)) {
            if (maxMlds != null && bridgedSupported != null) throw invalid();
        } else if (maxMlds != null || bridgedSupported != null) throw invalid();
        wifiHal = new Hal(map(values.get("wifi_hal")));
        hostapdHal = new Hal(map(values.get("hostapd_hal")));
        standardWifiMloApi = choice(values.get("standard_wifi_mlo_api"), "version_requirement_met",
                "version_requirement_unmet", "unknown", "root_required");
        Map<?, ?> ap = map(values.get("ap_snapshot"));
        apState = choice(ap.get("state"), "observed", "no_ap", "unknown", "root_required");
        apStatus = source(ap.get("status"));
        apInterfaceCount = nullableInt(ap, "ap_interface_count", 0, 32);
        Object rawInterfaces = ap.get("interfaces");
        if (!(rawInterfaces instanceof List) || ((List<?>) rawInterfaces).size() > 32) throw invalid();
        List<LinkReport.InterfaceObservation> observations = new ArrayList<>();
        Set<String> names = new HashSet<>();
        for (Object item : (List<?>) rawInterfaces) {
            LinkReport.InterfaceObservation observation = new LinkReport.InterfaceObservation(map(item));
            if (!names.add(observation.name)) throw invalid();
            observations.add(observation);
        }
        interfaces = Collections.unmodifiableList(observations);
        if ("observed".equals(apState)) {
            if (!"ok".equals(apStatus) || apInterfaceCount == null || apInterfaceCount == 0
                    || apInterfaceCount != interfaces.size()) throw invalid();
        } else if ("no_ap".equals(apState)) {
            if (!"ok".equals(apStatus) || apInterfaceCount == null || apInterfaceCount != 0 || !interfaces.isEmpty()) throw invalid();
        } else if (apInterfaceCount != null || !interfaces.isEmpty() || "ok".equals(apStatus)) throw invalid();
        if (!"not_implemented".equals(values.get("ap_mlo_control")) || !"not_implemented".equals(values.get("hbs_control"))
                || !"unknown".equals(values.get("ap_mlo_runtime")) || !"unknown".equals(values.get("hbs_runtime"))) throw invalid();
        validateIdentityAndSources();
    }
    private void validateIdentityAndSources() {
        if (executorUid == null) {
            if (!failed(identityStatus) || !"not_queried".equals(gateStatus) || !"unknown".equals(gateState)
                    || !"not_queried".equals(resourcesStatus) || !"not_queried".equals(wifiHal.status)
                    || !"not_queried".equals(hostapdHal.status) || !"unknown".equals(standardWifiMloApi)
                    || !"not_queried".equals(apStatus) || !"unknown".equals(apState)) throw invalid();
        } else if (executorUid != 0) {
            if (!"ok".equals(identityStatus) || !"root_required".equals(gateStatus) || !"root_required".equals(gateState)
                    || !"root_required".equals(resourcesStatus) || !"root_required".equals(wifiHal.status)
                    || !"root_required".equals(hostapdHal.status) || !"root_required".equals(standardWifiMloApi)
                    || !"root_required".equals(apStatus) || !"root_required".equals(apState)) throw invalid();
        } else {
            if (!"ok".equals(identityStatus) || !("ok".equals(gateStatus) || failed(gateStatus))
                    || (failed(gateStatus) && !"unknown".equals(gateState))
                    || !("ok".equals(resourcesStatus) || "incomplete".equals(resourcesStatus) || failed(resourcesStatus))
                    || "root_required".equals(wifiHal.status) || "not_queried".equals(wifiHal.status)
                    || "root_required".equals(hostapdHal.status) || "not_queried".equals(hostapdHal.status)
                    || !("ok".equals(apStatus) || failed(apStatus))
                    || (failed(apStatus) && !"unknown".equals(apState))) throw invalid();
            String derived = wifiHal.interfaceVersion == null ? "unknown"
                    : wifiHal.interfaceVersion >= 3 ? "version_requirement_met" : "version_requirement_unmet";
            if (!derived.equals(standardWifiMloApi)) throw invalid();
        }
    }
    public static MloDiagnosticsReport fromValues(Map<String, Object> values) { return new MloDiagnosticsReport(values); }
    public boolean matchesRootExecutor(int uid) { return uid == 0 && (executorUid == null || executorUid == 0); }

    /** Rebuild only protocol fields. Unknown input properties never reach display or export. */
    public Map<String, Object> toValues() {
        List<Object> observed = new ArrayList<>();
        for (LinkReport.InterfaceObservation item : interfaces) observed.add(fields("name", item.name,
                "frequency_mhz", item.frequencyMhz, "band", item.band, "channel", item.channel,
                "width", item.width, "center1_mhz", item.center1Mhz, "center2_mhz", item.center2Mhz));
        return fields("schema_version", 1, "executor_uid", executorUid, "identity_status", identityStatus,
                "framework_gate", fields("state", gateState, "status", gateStatus),
                "framework_resources", fields("status", resourcesStatus, "max_mlds", maxMlds, "bridged_supported", bridgedSupported),
                "wifi_hal", wifiHal.values(), "hostapd_hal", hostapdHal.values(), "standard_wifi_mlo_api", standardWifiMloApi,
                "ap_snapshot", fields("state", apState, "status", apStatus, "ap_interface_count", apInterfaceCount, "interfaces", observed),
                "ap_mlo_control", "not_implemented", "hbs_control", "not_implemented", "ap_mlo_runtime", "unknown", "hbs_runtime", "unknown");
    }
    private static boolean failed(String status) {
        return "timed_out".equals(status) || "command_failed".equals(status) || "invalid_response".equals(status);
    }
    private static String source(Object value) {
        return choice(value, "ok", "incomplete", "timed_out", "command_failed", "invalid_response", "root_required", "not_queried");
    }
    private static Map<String, Object> fields(Object... pairs) {
        Map<String, Object> values = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) values.put((String) pairs[i], pairs[i + 1]);
        return values;
    }
    private static Map<?, ?> map(Object value) {
        if (!(value instanceof Map)) throw invalid();
        return (Map<?, ?>) value;
    }
    private static long integer(Object value) {
        if (!(value instanceof Integer) && !(value instanceof Long)) throw invalid();
        return ((Number) value).longValue();
    }
    private static Long nullableLong(Map<?, ?> values, String key, long min, long max) {
        if (!values.containsKey(key)) throw invalid();
        Object value = values.get(key);
        if (value == null) return null;
        long number = integer(value);
        if (number < min || number > max) throw invalid();
        return number;
    }
    private static Integer nullableInt(Map<?, ?> values, String key, int min, int max) {
        Long value = nullableLong(values, key, min, max);
        return value == null ? null : value.intValue();
    }
    private static Boolean nullableBoolean(Map<?, ?> values, String key) {
        if (!values.containsKey(key)) throw invalid();
        Object value = values.get(key);
        if (value != null && !(value instanceof Boolean)) throw invalid();
        return (Boolean) value;
    }
    private static String choice(Object value, String... allowed) {
        for (String item : allowed) if (item.equals(value)) return item;
        throw invalid();
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("Invalid MLO diagnostic report"); }
}
