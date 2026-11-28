package com.btmy.wifi7hotspot;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Validated capability snapshot. A reported capability never means a running radio feature.
 * 中文：经校验的设备能力快照；已上报某项能力绝不代表对应射频功能正在运行。
 */
public final class CapabilityReport {
    /**
     * Tri-state plus root-gating capability verdict ({@code REPORTED}, {@code NOT_REPORTED},
     * {@code UNKNOWN}, {@code ROOT_REQUIRED}).
     * 中文：单项能力探测结论枚举（已上报、未上报、未知、需要 Root 权限）。
     */
    public enum Feature {
        REPORTED("reported"), NOT_REPORTED("not_reported"), UNKNOWN("unknown"), ROOT_REQUIRED("root_required");
        /** Wire-format string value for this capability verdict. 中文：该能力结论对应的协议字符串值。 */
        public final String wire;
        Feature(String wire) { this.wire = wire; }
        static Feature read(Object value, boolean rootAllowed) {
            for (Feature item : values()) {
                if (item.wire.equals(value) && (rootAllowed || item != ROOT_REQUIRED)) return item;
            }
            throw invalid();
        }
    }

    /**
     * 6 GHz SoftAP channel probe state ({@code CHANNELS_REPORTED}, {@code NO_CHANNELS},
     * {@code UNKNOWN}, {@code ROOT_REQUIRED}).
     * 中文：6 GHz 热点信道探测状态枚举（已上报信道、无可用信道、未知、需要 Root 权限）。
     */
    public enum SixGhzState {
        CHANNELS_REPORTED("channels_reported"), NO_CHANNELS("no_channels"),
        UNKNOWN("unknown"), ROOT_REQUIRED("root_required");
        /** Wire-format string value for this 6 GHz state. 中文：该 6 GHz 状态对应的协议字符串值。 */
        public final String wire;
        SixGhzState(String wire) { this.wire = wire; }
        static SixGhzState read(Object value) {
            for (SixGhzState item : values()) if (item.wire.equals(value)) return item;
            throw invalid();
        }
    }

    /**
     * Only bounded source/status identifiers may be exported; never raw command output.
     * 中文：单条能力检查记录，仅导出受限的来源与状态标识，绝不包含原始命令输出。
     */
    public static final class Check {
        /** Allowlisted probe source identifier. 中文：白名单内的探测来源标识。 */
        public final String source;
        /** Allowlisted probe execution status. 中文：白名单内的探测执行状态。 */
        public final String status;
        private Check(String source, String status) { this.source = source; this.status = status; }
    }

    /** UID reported by the command executor, or {@code null} if unknown. 中文：命令执行者上报的 UID，未知时为 {@code null}。 */
    public final Integer executorUid;
    /** Reported SoftAP MLO capability status. 中文：上报的 SoftAP MLO 能力状态。 */
    public final Feature softapMlo;
    /** Reported bridged AP capability status. 中文：上报的桥接 AP 能力状态。 */
    public final Feature bridgedAp;
    /** Reported dual-band simultaneous (DBS) capability status. 中文：上报的双频并发（DBS）能力状态。 */
    public final Feature dbs;
    /** Reported driver dual-AP capability status. 中文：上报的驱动双 AP 能力状态。 */
    public final Feature driverDualAp;
    /** Observed 6 GHz SoftAP channel availability state. 中文：观测到的 6 GHz 热点信道状态。 */
    public final SixGhzState sixGhzState;
    /** Unmodifiable list of reported 6 GHz channel numbers. 中文：已上报的 6 GHz 信道号不可变列表。 */
    public final List<Integer> sixGhzChannels;
    /** Unmodifiable list of per-source probe check results. 中文：按来源汇总的探测检查结果不可变列表。 */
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

    /**
     * Validates decoded JSON types and schema before any capability is rendered.
     * 中文：在渲染任何能力信息之前校验已解码 JSON 的类型与 Schema 约束。
     */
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

    /**
     * Whether this snapshot itself confirms root execution, independently of transport.
     * 中文：判断该快照自身是否确认由 Root 身份执行，独立于传输通道状态。
     */
    public boolean hasRootIdentity() { return executorUid != null && executorUid == PrivilegeState.ROOT_UID; }

    /**
     * Missing evidence remains unknown; it must never become an unsupported verdict.
     * 中文：判断快照中是否存在未知项；缺失证据应保持未知，绝不可直接判定为不支持。
     */
    public boolean hasUnknownEvidence() {
        return executorUid == null || softapMlo == Feature.UNKNOWN || bridgedAp == Feature.UNKNOWN
                || dbs == Feature.UNKNOWN || driverDualAp == Feature.UNKNOWN || sixGhzState == SixGhzState.UNKNOWN;
    }

    /**
     * Checks executor UID consistency; a stale or contradictory process identity cannot be presented as current.
     * 中文：校验执行者 UID 是否一致；过期或矛盾的进程身份结果不可作为当前状态展示。
     */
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
