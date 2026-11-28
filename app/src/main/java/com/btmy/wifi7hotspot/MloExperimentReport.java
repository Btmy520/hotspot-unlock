package com.btmy.wifi7hotspot;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Typed, bounded experimental MLO plan and preflight report. A complete preflight is not activation approval.
 * 中文：强类型、有界的实验性 MLO 规划与预检报告；完成预检并不代表已获激活许可。
 */
public final class MloExperimentReport {
    private static final String[] STARTUP = {"snapshot_current_hotspot", "create_shared_mld", "add_link_a", "add_link_b",
            "verify_shared_mld_links", "verify_client_negotiation"};
    private static final String[] RECOVERY = {"remove_created_links", "remove_created_mld", "restore_saved_hotspot", "verify_restored_hotspot"};
    /**
     * Operation type (plan or preflight), outcome status, and optional error token.
     * 中文：操作类型（plan 或 preflight）、结果状态及可选的错误标识。
     */
    public final String operation, status, error;
    /** Unmodifiable list of the two validated planned 5 GHz links. 中文：两条经过校验的 5 GHz 规划链路的不可变列表。 */
    public final List<Link> links;
    /**
     * Read-only preflight probe summary when operation is preflight, else null.
     * 中文：预检操作对应的只读探测摘要，规划模式下为 null。
     */
    public final Preflight preflight;

    /**
     * Validated geometry of one planned 5 GHz link entry.
     * 中文：单条规划 5 GHz 链路的已校验频谱几何参数。
     */
    public static final class Link {
        /** Request link identifier (link_a or link_b). 中文：请求链路标识（link_a 或 link_b）。 */
        public final String requestId;
        /**
         * Primary channel number, bandwidth in MHz, and center frequency in MHz.
         * 中文：主信道号、带宽（MHz）与中心频率（MHz）。
         */
        public final int channel, width, centerFrequency;
        /** Ordered 20 MHz subchannels covered by this link. 中文：该链路覆盖的有序 20 MHz 子信道列表。 */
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
    /**
     * Observed nl80211 wiphy MLO capability flags for one wireless PHY.
     * 中文：单个无线 PHY 的 nl80211 wiphy MLO 能力观测标志。
     */
    public static final class Phy {
        /** Unsigned kernel wiphy index. 中文：无符号内核 wiphy 索引。 */
        public final long index;
        /**
         * Whether the PHY advertises MLO support, add-link command, and remove-link command.
         * 中文：指示该 PHY 是否声明支持 MLO、添加链路命令及移除链路命令。
         */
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
    /**
     * Read-only preflight probe results covering wiphy MLO flags and SAP channel availability.
     * 中文：涵盖 wiphy MLO 能力与 SoftAP 信道可用性的只读预检探测结果。
     */
    public static final class Preflight {
        /**
         * Wiphy query status, SAP query status, and requested-channel membership summary.
         * 中文：wiphy 查询状态、SAP 查询状态以及请求信道的列表命中摘要。
         */
        public final String wiphyStatus, sapStatus, requestedChannels;
        /** Unmodifiable list of observed wireless PHYs. 中文：观测到的无线 PHY 不可变列表。 */
        public final List<Phy> phys;
        /** Unmodifiable list of 5 GHz channels reported as SAP-capable. 中文：报告支持 SoftAP 的 5 GHz 信道不可变列表。 */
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
    /**
     * Constructs and validates an experiment report from a parsed JSON map.
     * 中文：从解析后的 JSON 键值映射构建并校验 MLO 实验报告。
     */
    public static MloExperimentReport fromValues(Map<String, Object> values) { return new MloExperimentReport(values); }
    /**
     * Returns whether the operation produced a valid plan or completed preflight.
     * 中文：返回本次实验操作是否生成有效规划或完成了预检。
     */
    public boolean successful() { return "planned".equals(status) || "preflight_complete".equals(status); }
    /**
     * Returns whether this report matches the requested operation and link parameters.
     * 中文：判断该报告是否与请求的操作类型及双链路信道/带宽参数匹配。
     */
    public boolean matches(String expectedOperation, MloExperimentRequest request) {
        return operation.equals(expectedOperation) && (!successful() || (links.get(0).channel == request.channelA
                && links.get(0).width == request.widthA && links.get(1).channel == request.channelB && links.get(1).width == request.widthB));
    }
    /**
     * Exports a fresh whitelisted map so raw fields and unknown properties never reach the clipboard.
     * 中文：导出全新的白名单字段映射，确保原始字段与未知属性不会流入剪贴板。
     */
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
