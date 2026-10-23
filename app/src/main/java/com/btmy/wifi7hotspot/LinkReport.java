package com.btmy.wifi7hotspot;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Driver AP-interface observations, never a count or proof of MLO links. */
public final class LinkReport {
    public enum State {
        OBSERVED("observed"), NO_AP("no_ap"), UNKNOWN("unknown"), ROOT_REQUIRED("root_required");
        public final String wire;
        State(String wire) { this.wire = wire; }
        static State read(Object value) {
            for (State item : values()) if (item.wire.equals(value)) return item;
            throw invalid();
        }
    }

    public static final class InterfaceObservation {
        public final String name;
        public final Integer frequencyMhz;
        public final String band;
        public final Integer channel;
        public final String width;
        public final Integer center1Mhz;
        public final Integer center2Mhz;
        private InterfaceObservation(Map<?, ?> values) {
            Object rawName = values.get("name");
            if (!(rawName instanceof String) || !((String) rawName).matches("[A-Za-z0-9_.-]{1,15}")) throw invalid();
            name = (String) rawName;
            frequencyMhz = nullableInteger(values, "frequency_mhz", 1, 100000);
            band = nullableChoice(values, "band", "2.4g", "5g", "6g");
            channel = nullableInteger(values, "channel", 1, 233);
            width = nullableChoice(values, "width", "20", "40", "80", "80+80", "160", "320");
            center1Mhz = nullableInteger(values, "center1_mhz", 1, 100000);
            center2Mhz = nullableInteger(values, "center2_mhz", 1, 100000);
            validatePrimary(band, frequencyMhz, channel);
        }
        public boolean isPartial() {
            return frequencyMhz == null || band == null || channel == null || width == null
                    || center1Mhz == null || ("80+80".equals(width) && center2Mhz == null);
        }
    }

    public static final class Check {
        public final String source;
        public final String status;
        private Check(String source, String status) { this.source = source; this.status = status; }
    }

    public final Integer executorUid;
    public final State state;
    public final Integer apInterfaceCount;
    public final List<InterfaceObservation> interfaces;
    public final List<Check> checks;

    private LinkReport(Integer uid, State state, Integer count, List<InterfaceObservation> interfaces, List<Check> checks) {
        executorUid = uid;
        this.state = state;
        apInterfaceCount = count;
        this.interfaces = Collections.unmodifiableList(interfaces);
        this.checks = Collections.unmodifiableList(checks);
    }

    /** Requires the complete typed schema and strips all non-protocol data before display/export. */
    public static LinkReport fromValues(Map<String, Object> values) {
        if (integer(values.get("schema_version")) != 1) throw invalid();
        Integer uid = nullableInteger(values, "executor_uid", 0, Integer.MAX_VALUE);
        State state = State.read(values.get("state"));
        Integer count = nullableInteger(values, "ap_interface_count", 0, 32);
        if (!"unknown".equals(values.get("ap_mlo_runtime")) || !"unknown".equals(values.get("hbs_runtime"))) throw invalid();
        List<?> rawInterfaces = list(values.get("interfaces"));
        if (rawInterfaces.size() > 32) throw invalid();
        List<InterfaceObservation> interfaces = new ArrayList<>();
        Set<String> names = new HashSet<>();
        for (Object value : rawInterfaces) {
            InterfaceObservation item = new InterfaceObservation(map(value));
            if (!names.add(item.name)) throw invalid();
            interfaces.add(item);
        }
        boolean root = uid != null && uid == PrivilegeState.ROOT_UID;
        if (state == State.OBSERVED) {
            if (!root || count == null || count != interfaces.size() || count == 0) throw invalid();
        } else if (state == State.NO_AP) {
            if (!root || count == null || count != 0 || !interfaces.isEmpty()) throw invalid();
        } else if (count != null || !interfaces.isEmpty()) {
            throw invalid();
        }
        List<?> rawChecks = list(values.get("checks"));
        if (rawChecks.size() != 2) throw invalid();
        List<Check> checks = new ArrayList<>();
        Set<String> sources = new HashSet<>();
        for (Object value : rawChecks) {
            Map<?, ?> check = map(value);
            Object source = check.get("source");
            Object status = check.get("status");
            if (!oneOf(source, "identity", "iw_dev")
                    || !oneOf(status, "ok", "command_failed", "invalid_response", "root_required", "not_queried")
                    || !sources.add((String) source)) throw invalid();
            checks.add(new Check((String) source, (String) status));
        }
        String identityStatus = null;
        String driverStatus = null;
        for (Check check : checks) {
            if ("identity".equals(check.source)) identityStatus = check.status;
            else if ("iw_dev".equals(check.source)) driverStatus = check.status;
        }
        if (uid == null) {
            if (state != State.UNKNOWN || !failedCheck(identityStatus) || !"not_queried".equals(driverStatus)) throw invalid();
        } else {
            if (!"ok".equals(identityStatus)) throw invalid();
            if (!root) {
                if (state != State.ROOT_REQUIRED || !"root_required".equals(driverStatus)) throw invalid();
            } else if (state == State.OBSERVED || state == State.NO_AP) {
                if (!"ok".equals(driverStatus)) throw invalid();
            } else if (state != State.UNKNOWN || !failedCheck(driverStatus)) {
                throw invalid();
            }
        }
        return new LinkReport(uid, state, count, interfaces, checks);
    }

    public boolean matchesRootExecutor(int expectedUid) {
        return expectedUid == PrivilegeState.ROOT_UID && (executorUid == null || executorUid == expectedUid);
    }

    private static boolean failedCheck(String status) {
        return "command_failed".equals(status) || "invalid_response".equals(status);
    }

    /** Check arithmetic consistency only; device channel/width availability belongs to the core. */
    private static void validatePrimary(String band, Integer frequency, Integer channel) {
        if (band == null || frequency == null) return;
        int base;
        if ("2.4g".equals(band)) {
            if (frequency < 2400 || frequency >= 2500) throw invalid();
            if (channel != null && channel == 14) {
                if (frequency != 2484) throw invalid();
                return;
            }
            base = 2407;
        } else if ("5g".equals(band)) {
            if (frequency < 4900 || frequency >= 5935) throw invalid();
            base = 5000;
        } else {
            if (frequency < 5935 || frequency > 7125) throw invalid();
            if (channel != null && channel == 2) {
                if (frequency != 5935) throw invalid();
                return;
            }
            base = 5950;
        }
        if (channel != null && frequency != base + channel * 5) throw invalid();
    }

    private static boolean oneOf(Object value, String... options) {
        for (String option : options) if (option.equals(value)) return true;
        return false;
    }
    private static Integer nullableInteger(Map<?, ?> values, String key, int min, int max) {
        if (!values.containsKey(key)) throw invalid();
        Object value = values.get(key);
        if (value == null) return null;
        int number = integer(value);
        if (number < min || number > max) throw invalid();
        return number;
    }
    private static String nullableChoice(Map<?, ?> values, String key, String... options) {
        if (!values.containsKey(key)) throw invalid();
        Object value = values.get(key);
        if (value == null) return null;
        if (!oneOf(value, options)) throw invalid();
        return (String) value;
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
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("Invalid link observation"); }
}
