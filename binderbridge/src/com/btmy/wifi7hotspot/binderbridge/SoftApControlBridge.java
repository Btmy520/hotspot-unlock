package com.btmy.wifi7hotspot.binderbridge;

import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

/**
 * Pure-JDK SoftAP and Tethering reflection state machine producing schema-v1 JSON responses.
 * Decoupled from Android Binder/Process primitives via {@link Environment} so host tests can
 * exercise Android 12/14/16 reflection contracts and fallback tiers without a physical device.
 * 中文：纯 JDK 的 SoftAP/Tethering 反射状态机，输出 schema_version=1 结构化 JSON 响应，并通过
 * {@link Environment} 与 Android 运行时解耦，支持在主机 JVM 直接回归多代 SDK 反射契约。
 */
public final class SoftApControlBridge {

    static final String PACKAGE_SHELL = "com.android.shell";
    static final int BAND_2GHZ = 1;
    static final int BAND_5GHZ = 2;
    static final int BAND_6GHZ = 4;
    static final int TETHERING_WIFI = 0;
    static final int CONNECTIVITY_SCOPE_GLOBAL = 1;
    static final int WIFI_AP_STATE_DISABLED = 11;

    private SoftApControlBridge() {}

    /**
     * Platform abstraction separating Android service/Binder calls from the reflection state machine.
     * 中文：隔离 Android 系统服务与 Binder 回调的平台抽象接口。
     */
    public interface Environment {
        /** Returns the caller UID (trusted from {@code Process.myUid()}). 中文：返回当前调用方 UID。 */
        int myUid();
        /** Looks up the {@code IWifiManager} proxy, or {@code null} if unavailable. 中文：获取 Wi-Fi 系统服务代理。 */
        Object getWifiService() throws Exception;
        /** Looks up the {@code ITetheringConnector} proxy, or {@code null} if unavailable. 中文：获取 Tethering 系统服务代理。 */
        Object getTetheringService() throws Exception;
        /** Loads {@code android.net.wifi.SoftApConfiguration}. 中文：加载 SoftApConfiguration 类。 */
        Class<?> softApConfigClass() throws ClassNotFoundException;
        /** Loads {@code android.net.wifi.SoftApConfiguration$Builder}. 中文：加载 SoftApConfiguration$Builder 类。 */
        Class<?> softApConfigBuilderClass() throws ClassNotFoundException;
        /** Loads {@code android.net.TetheringRequestParcel}. 中文：加载 TetheringRequestParcel 类。 */
        Class<?> tetheringRequestParcelClass() throws ClassNotFoundException;
        /** Loads {@code android.net.TetheringManager$TetheringRequest$Builder}, or {@code null} if absent. 中文：加载 TetheringRequest$Builder 类，缺失时返回 null。 */
        Class<?> tetheringRequestBuilderClass();
        /** Invokes {@code startTethering} with a non-null listener and returns the result code. 中文：调用 startTethering 并返回结果码。 */
        int invokeStartTethering(Object iTether, Class<?> parcelClass, Object parcel) throws Exception;
        /** Invokes {@code stopTethering} with a non-null listener and returns the result code. 中文：调用 stopTethering 并返回结果码。 */
        int invokeStopTethering(Object iTether) throws Exception;
        /** Sleeps during AP teardown polling. 中文：在等待旧热点关闭轮询期间休眠。 */
        void sleepMs(long ms) throws InterruptedException;
    }

    /**
     * Typed SoftAP apply parameters parsed from the inbound JSON payload.
     * 中文：由入站 JSON 解析出的强类型 SoftAP 应用参数。
     */
    public static final class ApplyRequest {
        final int band;
        final int bandwidth;
        final int channel;
        final int security;
        final boolean wifi6;
        final boolean wifi7;
        final Boolean hiddenSsid;
        final int[] allowedAcsChannels;
        final String explicitPassphrase;
        final boolean rejectMultiBand;

        /**
         * Creates an immutable SoftAP apply request.
         * 中文：构造不可变的 SoftAP 应用请求对象。
         */
        public ApplyRequest(
                int band,
                int bandwidth,
                int channel,
                int security,
                boolean wifi6,
                boolean wifi7,
                Boolean hiddenSsid,
                int[] allowedAcsChannels,
                String explicitPassphrase,
                boolean rejectMultiBand) {
            this.band = band;
            this.bandwidth = bandwidth;
            this.channel = channel;
            this.security = security;
            this.wifi6 = wifi6 || wifi7;
            this.wifi7 = wifi7;
            this.hiddenSsid = hiddenSsid;
            this.allowedAcsChannels = allowedAcsChannels == null ? null : allowedAcsChannels.clone();
            this.explicitPassphrase = explicitPassphrase;
            this.rejectMultiBand = rejectMultiBand;
        }
    }

    /**
     * Structured schema-v1 JSON response emitted for {@code apply}, {@code stop}, and {@code probe_api}.
     * 中文：{@code apply}、{@code stop} 与 {@code probe_api} 的结构化 schema_version=1 JSON 响应封装。
     */
    public static final class Response {
        /** Whether the operation completed successfully. 中文：操作是否成功。 */
        public final boolean ok;
        /** Compact single-line JSON envelope (never contains credentials). 中文：单行脱敏 JSON 响应文本。 */
        public final String json;
        /** Human-readable sanitized failure summary, or {@code null} on success. 中文：脱敏后的错误摘要，成功时为 null。 */
        public final String errorDetail;

        Response(boolean ok, String json, String errorDetail) {
            this.ok = ok;
            this.json = json;
            this.errorDetail = errorDetail;
        }
    }

    /**
     * Probes available framework SoftAP/Tethering reflection methods and fields without mutating state.
     * 中文：只读探测当前系统框架可用的 SoftAP 与 Tethering 反射方法及字段，不修改任何设备配置。
     */
    public static Response probeApi(Environment env) {
        int uid = env.myUid();
        boolean wifiService = false;
        boolean tetheringService = false;
        boolean axSetter = false;
        boolean beSetter = false;
        boolean maxBwSetter = false;
        boolean acsChannelsSetter = false;
        boolean tetherReqBuilder = false;
        boolean tetherReqInlineSoftAp = false;
        boolean tetherParcelUidField = false;

        try {
            wifiService = env.getWifiService() != null;
        } catch (Exception ignored) {
            // Unavailable service reported as false.
        }
        try {
            tetheringService = env.getTetheringService() != null;
        } catch (Exception ignored) {
            // Unavailable service reported as false.
        }

        Class<?> configClass = null;
        try {
            configClass = env.softApConfigClass();
            Class<?> builderClass = env.softApConfigBuilderClass();
            axSetter = hasMethod(builderClass, "setIeee80211axEnabled", boolean.class);
            beSetter = hasMethod(builderClass, "setIeee80211beEnabled", boolean.class);
            maxBwSetter = hasMethod(builderClass, "setMaxChannelBandwidth", int.class);
            acsChannelsSetter = hasMethod(builderClass, "setAllowedAcsChannels", int.class, int[].class);
        } catch (ClassNotFoundException ignored) {
            // Missing framework classes reported as false flags.
        }

        Class<?> reqBuilderClass = env.tetheringRequestBuilderClass();
        if (reqBuilderClass != null) {
            tetherReqBuilder = hasConstructor(reqBuilderClass, int.class) && hasMethod(reqBuilderClass, "build");
            if (configClass != null) {
                tetherReqInlineSoftAp = hasMethod(reqBuilderClass, "setSoftApConfiguration", configClass);
            }
        }

        try {
            Class<?> parcelClass = env.tetheringRequestParcelClass();
            tetherParcelUidField = hasField(parcelClass, "uid");
        } catch (ClassNotFoundException ignored) {
            // Missing parcel class reported as false.
        }

        String json = "{\"schema_version\":1,\"op\":\"probe_api\",\"status\":\"ok\""
                + ",\"executor_uid\":" + uid
                + ",\"wifi_service\":" + wifiService
                + ",\"tethering_service\":" + tetheringService
                + ",\"ieee80211ax_setter\":" + axSetter
                + ",\"ieee80211be_setter\":" + beSetter
                + ",\"max_bandwidth_setter\":" + maxBwSetter
                + ",\"allowed_acs_channels_setter\":" + acsChannelsSetter
                + ",\"tethering_request_builder\":" + tetherReqBuilder
                + ",\"tethering_request_inline_softap\":" + tetherReqInlineSoftAp
                + ",\"tethering_parcel_uid_field\":" + tetherParcelUidField
                + "}";
        return new Response(true, json, null);
    }

    /**
     * Stops Wi-Fi tethering with a non-null result listener and returns a structured JSON envelope.
     * 中文：携带非空回调监听器停止 Wi-Fi 共享热点，并返回结构化 JSON 结果。
     */
    public static Response executeStop(Environment env) {
        try {
            Object iTether = env.getTetheringService();
            if (iTether == null) {
                return errorResponse("stop", "service_unavailable", null, null, -1,
                        "System service 'tethering' is unavailable", null);
            }
            int stopCode = env.invokeStopTethering(iTether);
            int apState = queryApStateSafe(env);
            if (stopCode != 0 && apState != WIFI_AP_STATE_DISABLED) {
                String detail = "System rejected stopTethering (code=" + stopCode + ": "
                        + tetherErrorName(stopCode) + "; apState=" + apState + ")";
                return errorResponse("stop", "tether_rejected", null, stopCode, apState, detail, null);
            }
            String json = "{\"schema_version\":1,\"op\":\"stop\",\"status\":\"ok\""
                    + ",\"tether_code\":" + stopCode
                    + ",\"ap_state\":" + apState + "}";
            return new Response(true, json, null);
        } catch (Exception failure) {
            return classifyException("stop", failure, null);
        }
    }

    /**
     * Applies a SoftAP configuration via {@code SoftApConfiguration$Builder} and starts tethering
     * using {@code TetheringRequest$Builder} with 3-tier fallback, returning a structured JSON envelope.
     * 中文：通过官方 Builder 提交 SoftAP 配置并以三级回退策略拉起热点，返回结构化 JSON 结果。
     */
    public static Response executeApply(ApplyRequest req, Environment env) {
        if (req == null || req.rejectMultiBand) {
            return errorResponse("apply", "invalid_request", null, null, -1,
                    "Multi-band requests have been removed; select one band", null);
        }
        // Guard the transport too, so an older/direct bridge caller cannot bypass the core.
        if (req.band == BAND_6GHZ && env.myUid() != 0) {
            return errorResponse("apply", "root_required", null, null, -1,
                    "6 GHz testing requires Root (UID 0)", null);
        }

        try {
            Object iWifi = env.getWifiService();
            if (iWifi == null) {
                return errorResponse("apply", "service_unavailable", null, null, -1,
                        "System service 'wifi' is unavailable", req.explicitPassphrase);
            }
            Method getSoftApConfigMethod = iWifi.getClass().getMethod("getSoftApConfiguration");
            Object currentConfig = getSoftApConfigMethod.invoke(iWifi);
            if (currentConfig == null) {
                return errorResponse("apply", "service_unavailable", null, null, -1,
                        "IWifiManager.getSoftApConfiguration() returned null", req.explicitPassphrase);
            }

            Class<?> configClass = env.softApConfigClass();
            Class<?> builderClass = env.softApConfigBuilderClass();
            Constructor<?> builderCtor = builderClass.getConstructor(configClass);
            Object builder = builderCtor.newInstance(currentConfig);

            // 1. Wi-Fi 6 & 7 protocols + SSID visibility (capability-gated for older SDKs/ROMs)
            invokeBooleanBuilderSetter(builderClass, builder, "setIeee80211axEnabled", req.wifi6,
                    "Device framework does not support 802.11ax SoftAP");
            invokeBooleanBuilderSetter(builderClass, builder, "setIeee80211beEnabled", req.wifi7,
                    "Device framework does not support 802.11be (Wi-Fi 7) SoftAP");
            if (req.hiddenSsid != null) {
                builderClass.getMethod("setHiddenSsid", boolean.class)
                        .invoke(builder, req.hiddenSsid.booleanValue());
            }

            // 2. Max channel bandwidth
            try {
                builderClass.getMethod("setMaxChannelBandwidth", int.class).invoke(builder, req.bandwidth);
            } catch (NoSuchMethodException unsupportedBw) {
                throw new UnsupportedOperationException(
                        "Device framework does not support SoftApConfiguration.Builder.setMaxChannelBandwidth",
                        unsupportedBw);
            }

            // 3. Replace inherited ACS restrictions, including when returning to auto.
            Method setAllowedChannels = builderClass.getMethod("setAllowedAcsChannels", int.class, int[].class);
            for (int supportedBand : new int[] { BAND_2GHZ, BAND_5GHZ, BAND_6GHZ }) {
                try {
                    setAllowedChannels.invoke(builder, supportedBand, new int[0]);
                } catch (InvocationTargetException ignoredOtherBand) {
                    if (supportedBand == req.band) {
                        throw ignoredOtherBand;
                    }
                }
            }
            if (req.allowedAcsChannels != null && req.allowedAcsChannels.length > 0) {
                builderClass.getMethod("setBand", int.class).invoke(builder, req.band);
                setAllowedChannels.invoke(builder, req.band, req.allowedAcsChannels);
            } else if (req.channel > 0) {
                builderClass.getMethod("setChannel", int.class, int.class).invoke(builder, req.channel, req.band);
            } else {
                builderClass.getMethod("setBand", int.class).invoke(builder, req.band);
            }

            // 4. Passphrase & Security
            if (req.security == 0) {
                builderClass.getMethod("setPassphrase", String.class, int.class).invoke(builder, null, req.security);
            } else {
                String pass = req.explicitPassphrase;
                if (pass == null || pass.length() < 8) {
                    try {
                        pass = (String) configClass.getMethod("getPassphrase").invoke(currentConfig);
                    } catch (ReflectiveOperationException | RuntimeException ignored) {
                        // Fall back to default passphrase below when existing config has no valid WPA2/3 passphrase.
                    }
                }
                if (pass == null || pass.length() < 8) {
                    pass = "12345678";
                }
                builderClass.getMethod("setPassphrase", String.class, int.class).invoke(builder, pass, req.security);
            }

            // 5. Commit configuration
            Object newConfig = builderClass.getMethod("build").invoke(builder);
            Method setSoftApConfigMethod = iWifi.getClass()
                    .getMethod("setSoftApConfiguration", configClass, String.class);
            if (!Boolean.TRUE.equals(setSoftApConfigMethod.invoke(iWifi, newConfig, PACKAGE_SHELL))) {
                return errorResponse("apply", "config_rejected", null, null, getWifiApState(iWifi),
                        "System rejected SoftApConfiguration", req.explicitPassphrase);
            }

            Object iTether = env.getTetheringService();
            if (iTether == null) {
                return errorResponse("apply", "service_unavailable", null, null, getWifiApState(iWifi),
                        "System service 'tethering' is unavailable", req.explicitPassphrase);
            }

            // 6. Stop existing hotspot only when active, and wait for WIFI_AP_STATE_DISABLED (11)
            int initialApState = getWifiApState(iWifi);
            if (initialApState != WIFI_AP_STATE_DISABLED) {
                env.invokeStopTethering(iTether);
                for (int i = 0; i < 20; i++) {
                    env.sleepMs(150);
                    if (getWifiApState(iWifi) == WIFI_AP_STATE_DISABLED) {
                        break;
                    }
                }
                env.sleepMs(200);
            }

            // 7. Start tethering via TetheringRequest.Builder (preserving Android 15/16 defaults)
            // with 3-tier fallback for OEM/Android 16 TETHER_ERROR_INTERNAL_ERROR (code=5).
            Class<?> parcelClass = env.tetheringRequestParcelClass();
            int tier1Code = invokeStartWithRequest(env, iTether, configClass, parcelClass, newConfig, true);
            if (tier1Code == 0) {
                return applyOkResponse(1, getWifiApState(iWifi));
            }
            int tier2Code = invokeStartWithRequest(env, iTether, configClass, parcelClass, null, true);
            if (tier2Code == 0) {
                return applyOkResponse(2, getWifiApState(iWifi));
            }
            int tier3Code = invokeStartWithRequest(env, iTether, configClass, parcelClass, null, false);
            if (tier3Code == 0) {
                return applyOkResponse(3, getWifiApState(iWifi));
            }

            int finalApState = getWifiApState(iWifi);
            String detail = "System rejected startTethering (code=" + tier1Code + ": " + tetherErrorName(tier1Code)
                    + "; nullCfg=" + tier2Code + ": " + tetherErrorName(tier2Code)
                    + "; noExempt=" + tier3Code + ": " + tetherErrorName(tier3Code)
                    + "; apState=" + finalApState + ")";
            return errorResponse("apply", "tether_rejected", 3, tier1Code, finalApState, detail, req.explicitPassphrase);
        } catch (Exception failure) {
            return classifyException("apply", failure, req.explicitPassphrase);
        }
    }

    private static Response applyOkResponse(int fallbackTier, int apState) {
        String json = "{\"schema_version\":1,\"op\":\"apply\",\"status\":\"ok\""
                + ",\"fallback_tier\":" + fallbackTier
                + ",\"tether_code\":0"
                + ",\"ap_state\":" + apState + "}";
        return new Response(true, json, null);
    }

    private static int invokeStartWithRequest(
            Environment env,
            Object iTether,
            Class<?> configClass,
            Class<?> parcelClass,
            Object softApConfig,
            boolean exemptFromEntitlementCheck) throws Exception {
        Object parcel = buildTetheringRequestParcel(
                env, configClass, parcelClass, softApConfig, exemptFromEntitlementCheck);
        return env.invokeStartTethering(iTether, parcelClass, parcel);
    }

    static Object buildTetheringRequestParcel(
            Environment env,
            Class<?> configClass,
            Class<?> parcelClass,
            Object softApConfig,
            boolean exemptFromEntitlementCheck) throws Exception {
        Class<?> builderClass = env.tetheringRequestBuilderClass();
        if (builderClass != null) {
            try {
                Object builder = builderClass.getConstructor(int.class).newInstance(TETHERING_WIFI);
                try {
                    builderClass.getMethod("setConnectivityScope", int.class)
                            .invoke(builder, CONNECTIVITY_SCOPE_GLOBAL);
                } catch (NoSuchMethodException ignored) {
                    // Older API without setConnectivityScope.
                }
                try {
                    builderClass.getMethod("setExemptFromEntitlementCheck", boolean.class)
                            .invoke(builder, exemptFromEntitlementCheck);
                } catch (NoSuchMethodException ignored) {
                    // Older API without setExemptFromEntitlementCheck.
                }
                try {
                    builderClass.getMethod("setShouldShowEntitlementUi", boolean.class).invoke(builder, false);
                } catch (NoSuchMethodException ignored) {
                    // Older API without setShouldShowEntitlementUi.
                }
                if (softApConfig != null && configClass != null) {
                    try {
                        builderClass.getMethod("setSoftApConfiguration", configClass).invoke(builder, softApConfig);
                    } catch (NoSuchMethodException ignored) {
                        // Older API without inline softApConfig; setSoftApConfiguration already persisted it.
                    }
                }
                Object request = builderClass.getMethod("build").invoke(builder);
                Object builtParcel = request.getClass().getMethod("getParcel").invoke(request);
                if (parcelClass.isInstance(builtParcel)) {
                    return builtParcel;
                }
            } catch (ReflectiveOperationException | RuntimeException ignored) {
                // Fall back to direct TetheringRequestParcel construction below.
            }
        }

        Object parcel = parcelClass.getConstructor().newInstance();
        parcelClass.getField("tetheringType").setInt(parcel, TETHERING_WIFI);
        parcelClass.getField("connectivityScope").setInt(parcel, CONNECTIVITY_SCOPE_GLOBAL);
        parcelClass.getField("exemptFromEntitlementCheck").setBoolean(parcel, exemptFromEntitlementCheck);
        parcelClass.getField("showProvisioningUi").setBoolean(parcel, false);
        try {
            parcelClass.getField("uid").setInt(parcel, -1);
        } catch (NoSuchFieldException ignored) {
            // Older Connectivity mainline builds without explicit parcel.uid field.
        }
        if (softApConfig != null) {
            try {
                parcelClass.getField("softApConfig").set(parcel, softApConfig);
            } catch (NoSuchFieldException ignored) {
                // Config is already persisted via setSoftApConfiguration above.
            }
        }
        return parcel;
    }

    private static void invokeBooleanBuilderSetter(
            Class<?> builderClass,
            Object builder,
            String methodName,
            boolean enabled,
            String missingRequiredMessage) throws Exception {
        try {
            builderClass.getMethod(methodName, boolean.class).invoke(builder, enabled);
        } catch (NoSuchMethodException missing) {
            if (enabled) {
                throw new UnsupportedOperationException(missingRequiredMessage, missing);
            }
        }
    }

    private static int queryApStateSafe(Environment env) {
        try {
            Object iWifi = env.getWifiService();
            return iWifi == null ? -1 : getWifiApState(iWifi);
        } catch (Exception ignored) {
            return -1;
        }
    }

    static int getWifiApState(Object iWifi) {
        try {
            Object val = iWifi.getClass().getMethod("getWifiApEnabledState").invoke(iWifi);
            if (val instanceof Integer) {
                return (Integer) val;
            }
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            // Fall back to unknown state (-1) if OEM hides getWifiApEnabledState.
        }
        return -1;
    }

    private static Response classifyException(String op, Exception failure, String secretToRedact) {
        Throwable root = failure;
        if (failure instanceof InvocationTargetException && failure.getCause() != null) {
            root = failure.getCause();
        }
        String kind;
        if (root instanceof SecurityException) {
            kind = "permission_denied";
        } else if (root instanceof UnsupportedOperationException) {
            kind = "unsupported";
        } else if (root instanceof IllegalArgumentException) {
            kind = "invalid_request";
        } else if (root instanceof ReflectiveOperationException) {
            kind = "reflection_error";
        } else {
            kind = "bridge_error";
        }
        String message = root.getMessage();
        if (message == null || message.trim().isEmpty()) {
            message = root.getClass().getSimpleName();
        }
        return errorResponse(op, kind, null, null, -1, message, secretToRedact);
    }

    private static Response errorResponse(
            String op,
            String errorKind,
            Integer fallbackTier,
            Integer tetherCode,
            int apState,
            String detail,
            String secretToRedact) {
        String safeDetail = sanitizeDetail(detail, secretToRedact);
        StringBuilder sb = new StringBuilder(160);
        sb.append("{\"schema_version\":1,\"op\":\"").append(op)
                .append("\",\"status\":\"error\",\"error_kind\":\"").append(errorKind).append('"');
        if (fallbackTier != null) {
            sb.append(",\"fallback_tier\":").append(fallbackTier);
        }
        if (tetherCode != null) {
            sb.append(",\"tether_code\":").append(tetherCode)
                    .append(",\"tether_error\":\"").append(tetherErrorName(tetherCode)).append('"');
        }
        sb.append(",\"ap_state\":").append(apState)
                .append(",\"detail\":\"").append(escapeJson(safeDetail)).append("\"}");
        return new Response(false, sb.toString(), safeDetail);
    }

    private static String sanitizeDetail(String detail, String secret) {
        String text = detail == null ? "Unknown bridge failure" : detail;
        if (secret != null && !secret.isEmpty() && text.contains(secret)) {
            text = text.replace(secret, "<redacted>");
        }
        return text;
    }

    private static String escapeJson(String input) {
        StringBuilder out = new StringBuilder(input.length() + 8);
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            switch (c) {
                case '"': out.append("\\\""); break;
                case '\\': out.append("\\\\"); break;
                case '\n': out.append("\\n"); break;
                case '\r': out.append("\\r"); break;
                case '\t': out.append("\\t"); break;
                default:
                    if (c < 0x20) {
                        out.append(' ');
                    } else {
                        out.append(c);
                    }
                    break;
            }
        }
        return out.toString();
    }

    private static boolean hasMethod(Class<?> type, String name, Class<?>... params) {
        try {
            type.getMethod(name, params);
            return true;
        } catch (NoSuchMethodException missing) {
            return false;
        }
    }

    private static boolean hasConstructor(Class<?> type, Class<?>... params) {
        try {
            type.getConstructor(params);
            return true;
        } catch (NoSuchMethodException missing) {
            return false;
        }
    }

    private static boolean hasField(Class<?> type, String name) {
        try {
            type.getField(name);
            return true;
        } catch (NoSuchFieldException missing) {
            return false;
        }
    }

    /**
     * Maps Android {@code TetheringManager.TETHER_ERROR_*} codes to stable symbolic names.
     * 中文：将 Android {@code TETHER_ERROR_*} 错误码映射为可读常量名。
     */
    public static String tetherErrorName(int code) {
        switch (code) {
            case 0: return "TETHER_ERROR_NO_ERROR";
            case 1: return "TETHER_ERROR_UNKNOWN_IFACE";
            case 2: return "TETHER_ERROR_SERVICE_UNAVAIL";
            case 3: return "TETHER_ERROR_UNSUPPORTED";
            case 4: return "TETHER_ERROR_UNAVAIL_IFACE";
            case 5: return "TETHER_ERROR_INTERNAL_ERROR";
            case 6: return "TETHER_ERROR_TETHER_IFACE_ERROR";
            case 7: return "TETHER_ERROR_UNTETHER_IFACE_ERROR";
            case 8: return "TETHER_ERROR_ENABLE_FORWARDING_ERROR";
            case 9: return "TETHER_ERROR_DISABLE_FORWARDING_ERROR";
            case 10: return "TETHER_ERROR_IFACE_CFG_ERROR";
            case 11: return "TETHER_ERROR_PROVISIONING_FAILED";
            case 12: return "TETHER_ERROR_DHCPSERVER_ERROR";
            case 13: return "TETHER_ERROR_ENTITLEMENT_UNKNOWN";
            case 14: return "TETHER_ERROR_NO_CHANGE_TETHERING_PERMISSION";
            case 15: return "TETHER_ERROR_NO_ACCESS_TETHERING_PERMISSION_SET";
            default: return "TETHER_ERROR_" + code;
        }
    }
}
