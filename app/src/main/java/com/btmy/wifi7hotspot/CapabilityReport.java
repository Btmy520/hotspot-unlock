package com.btmy.wifi7hotspot;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Validated capability snapshot. A reported capability never means a running radio feature. */
public final class CapabilityReport {
    public enum Feature {
        REPORTED("reported"), NOT_REPORTED("not_reported"), UNKNOWN("unknown"), ROOT_REQUIRED("root_required");
        public final String wire;
        Feature(String wire) { this.wire = wire; }
        static Feature read(Object value, boolean rootAllowed) {
            for (Feature item : values()) {
                if (item.wire.equals(value) && (rootAllowed || item != ROOT_REQUIRED)) return item;
            }
            throw invalid();
        }
    }

    public enum SixGhzState {
        CHANNELS_REPORTED("channels_reported"), NO_CHANNELS("no_channels"),
        UNKNOWN("unknown"), ROOT_REQUIRED("root_required");
        public final String wire;
        SixGhzState(String wire) { this.wire = wire; }
        static SixGhzState read(Object value) {
            for (SixGhzState item : values()) if (item.wire.equals(value)) return item;
            throw invalid();
        }
    }

    /** Only bounded source/status identifiers may be exported; never raw command output. */
    public static final class Check {
        public final String source;
        public final String status;
        private Check(String source, String status) { this.source = source; this.status = status; }
    }

    public final Integer executorUid;
    public final Feature softapMlo;
    public final Feature bridgedAp;
    public final Feature dbs;
    public final Feature driverDualAp;
    public final SixGhzState sixGhzState;
    public final List<Integer> sixGhzChannels;
    public final List<Check> checks;

    private CapabilityReport(Integer uid, Feature mlo, Feature bridged, Feature dbs,
            Feature dualAp, SixGhzState sixGhz, List<Integer> channels, List<Check> checks) {
        executorUid = uid;
        softapMlo = mlo;
        bridgedAp = bridged;
        this.dbs = dbs;
        driverDualAp = dualAp;
        sixGhzState = sixGhz;
        sixGhzChannels = Collections.unmodifiableList(channels);
        this.checks = Collections.unmodifiableList(checks);
    }

    /** Validates decoded JSON types and schema before any capability is rendered. */
    public static CapabilityReport fromValues(Map<String, Object> values) {
        if (integer(values.get("schema_version")) != 1 || !values.containsKey("executor_uid")) throw invalid();
        Object rawUid = values.get("executor_uid");
        Integer uid = rawUid == null ? null : integer(rawUid);
        if (uid != null && uid < 0) throw invalid();
        Feature mlo = Feature.read(values.get("softap_mlo"), false);
        Feature bridged = Feature.read(values.get("bridged_ap"), false);
        Feature dbs = Feature.read(values.get("dbs"), false);
        Feature dual = Feature.read(values.get("driver_dual_ap"), true);
        if (!"not_implemented".equals(values.get("ap_mlo_control"))
                || !"not_implemented".equals(values.get("hbs_control"))) throw invalid();
        Map<?, ?> six = map(values.get("six_ghz"));
        SixGhzState sixState = SixGhzState.read(six.get("state"));
        List<?> rawChannels = list(six.get("channels"));
        if (rawChannels.size() > 233) throw invalid();
        List<Integer> channels = new ArrayList<>();
        Set<Integer> seenChannels = new HashSet<>();
        for (Object rawChannel : rawChannels) {
            int channel = integer(rawChannel);
            if (channel < 1 || channel > 233 || !seenChannels.add(channel)) throw invalid();
            channels.add(channel);
        }
        if ((sixState == SixGhzState.CHANNELS_REPORTED) != !channels.isEmpty()) throw invalid();
        boolean root = uid != null && uid == PrivilegeState.ROOT_UID;
        if (!root && (dual == Feature.REPORTED || dual == Feature.NOT_REPORTED
                || sixState == SixGhzState.CHANNELS_REPORTED || sixState == SixGhzState.NO_CHANNELS)) throw invalid();
        List<?> rawChecks = list(values.get("checks"));
        if (rawChecks.size() > 5) throw invalid();
        List<Check> checks = new ArrayList<>();
        Set<String> seenSources = new HashSet<>();
        for (Object rawCheck : rawChecks) {
            Map<?, ?> check = map(rawCheck);
            Object source = check.get("source");
            Object status = check.get("status");
            if (!oneOf(source, "identity", "softap_features", "wifi_features", "driver_interfaces", "six_ghz_sap")
                    || !oneOf(status, "ok", "command_failed", "invalid_response", "root_required", "not_queried")
                    || !seenSources.add((String) source)) throw invalid();
            checks.add(new Check((String) source, (String) status));
        }
        return new CapabilityReport(uid, mlo, bridged, dbs, dual, sixState, channels, checks);
    }

    /** Whether this snapshot itself confirms root execution, independently of transport. */
    public boolean hasRootIdentity() { return executorUid != null && executorUid == PrivilegeState.ROOT_UID; }

    /** Missing evidence remains unknown; it must never become an unsupported verdict. */
    public boolean hasUnknownEvidence() {
        return executorUid == null || softapMlo == Feature.UNKNOWN || bridgedAp == Feature.UNKNOWN
                || dbs == Feature.UNKNOWN || driverDualAp == Feature.UNKNOWN || sixGhzState == SixGhzState.UNKNOWN;
    }

    /** A stale or contradictory process identity cannot be presented as current. */
    public boolean matchesExecutor(int expectedUid) { return executorUid == null || executorUid == expectedUid; }

    private static boolean oneOf(Object value, String... options) {
        for (String option : options) if (option.equals(value)) return true;
        return false;
    }
    private static int integer(Object value) {
        if (!(value instanceof Integer) && !(value instanceof Long)) throw invalid();
        long number = ((Number) value).longValue();
        if (number < Integer.MIN_VALUE || number > Integer.MAX_VALUE) throw invalid();
        return (int) number;
    }
    private static Map<?, ?> map(Object value) {
        if (!(value instanceof Map)) throw invalid();
        return (Map<?, ?>) value;
    }
    private static List<?> list(Object value) {
        if (!(value instanceof List)) throw invalid();
        return (List<?>) value;
    }
    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Invalid capability report");
    }
}
