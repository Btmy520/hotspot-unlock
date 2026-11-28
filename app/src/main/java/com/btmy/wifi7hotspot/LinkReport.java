package com.btmy.wifi7hotspot;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Validated driver AP-interface observations, never a count or proof of MLO links.
 * 中文：经校验的驱动层 AP 接口观测报告，仅反映接口状态，绝不作为 MLO 链路数量或生效的证明。
 */
public final class LinkReport {
    /**
     * Overall AP-interface observation state ({@code OBSERVED}, {@code NO_AP},
     * {@code UNKNOWN}, {@code ROOT_REQUIRED}).
     * 中文：AP 接口总体观测状态枚举（已观测到接口、无活跃 AP、未知、需要 Root 权限）。
     */
    public enum State {
        OBSERVED("observed"), NO_AP("no_ap"), UNKNOWN("unknown"), ROOT_REQUIRED("root_required");
        /** Wire-format string value for this observation state. 中文：该观测状态对应的协议字符串值。 */
        public final String wire;
        State(String wire) { this.wire = wire; }
        static State read(Object value) {
            for (State item : values()) if (item.wire.equals(value)) return item;
            throw invalid();
        }
    }

    /**
     * Validated radio parameters observed on one AP network interface.
     * 中文：单个 AP 网络接口上观测到的经校验射频参数。
     */
    public static final class InterfaceObservation {
        /** Linux network interface name (e.g. {@code ap0}). 中文：Linux 网络接口名（例如 {@code ap0}）。 */
        public final String name;
        /** Observed primary frequency in MHz, or {@code null}. 中文：观测到的主频点（MHz），未知时为 {@code null}。 */
        public final Integer frequencyMhz;
        /**
         * Observed band label ({@code "2.4g"}, {@code "5g"}, or {@code "6g"}), or {@code null}.
         * 中文：观测到的频段标识（{@code "2.4g"}、{@code "5g"} 或 {@code "6g"}），未知时为 {@code null}。
         */
        public final String band;
        /** Observed primary channel number, or {@code null}. 中文：观测到的主信道号，未知时为 {@code null}。 */
        public final Integer channel;
        /**
         * Observed channel width label (e.g. {@code "20"} to {@code "320"}), or {@code null}.
         * 中文：观测到的信道带宽标识（如 {@code "80"}、{@code "160"}、{@code "320"}），未知时为 {@code null}。
         */
        public final String width;
        /** First segment center frequency in MHz, or {@code null}. 中文：第一段中心频率（MHz），未知时为 {@code null}。 */
        public final Integer center1Mhz;
        /**
         * Second segment center frequency in MHz (for {@code 80+80}), or {@code null}.
         * 中文：{@code 80+80} 带宽下的第二段中心频率（MHz），不适用或未知时为 {@code null}。
         */
        public final Integer center2Mhz;
        InterfaceObservation(Map<?, ?> values) {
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
        /**
         * Returns whether any required radio parameter for this interface observation is missing.
         * 中文：返回该接口观测是否缺少任一必需射频参数（包括 {@code 80+80} 的第二中心频点）。
         */
        public boolean isPartial() {
            return frequencyMhz == null || band == null || channel == null || width == null
                    || center1Mhz == null || ("80+80".equals(width) && center2Mhz == null);
        }
    }

    /**
     * Bounded per-source probe result ({@code identity} or {@code iw_dev}).
     * 中文：按来源记录的受限探测检查结果（{@code identity} 或 {@code iw_dev}）。
     */
    public static final class Check {
        /** Allowlisted probe source identifier. 中文：白名单内的探测来源标识。 */
        public final String source;
        /** Allowlisted probe execution status. 中文：白名单内的探测执行状态。 */
        public final String status;
        private Check(String source, String status) { this.source = source; this.status = status; }
    }

    /** Executor UID reported by the command, or {@code null} if unknown. 中文：命令上报的执行者 UID，未知时为 {@code null}。 */
    public final Integer executorUid;
    /** Overall AP-interface observation state. 中文：总体 AP 接口观测状态。 */
    public final State state;
    /**
     * Observed AP interface count, or {@code null} when not root-observed.
     * 中文：观测到的 AP 接口数量，未在 Root 权限下完成观测时为 {@code null}。
     */
    public final Integer apInterfaceCount;
    /** Unmodifiable list of observed AP interface entries. 中文：已观测到的 AP 接口条目不可变列表。 */
    public final List<InterfaceObservation> interfaces;
    /** Unmodifiable list of per-source probe check results. 中文：按来源汇总的探测检查结果不可变列表。 */
    public final List<Check> checks;

    private LinkReport(Integer uid, State state, Integer count, List<InterfaceObservation> interfaces, List<Check> checks) {
        executorUid = uid;
        this.state = state;
        apInterfaceCount = count;
        this.interfaces = Collections.unmodifiableList(interfaces);
        this.checks = Collections.unmodifiableList(checks);
    }

    /**
     * Requires the complete typed schema and strips all non-protocol data before display or export.
     * 中文：按完整类型化 Schema 校验输入，并在展示或导出前剥离所有非协议字段。
     */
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

    /**
     * Verifies that {@code expectedUid} is root and consistent with this report's executor UID.
     * 中文：校验预期 UID 为 Root 且与本报告记录的执行者 UID 一致。
     */
    public boolean matchesRootExecutor(int expectedUid) {
        return expectedUid == PrivilegeState.ROOT_UID && (executorUid == null || executorUid == expectedUid);
    }

    private static boolean failedCheck(String status) {
        return "command_failed".equals(status) || "invalid_response".equals(status);
    }

    /**
     * Checks arithmetic consistency only; device channel and width availability belongs to the core.
     * 中文：仅校验频段、频点与信道号的算术一致性；设备支持的信道与带宽判定由核心程序负责。
     */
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
