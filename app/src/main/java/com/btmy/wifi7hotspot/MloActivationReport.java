package com.btmy.wifi7hotspot;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Bounded result of one fixed MLO action. Command acceptance is not link evidence.
 * 中文：单次固定 MLO 操作的有界结果模型，命令被接受并不等同于链路生效证据。
 */
public final class MloActivationReport {
    private static final String[] STATUSES = {
            "started", "stopped", "running", "no_ap", "failed", "ownership_unknown"
    };

    /**
     * Fixed operation name, outcome status, and optional error/detail tokens.
     * 中文：固定操作名、执行结果状态，以及可选的错误码与错误详情标识。
     */
    public final String operation, status, error, detail;
    /**
     * Active AP interface name, generated SSID, 32-hex passphrase, and native hostapd state.
     * 中文：活动 AP 接口名、生成的 SSID、32 位十六进制密码及原生 hostapd 状态。
     */
    public final String iface, ssid, password, nativeState;
    /**
     * Kernel interface index, wiphy index, 5 GHz channel, bandwidth (MHz), MLD ID, and link ID.
     * 中文：内核接口索引、wiphy 索引、5 GHz 信道、带宽（MHz）、MLD ID 与链路 ID。
     */
    public final int ifindex, wiphy, channel, widthMhz, mldId, mldLinkId;
    /**
     * Whether the kernel MLO link was observed and whether the baseline state was restored.
     * 中文：标记内核中是否观测到 MLO 链路，以及基线状态是否已恢复。
     */
    public final boolean kernelLinkPresent, baselineRestored;
    /**
     * Kernel-observed frequency (MHz), nl80211 width enum, and segment-1 center frequency (MHz).
     * 中文：内核观测到的中心频率（MHz）、nl80211 带宽枚举值与主中心频率（MHz）。
     */
    public final Integer kernelFrequencyMhz, kernelWidthEnum, kernelCenter1Mhz;

    private MloActivationReport(Map<String, Object> values) {
        if (number(required(values, "schema_version"), 1, 1) != 1) throw invalid();
        operation = choice(required(values, "operation"), "start", "stop", "status");
        if (number(required(values, "executor_uid"), 0, 0) != 0) throw invalid();
        status = choice(required(values, "status"), STATUSES);
        error = optionalToken(values, "error");
        detail = optionalToken(values, "detail");
        baselineRestored = bool(optional(values, "baseline_restored", Boolean.FALSE));
        if ("failed".equals(status) || "ownership_unknown".equals(status)) {
            if (error == null || detail == null) throw invalid();
            iface = null; ssid = null; password = null; nativeState = null;
            ifindex = wiphy = channel = widthMhz = mldId = mldLinkId = 0;
            kernelLinkPresent = false;
            kernelFrequencyMhz = kernelWidthEnum = kernelCenter1Mhz = null;
            return;
        }
        if (error != null || detail != null) throw invalid();
        if ("stopped".equals(status)) {
            if (!baselineRestored) throw invalid();
            iface = null; ssid = null; password = null; nativeState = null;
            ifindex = wiphy = channel = widthMhz = mldId = mldLinkId = 0;
            kernelLinkPresent = false;
            kernelFrequencyMhz = kernelWidthEnum = kernelCenter1Mhz = null;
            return;
        }
        if ("no_ap".equals(status)) {
            iface = null; ssid = null; password = null; nativeState = null;
            ifindex = wiphy = channel = widthMhz = mldId = mldLinkId = 0;
            kernelLinkPresent = false;
            kernelFrequencyMhz = kernelWidthEnum = kernelCenter1Mhz = null;
            return;
        }
        iface = token(required(values, "iface"));
        if (!iface.startsWith("hmlo")) throw invalid();
        ssid = token(required(values, "ssid"));
        if (!ssid.startsWith("hotspot-unlock-mlo-")) throw invalid();
        password = token(required(values, "password"));
        if (password.length() != 32) throw invalid();
        for (int i = 0; i < password.length(); i++) {
            char character = password.charAt(i);
            if (!((character >= '0' && character <= '9') || (character >= 'a' && character <= 'f'))) throw invalid();
        }
        ifindex = number(required(values, "ifindex"), 1, 1_000_000);
        wiphy = number(required(values, "wiphy"), 0, 1_000_000);
        channel = number(required(values, "channel"), 36, 36);
        widthMhz = number(required(values, "width_mhz"), 80, 80);
        mldId = number(required(values, "mld_id"), 17, 17);
        mldLinkId = number(required(values, "mld_link_id"), 0, 0);
        nativeState = token(required(values, "native_state"));
        kernelLinkPresent = bool(required(values, "kernel_link_present"));
        kernelFrequencyMhz = nullableNumber(values, "kernel_frequency_mhz", 5_000, 6_000);
        kernelWidthEnum = nullableNumber(values, "kernel_width_enum", 0, 8);
        kernelCenter1Mhz = nullableNumber(values, "kernel_center1_mhz", 5_000, 6_000);
        if ("started".equals(status)) {
            if (!"enabled".equals(nativeState) || !kernelLinkPresent || kernelFrequencyMhz == null
                    || kernelWidthEnum == null || kernelCenter1Mhz == null) throw invalid();
        }
    }

    /**
     * Constructs and validates a report from a flat key-value map parsed from JSON.
     * 中文：从 JSON 解析得到的扁平键值映射构建并校验激活报告。
     */
    public static MloActivationReport fromValues(Map<String, Object> values) {
        return new MloActivationReport(values);
    }

    /**
     * Returns whether the reported status represents a successful action outcome.
     * 中文：返回报告状态是否表示该次动作执行成功。
     */
    public boolean successful() {
        return "started".equals(status) || "stopped".equals(status) || "running".equals(status)
                || "no_ap".equals(status);
    }

    /**
     * Returns whether this report's operation and status are valid for the requested action.
     * 中文：返回该报告的操作名与状态组合是否匹配所请求的动作。
     */
    public boolean matches(MloActivationRequest.Action action) {
        if (action == MloActivationRequest.Action.START) {
            return "start".equals(operation) && ("started".equals(status) || "failed".equals(status));
        }
        if (action == MloActivationRequest.Action.STOP) {
            return "stop".equals(operation) && ("stopped".equals(status) || "no_ap".equals(status)
                    || "failed".equals(status) || "ownership_unknown".equals(status));
        }
        return "status".equals(operation) && ("running".equals(status) || "no_ap".equals(status)
                || "ownership_unknown".equals(status));
    }

    /**
     * Returns a fresh whitelisted map for clipboard export; raw command output never leaves the parser.
     * 中文：返回用于剪贴板导出的全新白名单映射，原始命令输出绝不流出解析器。
     */
    public Map<String, Object> toValues() {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("schema_version", 1L);
        values.put("operation", operation);
        values.put("executor_uid", 0L);
        values.put("status", status);
        values.put("error", error);
        values.put("detail", detail);
        values.put("iface", iface);
        values.put("ifindex", (long) ifindex);
        values.put("wiphy", (long) wiphy);
        values.put("ssid", ssid);
        values.put("password", password);
        values.put("channel", (long) channel);
        values.put("width_mhz", (long) widthMhz);
        values.put("mld_id", (long) mldId);
        values.put("mld_link_id", (long) mldLinkId);
        values.put("native_state", nativeState);
        values.put("kernel_link_present", kernelLinkPresent);
        values.put("kernel_frequency_mhz", kernelFrequencyMhz);
        values.put("kernel_width_enum", kernelWidthEnum);
        values.put("kernel_center1_mhz", kernelCenter1Mhz);
        values.put("baseline_restored", baselineRestored);
        return values;
    }

    private static Object required(Map<String, Object> values, String key) {
        if (!values.containsKey(key)) throw invalid();
        return values.get(key);
    }

    private static Object optional(Map<String, Object> values, String key, Object fallback) {
        return values.containsKey(key) ? values.get(key) : fallback;
    }

    private static String optionalToken(Map<String, Object> values, String key) {
        Object value = values.get(key);
        return value == null ? null : token(value);
    }

    private static String token(Object value) {
        if (!(value instanceof String)) throw invalid();
        String text = (String) value;
        if (text.isEmpty() || text.length() > 96) throw invalid();
        for (int i = 0; i < text.length(); i++) {
            char character = text.charAt(i);
            if (!((character >= 'a' && character <= 'z') || (character >= '0' && character <= '9')
                    || character == '-' || character == '_')) throw invalid();
        }
        return text;
    }

    private static String choice(Object value, String... choices) {
        for (String candidate : choices) if (candidate.equals(value)) return candidate;
        throw invalid();
    }

    private static int number(Object value, int min, int max) {
        if (!(value instanceof Long)) throw invalid();
        long number = (Long) value;
        if (number < min || number > max) throw invalid();
        return (int) number;
    }

    private static Integer nullableNumber(Map<String, Object> values, String key, int min, int max) {
        Object value = values.get(key);
        if (value == null) return null;
        return number(value, min, max);
    }

    private static boolean bool(Object value) {
        if (!(value instanceof Boolean)) throw invalid();
        return (Boolean) value;
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Invalid MLO activation response");
    }
}
