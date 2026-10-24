package com.btmy.wifi7hotspot;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Typed, bounded experimental plan. A complete preflight is not activation approval. */
public final class MloExperimentReport {
    private static final String[] STARTUP = {"snapshot_current_hotspot", "create_shared_mld", "add_link_a", "add_link_b",
            "verify_shared_mld_links", "verify_client_negotiation"};
    private static final String[] RECOVERY = {"remove_created_links", "remove_created_mld", "restore_saved_hotspot", "verify_restored_hotspot"};
    public final String operation, status, error;
    public final List<Link> links;
    public final Preflight preflight;

    public static final class Link {
        public final String requestId;
        public final int channel, width, centerFrequency;
        public final List<Integer> subchannels;
        private Link(Map<?, ?> values, String expectedId) {
            requestId = choice(required(values, "request_id"), expectedId);
            choice(required(values, "band"), "5g");
            channel = integer(required(values, "primary_channel"), 1, 165);
            width = integer(required(values, "width_mhz"), 20, 160);
            if (width != 20 && width != 40 && width != 80 && width != 160) throw invalid();
            centerFrequency = integer(required(values, "center_frequency_mhz"), 5000, 5900);
            subchannels = channels(required(values, "subchannels"), 8);
            if (subchannels.size() != width / 20 || !subchannels.contains(channel)) throw invalid();
            for (int i = 1; i < subchannels.size(); i++) {
                if (subchannels.get(i) - subchannels.get(i - 1) != 4) throw invalid();
            }
            int first = subchannels.get(0), last = subchannels.get(subchannels.size() - 1);
            if (centerFrequency != 5000 + (first + last) * 5 / 2 || !validBlock(first, width)) throw invalid();
        }
        private static boolean validBlock(int first, int width) {
            if (width == 20) return MloExperimentRequest.isChannel(first);
            int[] starts = width == 40 ? new int[]{36, 44, 52, 60, 100, 108, 116, 124, 132, 140, 149, 157}
                    : width == 80 ? new int[]{36, 52, 100, 116, 132, 149} : new int[]{36, 100};
            for (int candidate : starts) if (first == candidate) return true;
            return false;
        }
        private Map<String, Object> values() {
            return fields("request_id", requestId, "band", "5g", "primary_channel", channel, "width_mhz", width,
                    "center_frequency_mhz", centerFrequency, "subchannels", subchannels);
        }
    }
    public static final class Phy {
        public final long index;
        public final boolean mloSupport, addLinkCommand, removeLinkCommand;
        private Phy(Map<?, ?> values) {
            index = unsignedIndex(required(values, "index"));
            mloSupport = bool(required(values, "mlo_support"));
            addLinkCommand = bool(required(values, "add_link_command"));
            removeLinkCommand = bool(required(values, "remove_link_command"));
        }
        private Map<String, Object> values() {
            return fields("index", index, "mlo_support", mloSupport, "add_link_command", addLinkCommand, "remove_link_command", removeLinkCommand);
        }
    }
    public static final class Preflight {
        public final String wiphyStatus, sapStatus, requestedChannels;
        public final List<Phy> phys;
        public final List<Integer> sapChannels;
        private Preflight(Map<?, ?> values, List<Link> links) {
            wiphyStatus = source(required(values, "wiphy_status"));
            sapStatus = source(required(values, "sap_status"));
            requestedChannels = choice(required(values, "requested_channels"), "all_listed", "partly_listed", "none_listed", "unknown");
            List<Phy> result = new ArrayList<>();
            Set<Long> indices = new HashSet<>();
            for (Object raw : list(required(values, "phys"), 32)) {
                Phy phy = new Phy(map(raw));
                if (!indices.add(phy.index)) throw invalid();
                result.add(phy);
            }
            phys = Collections.unmodifiableList(result);
            if ("observed".equals(wiphyStatus) == phys.isEmpty()) throw invalid();
            sapChannels = channels(required(values, "sap_channels"), 25);
            if (!"observed".equals(sapStatus)) {
                if (!sapChannels.isEmpty() || !"unknown".equals(requestedChannels)) throw invalid();
            } else {
                int found = 0, total = 0;
                for (Link link : links) for (int channel : link.subchannels) {
                    total++;
                    if (sapChannels.contains(channel)) found++;
                }
                String expected = found == total ? "all_listed" : found == 0 ? "none_listed" : "partly_listed";
                if (!expected.equals(requestedChannels)) throw invalid();
            }
        }
        private Map<String, Object> values() {
            List<Object> items = new ArrayList<>();
            for (Phy phy : phys) items.add(phy.values());
            return fields("wiphy_status", wiphyStatus, "phys", items, "sap_status", sapStatus, "sap_channels", sapChannels,
                    "requested_channels", requestedChannels);
        }
    }
    private MloExperimentReport(Map<String, Object> values) {
        if (integer(required(values, "schema_version"), 1, 1) != 1 || !bool(required(values, "read_only"))
                || bool(required(values, "activation_supported"))) throw invalid();
        operation = choice(required(values, "operation"), "plan", "preflight");
        status = choice(required(values, "status"), "planned", "preflight_complete", "root_required", "invalid_request", "local_execution_required");
        Object rawError = required(values, "error");
        error = rawError == null ? null : choice(rawError, "root_required", "invalid_channel", "invalid_width", "overlapping_links", "local_execution_required");
        Object rawPlan = required(values, "plan"), rawPreflight = required(values, "preflight");
        if (!successful()) {
            if (rawPlan != null || rawPreflight != null || error == null) throw invalid();
            if ("invalid_request".equals(status)) {
                choice(error, "invalid_channel", "invalid_width", "overlapping_links");
            } else if (!status.equals(error)) throw invalid();
            links = Collections.emptyList();
            preflight = null;
            return;
        }
        if (error != null || !("plan".equals(operation) ? "planned" : "preflight_complete").equals(status)) throw invalid();
        Map<?, ?> plan = map(rawPlan);
        choice(required(plan, "security"), "wpa3_sae");
        if (!bool(required(plan, "eht_required")) || !bool(required(plan, "shared_mld_required"))) throw invalid();
        choice(required(plan, "execution_backend"), "not_implemented");
        choice(required(plan, "recovery_backend"), "not_implemented");
        steps(required(plan, "startup_steps"), STARTUP);
        steps(required(plan, "recovery_steps"), RECOVERY);
        List<?> rawLinks = list(required(plan, "links"), 2);
        if (rawLinks.size() != 2) throw invalid();
        List<Link> parsed = Arrays.asList(new Link(map(rawLinks.get(0)), "link_a"), new Link(map(rawLinks.get(1)), "link_b"));
        for (int channel : parsed.get(0).subchannels) if (parsed.get(1).subchannels.contains(channel)) throw invalid();
        links = Collections.unmodifiableList(parsed);
        preflight = "preflight".equals(operation) ? new Preflight(map(rawPreflight), links) : null;
        if ("plan".equals(operation) && rawPreflight != null) throw invalid();
    }
    public static MloExperimentReport fromValues(Map<String, Object> values) { return new MloExperimentReport(values); }
    public boolean successful() { return "planned".equals(status) || "preflight_complete".equals(status); }
    public boolean matches(String expectedOperation, MloExperimentRequest request) {
        return operation.equals(expectedOperation) && (!successful() || (links.get(0).channel == request.channelA
                && links.get(0).width == request.widthA && links.get(1).channel == request.channelB && links.get(1).width == request.widthB));
    }
    /** Export a fresh whitelist; raw fields and unknown properties never reach the clipboard. */
    public Map<String, Object> toValues() {
        Map<String, Object> plan = null;
        if (successful()) {
            List<Object> items = new ArrayList<>();
            for (Link link : links) items.add(link.values());
            plan = fields("links", items, "security", "wpa3_sae", "eht_required", true, "shared_mld_required", true,
                    "startup_steps", Arrays.asList(STARTUP), "recovery_steps", Arrays.asList(RECOVERY),
                    "execution_backend", "not_implemented", "recovery_backend", "not_implemented");
        }
        return fields("schema_version", 1, "operation", operation, "status", status, "read_only", true,
                "activation_supported", false, "error", error, "plan", plan, "preflight", preflight == null ? null : preflight.values());
    }
    private static void steps(Object value, String[] expected) {
        if (!list(value, expected.length).equals(Arrays.asList(expected))) throw invalid();
    }
    private static List<Integer> channels(Object value, int max) {
        List<Integer> result = new ArrayList<>();
        Set<Integer> seen = new HashSet<>();
        for (Object item : list(value, max)) {
            int channel = integer(item, 1, 165);
            if (!MloExperimentRequest.isChannel(channel) || !seen.add(channel)) throw invalid();
            result.add(channel);
        }
        return Collections.unmodifiableList(result);
    }
    private static Object required(Map<?, ?> values, String key) {
        if (!values.containsKey(key)) throw invalid();
        return values.get(key);
    }
    private static Map<?, ?> map(Object value) { if (!(value instanceof Map)) throw invalid(); return (Map<?, ?>) value; }
    private static List<?> list(Object value, int max) {
        if (!(value instanceof List) || ((List<?>) value).size() > max) throw invalid();
        return (List<?>) value;
    }
    private static int integer(Object value, int min, int max) {
        if (!(value instanceof Integer) && !(value instanceof Long)) throw invalid();
        long number = ((Number) value).longValue();
        if (number < min || number > max) throw invalid();
        return (int) number;
    }
    private static long unsignedIndex(Object value) {
        if (!(value instanceof Integer) && !(value instanceof Long)) throw invalid();
        long result = ((Number) value).longValue();
        if (result < 0 || result > 4294967295L) throw invalid();
        return result;
    }
    private static boolean bool(Object value) { if (!(value instanceof Boolean)) throw invalid(); return (Boolean) value; }
    private static String source(Object value) { return choice(value, "observed", "unavailable", "invalid_response", "timed_out"); }
    private static String choice(Object value, String... choices) {
        for (String item : choices) if (item.equals(value)) return item;
        throw invalid();
    }
    private static Map<String, Object> fields(Object... pairs) {
        Map<String, Object> values = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) values.put((String) pairs[i], pairs[i + 1]);
        return values;
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("Invalid MLO experiment response"); }
}
