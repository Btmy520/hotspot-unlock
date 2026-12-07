package com.btmy.wifi7hotspot.binderbridge;

import android.os.Binder;
import android.os.Parcel;
import android.os.RemoteException;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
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

    private static final String PACKAGE_SHELL = SoftApControlBridge.PACKAGE_SHELL;
    private static final int TETHERING_WIFI = SoftApControlBridge.TETHERING_WIFI;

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
            Map<String, Object> request = toMap(json);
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
            Map<String, Object> request = toMap(json);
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
            System.out.println(MloHalBridge.execute(toMap(json), android.os.Process.myUid(),
                    MloHalReflectionBackend::new).toJson());
            return;
        }
        if ("idle_timeout_status".equalsIgnoreCase(op) || "idle_timeout_set".equalsIgnoreCase(op)) {
            // This branch owns its error envelope and never reaches the legacy stack-trace handler.
            String operation = "idle_timeout_set".equalsIgnoreCase(op) ? "set" : "status";
            IdleTimeoutBridge.Response response = IdleTimeoutBridge.execute(operation, toMap(json),
                    android.os.Process.myUid(), () -> new IdleTimeoutReflectionBackend(getWifiService(),
                            Class.forName("android.net.wifi.SoftApConfiguration")));
            System.out.println(response.toJson());
            return;
        }

        AndroidControlEnvironment env = new AndroidControlEnvironment();
        if ("probe_api".equalsIgnoreCase(op)) {
            emitControlResponse(SoftApControlBridge.probeApi(env));
            return;
        }
        if ("apply".equalsIgnoreCase(op)) {
            emitControlResponse(SoftApControlBridge.executeApply(parseApplyRequest(json), env));
            return;
        }
        if ("stop".equalsIgnoreCase(op)) {
            emitControlResponse(SoftApControlBridge.executeStop(env));
            return;
        }

        try {
            if ("channels".equalsIgnoreCase(op)) {
                handleChannels(json.getInt("scanner_band"));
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

    private static Map<String, Object> toMap(JSONObject json) {
        Map<String, Object> request = new HashMap<>();
        Iterator<?> keys = json.keys();
        while (keys.hasNext()) {
            String key = (String) keys.next();
            Object value = json.opt(key);
            request.put(key, value == JSONObject.NULL ? null : value);
        }
        return request;
    }

    private static void emitControlResponse(SoftApControlBridge.Response response) {
        System.out.println(response.json);
        if (!response.ok) {
            System.err.println("[ERROR] " + response.errorDetail);
            System.exit(1);
        }
    }

    private static SoftApControlBridge.ApplyRequest parseApplyRequest(JSONObject json) {
        int band = json.optInt("band", 2);
        int bandwidth = json.optInt("bandwidth", 6);
        int channel = json.optInt("channel", 0);
        int security = json.optInt("security", 3);
        boolean wifi7 = json.optBoolean("wifi7", true);
        boolean wifi6 = json.optBoolean("wifi6", true) || wifi7;
        Boolean hiddenSsid = json.has("hidden_ssid") && !json.isNull("hidden_ssid")
                ? Boolean.valueOf(json.optBoolean("hidden_ssid")) : null;
        String explicitPass = json.has("passphrase") && !json.isNull("passphrase")
                ? json.optString("passphrase", null) : null;
        JSONArray allowedJson = json.optJSONArray("allowed_acs_channels");
        int[] allowedChannels = null;
        if (allowedJson != null && allowedJson.length() > 0) {
            allowedChannels = new int[allowedJson.length()];
            for (int i = 0; i < allowedJson.length(); i++) {
                allowedChannels[i] = allowedJson.optInt(i);
            }
        }
        return new SoftApControlBridge.ApplyRequest(
                band, bandwidth, channel, security, wifi6, wifi7,
                hiddenSsid, allowedChannels, explicitPass, json.has("bands"));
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

    private static final class AndroidControlEnvironment implements SoftApControlBridge.Environment {
        @Override
        public int myUid() {
            return android.os.Process.myUid();
        }

        @Override
        public Object getWifiService() throws Exception {
            return Main.getWifiService();
        }

        @Override
        public Object getTetheringService() throws Exception {
            return Main.getTetheringService();
        }

        @Override
        public Class<?> softApConfigClass() throws ClassNotFoundException {
            return Class.forName("android.net.wifi.SoftApConfiguration");
        }

        @Override
        public Class<?> softApConfigBuilderClass() throws ClassNotFoundException {
            return Class.forName("android.net.wifi.SoftApConfiguration$Builder");
        }

        @Override
        public Class<?> tetheringRequestParcelClass() throws ClassNotFoundException {
            return Class.forName("android.net.TetheringRequestParcel");
        }

        @Override
        public Class<?> tetheringRequestBuilderClass() {
            try {
                return Class.forName("android.net.TetheringManager$TetheringRequest$Builder");
            } catch (ClassNotFoundException missing) {
                return null;
            }
        }

        @Override
        public int invokeStartTethering(Object iTether, Class<?> parcelClass, Object parcel) throws Exception {
            Class<?> listenerClass = Class.forName("android.net.IIntResultListener");
            Method startMethod = iTether.getClass().getMethod(
                    "startTethering", parcelClass, String.class, String.class, listenerClass);
            IntResultCallback callback = new IntResultCallback(listenerClass);
            startMethod.invoke(iTether, parcel, PACKAGE_SHELL, null, callback.proxy);
            return callback.await(3500, 0);
        }

        @Override
        public int invokeStopTethering(Object iTether) throws Exception {
            Class<?> listenerClass = Class.forName("android.net.IIntResultListener");
            Method stopMethod = iTether.getClass().getMethod(
                    "stopTethering", int.class, String.class, String.class, listenerClass);
            IntResultCallback callback = new IntResultCallback(listenerClass);
            stopMethod.invoke(iTether, TETHERING_WIFI, PACKAGE_SHELL, null, callback.proxy);
            return callback.await(2500, 0);
        }

        @Override
        public void sleepMs(long ms) throws InterruptedException {
            Thread.sleep(ms);
        }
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
}
