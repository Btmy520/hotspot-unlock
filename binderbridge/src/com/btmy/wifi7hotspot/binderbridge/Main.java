package com.btmy.wifi7hotspot.binderbridge;

import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Minimal zero-business-logic Java Binder transport bridge.
 * Receives typed JSON commands from {@code wifi7core} and invokes Android hidden Binder APIs.
 * 中文：极简零业务逻辑 Java Binder 传输桥，接收 {@code wifi7core} 的类型化 JSON 命令并调用 Android 隐藏 Binder API。
 */
public class Main {

    private static final String PACKAGE_SHELL = "com.android.shell";
    // AOSP SoftApConfiguration band flags; this bridge only transports them.
    private static final int BAND_2GHZ = 1;
    private static final int BAND_5GHZ = 2;
    private static final int BAND_6GHZ = 4;
    private static final int TETHERING_WIFI = 0;
    private static final int CONNECTIVITY_SCOPE_GLOBAL = 1;

    /**
     * Entry point invoked via {@code app_process}; parses one JSON command in {@code args[0]} and dispatches it.
     * 中文：{@code app_process} 主入口，解析 {@code args[0]} 中的单条 JSON 命令并路由到对应桥接处理器。
     */
    public static void main(String[] args) {
        if (args.length == 0) {
            System.err.println("[ERROR] No JSON payload provided");
            System.exit(1);
            return;
        }

        final JSONObject json;
        try {
            JSONTokener tokens = new JSONTokener(args[0]);
            Object value = tokens.nextValue();
            if (!(value instanceof JSONObject) || tokens.nextClean() != 0) {
                throw new IllegalArgumentException();
            }
            json = (JSONObject) value;
        } catch (Throwable invalid) {
            // Parse diagnostics can contain the original payload, including private configuration.
            System.err.println("[ERROR] Invalid JSON payload");
            System.exit(1);
            return;
        }
        String op = json.optString("op", "");
        if ("config_transaction".equalsIgnoreCase(op)) {
            Map<String, Object> request = new HashMap<>();
            Iterator<?> keys = json.keys();
            while (keys.hasNext()) {
                String key = (String) keys.next();
                Object value = json.opt(key);
                request.put(key, value == JSONObject.NULL ? null : value);
            }
            System.out.println(TransactionBridge.execute(request, android.os.Process.myUid(), () ->
                    new TransactionBackend(new TransactionStorage(new CheckpointAndroidFiles()),
                            new TransactionConfiguration(Main::getWifiService,
                                    Class.forName("android.net.wifi.SoftApConfiguration"),
                                    Class.forName("android.os.Parcel"),
                                    Class.forName("android.os.Parcelable$Creator")),
                            android.os.Build.FINGERPRINT, CheckpointAndroidFiles.bootId())).toJson());
            return;
        }
        if ("mlo_checkpoint".equalsIgnoreCase(op)) {
            Map<String, Object> request = new HashMap<>();
            Iterator<?> keys = json.keys();
            while (keys.hasNext()) {
                String key = (String) keys.next();
                Object value = json.opt(key);
                request.put(key, value == JSONObject.NULL ? null : value);
            }
            System.out.println(CheckpointBridge.execute(request, android.os.Process.myUid(), () ->
                    new CheckpointBackend(new CheckpointStorage(new CheckpointAndroidFiles()),
                            new CheckpointParcel(Main::getWifiService,
                                    Class.forName("android.net.wifi.SoftApConfiguration"),
                                    Class.forName("android.os.Parcel"),
                                    Class.forName("android.os.Parcelable$Creator")),
                            android.os.Build.FINGERPRINT, CheckpointAndroidFiles.bootId())).toJson());
            return;
        }
        if ("mlo_hal_status".equalsIgnoreCase(op)) {
            // Strict Root-only metadata request; failures never reach legacy raw-error logging.
            Map<String, Object> request = new HashMap<>();
            Iterator<?> keys = json.keys();
            while (keys.hasNext()) {
                String key = (String) keys.next();
                Object value = json.opt(key);
                request.put(key, value == JSONObject.NULL ? null : value);
            }
            System.out.println(MloHalBridge.execute(request, android.os.Process.myUid(),
                    MloHalReflectionBackend::new).toJson());
            return;
        }
        if ("idle_timeout_status".equalsIgnoreCase(op) || "idle_timeout_set".equalsIgnoreCase(op)) {
            // This branch owns its error envelope and never reaches the legacy stack-trace handler.
            Map<String, Object> request = new HashMap<>();
            Iterator<?> keys = json.keys();
            while (keys.hasNext()) {
                String key = (String) keys.next();
                Object value = json.opt(key);
                request.put(key, value == JSONObject.NULL ? null : value);
            }
            String operation = "idle_timeout_set".equalsIgnoreCase(op) ? "set" : "status";
            IdleTimeoutBridge.Response response = IdleTimeoutBridge.execute(operation, request,
                    android.os.Process.myUid(), () -> new IdleTimeoutReflectionBackend(getWifiService(),
                            Class.forName("android.net.wifi.SoftApConfiguration")));
            System.out.println(response.toJson());
            return;
        }

        try {
            if ("apply".equalsIgnoreCase(op)) {
                handleApply(json);
                System.out.println("[OK] Hotspot configuration accepted; tethering start requested");
            } else if ("channels".equalsIgnoreCase(op)) {
                handleChannels(json.getInt("scanner_band"));
            } else if ("stop".equalsIgnoreCase(op)) {
                handleStop(false);
                System.out.println("[OK] Hotspot stopped");
            } else {
                System.err.println("[ERROR] Unknown operation: " + op);
                System.exit(1);
            }
        } catch (Throwable t) {
            System.err.println("[ERROR] Binder bridge failure: " + t.getMessage());
            t.printStackTrace(System.err);
            System.exit(1);
        }
    }

    private static Object getWifiService() throws Exception {
        Class<?> smClass = Class.forName("android.os.ServiceManager");
        Object binder = smClass.getMethod("getService", String.class).invoke(null, "wifi");
        if (binder == null) {
            throw new IllegalStateException("System service 'wifi' is unavailable");
        }
        Class<?> stubClass = Class.forName("android.net.wifi.IWifiManager$Stub");
        Object proxy = stubClass.getMethod("asInterface", Class.forName("android.os.IBinder")).invoke(null, binder);
        if (proxy == null) {
            throw new IllegalStateException("IWifiManager.Stub.asInterface returned null");
        }
        return proxy;
    }

    private static Object getTetheringService() throws Exception {
        Class<?> smClass = Class.forName("android.os.ServiceManager");
        Object binder = smClass.getMethod("getService", String.class).invoke(null, "tethering");
        if (binder == null) {
            throw new IllegalStateException("System service 'tethering' is unavailable");
        }
        Class<?> stubClass = Class.forName("android.net.ITetheringConnector$Stub");
        Object proxy = stubClass.getMethod("asInterface", Class.forName("android.os.IBinder")).invoke(null, binder);
        if (proxy == null) {
            throw new IllegalStateException("ITetheringConnector.Stub.asInterface returned null");
        }
        return proxy;
    }

    private static void handleChannels(int scannerBand) throws Exception {
        // The system-server shell command supplies its own attribution (UID 1000).
        // Binder requires attribution belonging to the actual shell/root caller.
        Class<?> attributionBuilder = Class.forName("android.content.AttributionSource$Builder");
        Object builder = attributionBuilder.getConstructor(int.class).newInstance(android.os.Process.myUid());
        attributionBuilder.getMethod("setPackageName", String.class).invoke(builder, PACKAGE_SHELL);
        android.os.Bundle extras = new android.os.Bundle();
        extras.putParcelable("EXTRA_PARAM_KEY_ATTRIBUTION_SOURCE",
                (android.os.Parcelable) attributionBuilder.getMethod("build").invoke(builder));
        Object service = getWifiService();
        final int operationModeSap = 2;
        Object result;
        try {
            result = service.getClass().getMethod("getUsableChannels", int.class, int.class,
                    int.class, String.class, android.os.Bundle.class)
                    .invoke(service, scannerBand, operationModeSap, 0, PACKAGE_SHELL, extras);
        } catch (NoSuchMethodException unavailable) {
            System.out.println("{\"unsupported\":true}");
            return;
        } catch (InvocationTargetException failure) {
            if (!(failure.getCause() instanceof UnsupportedOperationException)) throw failure;
            System.out.println("{\"unsupported\":true}");
            return;
        }
        JSONArray frequencies = new JSONArray();
        for (Object channel : (java.util.List<?>) result) {
            frequencies.put(channel.getClass().getMethod("getFrequencyMhz").invoke(channel));
        }
        System.out.println(frequencies.toString());
    }

    private static void handleStop(boolean ignoreStopError) throws Exception {
        Object iTether = getTetheringService();
        Class<?> listenerClass = Class.forName("android.net.IIntResultListener");
        Method stopMethod = iTether.getClass().getMethod(
                "stopTethering", int.class, String.class, String.class, listenerClass);
        IntResultCallback callback = new IntResultCallback(listenerClass);
        stopMethod.invoke(iTether, TETHERING_WIFI, PACKAGE_SHELL, null, callback.proxy);
        int stopCode = callback.await(2500, 0);
        if (!ignoreStopError && stopCode != 0) {
            Object iWifi = getWifiService();
            if (getWifiApState(iWifi) != 11) {
                throw new IllegalStateException(
                        "System rejected stopTethering (code=" + stopCode + ": " + tetherErrorName(stopCode) + ")");
            }
        }
    }

    private static void handleApply(JSONObject json) throws Exception {
        int band = json.optInt("band", 2);
        int bandwidth = json.optInt("bandwidth", 6);
        int channel = json.optInt("channel", 0);
        int security = json.optInt("security", 3);
        boolean wifi7 = json.optBoolean("wifi7", true);
        boolean wifi6 = json.optBoolean("wifi6", true) || wifi7;
        Boolean hiddenSsid = json.has("hidden_ssid") && !json.isNull("hidden_ssid")
                ? Boolean.valueOf(json.getBoolean("hidden_ssid")) : null;
        String explicitPass = json.has("passphrase") && !json.isNull("passphrase") ? json.getString("passphrase") : null;

        if (json.has("bands")) {
            throw new IllegalArgumentException("Multi-band requests have been removed; select one band");
        }
        // Guard the transport too, so an older/direct bridge caller cannot bypass the core.
        if (band == BAND_6GHZ && android.os.Process.myUid() != 0) {
            throw new SecurityException("6 GHz testing requires Root (UID 0)");
        }

        JSONArray allowedJson = json.optJSONArray("allowed_acs_channels");
        int[] allowedChannels = null;
        if (allowedJson != null && allowedJson.length() > 0) {
            allowedChannels = new int[allowedJson.length()];
            for (int i = 0; i < allowedJson.length(); i++) {
                allowedChannels[i] = allowedJson.getInt(i);
            }
        }

        Object iWifi = getWifiService();
        Method getSoftApConfigMethod = iWifi.getClass().getMethod("getSoftApConfiguration");
        Object currentConfig = getSoftApConfigMethod.invoke(iWifi);
        if (currentConfig == null) {
            throw new IllegalStateException("IWifiManager.getSoftApConfiguration() returned null");
        }

        Class<?> configClass = Class.forName("android.net.wifi.SoftApConfiguration");
        Class<?> builderClass = Class.forName("android.net.wifi.SoftApConfiguration$Builder");
        Constructor<?> builderCtor = builderClass.getConstructor(configClass);
        Object builder = builderCtor.newInstance(currentConfig);

        // 1. Wi-Fi 6 & 7 protocols + SSID visibility (capability-gated so non-11be ROMs can still apply Wi-Fi 5/6)
        invokeBooleanBuilderSetter(builderClass, builder, "setIeee80211axEnabled", wifi6,
                "Device framework does not support 802.11ax SoftAP");
        invokeBooleanBuilderSetter(builderClass, builder, "setIeee80211beEnabled", wifi7,
                "Device framework does not support 802.11be (Wi-Fi 7) SoftAP");
        if (hiddenSsid != null) {
            builderClass.getMethod("setHiddenSsid", boolean.class).invoke(builder, hiddenSsid.booleanValue());
        }

        // 2. Max channel bandwidth
        try {
            builderClass.getMethod("setMaxChannelBandwidth", int.class).invoke(builder, bandwidth);
        } catch (NoSuchMethodException unsupportedBw) {
            throw new UnsupportedOperationException(
                    "Device framework does not support SoftApConfiguration.Builder.setMaxChannelBandwidth",
                    unsupportedBw);
        }

        // 3. Replace inherited ACS restrictions, including when returning to auto.
        // Critical radio setters must fail visibly before committing configuration.
        Method setAllowedChannels = builderClass.getMethod("setAllowedAcsChannels", int.class, int[].class);
        for (int supportedBand : new int[] {BAND_2GHZ, BAND_5GHZ, BAND_6GHZ}) {
            try {
                setAllowedChannels.invoke(builder, supportedBand, new int[0]);
            } catch (InvocationTargetException ignoredOtherBand) {
                if (supportedBand == band) {
                    throw ignoredOtherBand;
                }
            }
        }
        if (allowedChannels != null) {
            builderClass.getMethod("setBand", int.class).invoke(builder, band);
            setAllowedChannels.invoke(builder, band, allowedChannels);
        } else if (channel > 0) {
            builderClass.getMethod("setChannel", int.class, int.class).invoke(builder, channel, band);
        } else {
            builderClass.getMethod("setBand", int.class).invoke(builder, band);
        }

        // 4. Passphrase & Security
        if (security == 0) {
            builderClass.getMethod("setPassphrase", String.class, int.class).invoke(builder, null, security);
        } else {
            String pass = explicitPass;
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
            builderClass.getMethod("setPassphrase", String.class, int.class).invoke(builder, pass, security);
        }

        // 5. Commit configuration
        Object newConfig = builderClass.getMethod("build").invoke(builder);
        Method setSoftApConfigMethod = iWifi.getClass().getMethod("setSoftApConfiguration", configClass, String.class);
        if (!Boolean.TRUE.equals(setSoftApConfigMethod.invoke(iWifi, newConfig, PACKAGE_SHELL))) {
            throw new IllegalStateException("System rejected SoftApConfiguration");
        }

        // 6. Stop existing hotspot only when active, and wait for WIFI_AP_STATE_DISABLED (11)
        int initialApState = getWifiApState(iWifi);
        if (initialApState != 11) {
            handleStop(true);
            for (int i = 0; i < 20; i++) {
                Thread.sleep(150);
                if (getWifiApState(iWifi) == 11) {
                    break;
                }
            }
            Thread.sleep(200);
        }

        // 7. Start tethering via TetheringRequest.Builder (preserving Android 15/16 parcel defaults)
        // with progressive fallbacks for OEM/Android 16 TETHER_ERROR_INTERNAL_ERROR (code=5).
        Object iTether = getTetheringService();
        Class<?> parcelClass = Class.forName("android.net.TetheringRequestParcel");
        int resultCode = invokeStartTethering(iTether, parcelClass, newConfig, true);
        if (resultCode != 0) {
            int fallbackNullCfg = invokeStartTethering(iTether, parcelClass, null, true);
            if (fallbackNullCfg != 0) {
                int fallbackNoExempt = invokeStartTethering(iTether, parcelClass, null, false);
                if (fallbackNoExempt != 0) {
                    int finalApState = getWifiApState(iWifi);
                    throw new IllegalStateException(
                            "System rejected startTethering (code=" + resultCode + ": " + tetherErrorName(resultCode)
                                    + "; nullCfg=" + fallbackNullCfg + ": " + tetherErrorName(fallbackNullCfg)
                                    + "; noExempt=" + fallbackNoExempt + ": " + tetherErrorName(fallbackNoExempt)
                                    + "; apState=" + finalApState + ")");
                }
            }
        }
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

    private static int getWifiApState(Object iWifi) {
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

    private static Object buildTetheringRequestParcel(
            Class<?> parcelClass,
            Object softApConfig,
            boolean exemptFromEntitlementCheck) throws Exception {
        try {
            Class<?> builderClass = Class.forName("android.net.TetheringManager$TetheringRequest$Builder");
            Object builder = builderClass.getConstructor(int.class).newInstance(TETHERING_WIFI);
            try {
                builderClass.getMethod("setConnectivityScope", int.class).invoke(builder, CONNECTIVITY_SCOPE_GLOBAL);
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
            if (softApConfig != null) {
                try {
                    Class<?> softApCfgClass = Class.forName("android.net.wifi.SoftApConfiguration");
                    builderClass.getMethod("setSoftApConfiguration", softApCfgClass).invoke(builder, softApConfig);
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

    private static int invokeStartTethering(
            Object iTether,
            Class<?> parcelClass,
            Object softApConfig,
            boolean exemptFromEntitlementCheck) throws Exception {
        Object parcel = buildTetheringRequestParcel(parcelClass, softApConfig, exemptFromEntitlementCheck);
        Class<?> listenerClass = Class.forName("android.net.IIntResultListener");
        Method startMethod = iTether.getClass().getMethod(
                "startTethering", parcelClass, String.class, String.class, listenerClass);
        IntResultCallback callback = new IntResultCallback(listenerClass);
        startMethod.invoke(iTether, parcel, PACKAGE_SHELL, null, callback.proxy);
        return callback.await(3500, 0);
    }

    private static final class IntResultCallback {
        private final CountDownLatch latch = new CountDownLatch(1);
        private volatile int resultCode = 0;
        final Object proxy;

        IntResultCallback(Class<?> listenerClass) {
            final Binder callbackBinder = new Binder() {
                @Override
                protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
                    if (code == FIRST_CALL_TRANSACTION) {
                        data.enforceInterface("android.net.IIntResultListener");
                        resultCode = data.readInt();
                        latch.countDown();
                        return true;
                    }
                    return super.onTransact(code, data, reply, flags);
                }
            };
            this.proxy = Proxy.newProxyInstance(
                    listenerClass.getClassLoader(),
                    new Class<?>[] { listenerClass },
                    (instance, method, methodArgs) -> {
                        String name = method.getName();
                        if ("asBinder".equals(name)) {
                            return callbackBinder;
                        }
                        if ("onResult".equals(name) && methodArgs != null && methodArgs.length > 0
                                && methodArgs[0] instanceof Integer) {
                            resultCode = (Integer) methodArgs[0];
                            latch.countDown();
                        }
                        return null;
                    });
        }

        int await(long timeoutMs, int timeoutDefault) throws InterruptedException {
            return latch.await(timeoutMs, TimeUnit.MILLISECONDS) ? resultCode : timeoutDefault;
        }
    }

    private static String tetherErrorName(int code) {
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
