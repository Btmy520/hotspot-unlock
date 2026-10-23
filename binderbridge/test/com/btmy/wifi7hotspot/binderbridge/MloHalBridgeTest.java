package com.btmy.wifi7hotspot.binderbridge;

import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Host-only checks exercise the production handler and reflection transport. */
public final class MloHalBridgeTest {
    private static final String PRIVATE = "PRIVATE_REMOTE_CONTENT_MUST_NOT_ESCAPE";
    private static final List<String> responses = new ArrayList<>();
    private static int checks;

    public static void main(String[] args) throws Exception {
        requestsAndRootAreCheckedFirst();
        typedVersionsAndSanitizedErrors();
        reflectionReadsOnlyFixedMetadata();
        reflectionRejectsUnavailableAndWrongServices();
        reflectionRejectsBadParcelsAndRecycles();
        for (String response : responses) {
            check(!response.contains(PRIVATE) && !response.contains("Exception")
                    && !response.contains("descriptor") && !response.contains("ssid"), "privacy allowlist");
            System.out.println(response);
        }
        System.err.println("PASS: " + checks + " Root HAL bridge assertions");
    }

    private static void requestsAndRootAreCheckedFirst() {
        final int[] creates = {0};
        MloHalBridge.BackendFactory untouched = () -> { creates[0]++; throw new AssertionError(PRIVATE); };
        for (Object target : new Object[]{null, true, 1, 1L, "WIFI", " wifi", "hostapd ", "vendor", PRIVATE, new Object()}) {
            String result = execute(request(target), 0, untouched);
            expect(result, "invalid_request", null);
            has(result, "\"target\":null");
        }
        for (Object op : new Object[]{null, false, 1, "MLO_HAL_STATUS", "mlo_hal_status ", PRIVATE}) {
            Map<String, Object> request = request("wifi");
            request.put("op", op);
            expect(execute(request, 0, untouched), "invalid_request", null);
        }
        expect(execute(null, 0, untouched), "invalid_request", null);
        for (String key : new String[]{"op", "target"}) {
            Map<String, Object> request = request("wifi"); request.remove(key);
            expect(execute(request, 0, untouched), "invalid_request", null);
        }
        for (String key : new String[]{"service", "transaction", "uid", "extra"}) {
            Map<String, Object> request = request("hostapd"); request.put(key, PRIVATE);
            String result = execute(request, 0, untouched);
            expect(result, "invalid_request", null);
            has(result, "\"target\":\"hostapd\"");
        }
        for (int uid : new int[]{2000, 1000, 10000, Integer.MAX_VALUE}) {
            for (String target : new String[]{"wifi", "hostapd"}) {
                String result = execute(request(target), uid, untouched);
                expect(result, "root_required", null);
                has(result, "\"executor_uid\":" + uid);
            }
        }
        Map<String, Object> invalidNonRoot = request("wifi"); invalidNonRoot.put("extra", true);
        expect(execute(invalidNonRoot, 2000, untouched), "invalid_request", null);
        check(creates[0] == 0, "invalid requests and non-root never resolve services or create backends");
    }

    private static void typedVersionsAndSanitizedErrors() {
        for (String target : new String[]{"wifi", "hostapd"}) {
            for (int version : new int[]{1, 2, 3, 9, Integer.MAX_VALUE}) {
                final int[] reads = {0};
                String result = execute(request(target), 0, () -> selected -> {
                    reads[0]++; check(selected.key.equals(target), "known target bound to request"); return version;
                });
                expect(result, "observed", version);
                check(reads[0] == 1, "one metadata read without retries");
            }
        }
        for (Object bad : new Object[]{null, true, "1", 1L, 1.0d, (short) 1, 0, -1, Integer.MIN_VALUE}) {
            expect(execute(request("wifi"), 0, () -> target -> bad), "invalid_response", null);
        }
        expect(execute(request("wifi"), 0, () -> null), "service_unavailable", null);
        Object[][] failures = {
            {new SecurityException(PRIVATE), "permission_denied"},
            {new MloHalBridge.ServiceUnavailableException(), "service_unavailable"},
            {new android.os.DeadObjectException(PRIVATE), "service_unavailable"},
            {new MloHalBridge.InvalidResponseException(), "invalid_response"},
            {new ClassCastException(PRIVATE), "invalid_response"},
            {new android.os.BadParcelableException(PRIVATE), "invalid_response"},
            {new android.os.ParcelFormatException(PRIVATE), "invalid_response"},
            {new NoSuchMethodException(PRIVATE), "unsupported"},
            {new ClassNotFoundException(PRIVATE), "unsupported"},
            {new IllegalAccessException(PRIVATE), "unsupported"},
            {new UnsupportedOperationException(PRIVATE), "unsupported"},
            {new LinkageError(PRIVATE), "unsupported"},
            {new Exception(PRIVATE), "remote_error"},
            {new IllegalStateException(PRIVATE), "remote_error"}
        };
        for (Object[] entry : failures) {
            Throwable failure = (Throwable) entry[0];
            expect(execute(request("hostapd"), 0, () -> {
                throw new InvocationTargetException(new InvocationTargetException(failure));
            }), (String) entry[1], null);
            expect(execute(request("wifi"), 0, () -> target -> {
                throw new InvocationTargetException(failure);
            }), (String) entry[1], null);
        }
    }

    private static void reflectionReadsOnlyFixedMetadata() {
        for (String target : new String[]{"wifi", "hostapd"}) {
            FakeBinder binder = reset(target);
            String result = execute(request(target), 0, reflected());
            expect(result, "observed", 1);
            String descriptor = target.equals("wifi") ? "android.hardware.wifi.IWifi"
                    : "android.hardware.wifi.hostapd.IHostapd";
            check(FakeServiceManager.calls == 1 && (descriptor + "/default").equals(FakeServiceManager.service),
                    "only fixed checkService target read");
            check(binder.descriptorCalls == 1 && binder.transactions == 1, "descriptor checked once and one transaction");
            check(binder.transactionCode == 16777215 && binder.flags == 0, "only stable version metadata transaction");
            check(descriptor.equals(binder.interfaceToken), "exact descriptor used as interface token");
            check(FakeParcel.obtains == 2 && FakeParcel.exceptionReads == 1 && FakeParcel.intReads == 1,
                    "one exception header and integer payload read");
            recycled(2);
        }
    }

    private static void reflectionRejectsUnavailableAndWrongServices() {
        reset("wifi"); FakeServiceManager.binder = null;
        expect(execute(request("wifi"), 0, reflected()), "service_unavailable", null);
        check(FakeParcel.obtains == 0, "unavailable service never allocates parcels");
        reset("wifi"); FakeServiceManager.binder = new Object();
        expect(execute(request("wifi"), 0, reflected()), "invalid_response", null);
        for (Object descriptor : new Object[]{null, 1, PRIVATE, "android.hardware.wifi.hostapd.IHostapd"}) {
            FakeBinder binder = reset("wifi"); binder.descriptor = descriptor;
            expect(execute(request("wifi"), 0, reflected()), "invalid_response", null);
            check(binder.transactions == 0 && FakeParcel.obtains == 0, "wrong descriptor prevents transaction");
        }
        reset("wifi"); FakeServiceManager.failure = new SecurityException(PRIVATE);
        expect(execute(request("wifi"), 0, reflected()), "permission_denied", null);
        check(FakeParcel.obtains == 0, "service lookup denial prevents parcel allocation");
        FakeBinder denied = reset("hostapd"); denied.descriptorFailure = new SecurityException(PRIVATE);
        expect(execute(request("hostapd"), 0, reflected()), "permission_denied", null);
        check(denied.transactions == 0, "descriptor denial prevents transaction");
        reset("wifi");
        expect(execute(request("wifi"), 0, () -> new MloHalReflectionBackend(Object.class, FakeBinder.class, FakeParcel.class)),
                "unsupported", null);
        check(FakeServiceManager.calls == 0, "missing checkService does not fall back to getService");
    }

    private static void reflectionRejectsBadParcelsAndRecycles() {
        for (Object handled : new Object[]{false, null, "true", 1}) {
            FakeBinder binder = reset("wifi"); binder.handled = handled;
            expect(execute(request("wifi"), 0, reflected()), handled == Boolean.FALSE ? "unsupported" : "invalid_response", null);
            check(FakeParcel.exceptionReads == 0, "unhandled or malformed transaction result is not decoded");
            recycled(2);
        }
        FakeBinder binder = reset("wifi"); binder.transactFailure = new android.os.DeadObjectException(PRIVATE);
        expect(execute(request("wifi"), 0, reflected()), "service_unavailable", null); recycled(2);
        for (int remaining : new int[]{0, 1, 3, -1}) {
            reset("wifi"); FakeParcel.initialBytes = remaining;
            expect(execute(request("wifi"), 0, reflected()), "invalid_response", null); recycled(2);
            check(FakeParcel.exceptionReads == 0, "truncated exception header not read");
        }
        for (int remaining : new int[]{0, 1, 3, 5, 8, -1}) {
            reset("wifi"); FakeParcel.afterExceptionBytes = remaining;
            expect(execute(request("wifi"), 0, reflected()), "invalid_response", null); recycled(2);
            check(FakeParcel.intReads == 0, "exactly one integer is required before reading version");
        }
        for (Object version : new Object[]{0, -1, null, "1", 1L, 1.0d}) {
            reset("wifi"); FakeParcel.version = version;
            expect(execute(request("wifi"), 0, reflected()), "invalid_response", null); recycled(2);
        }
        reset("wifi"); FakeParcel.afterIntBytes = 4;
        expect(execute(request("wifi"), 0, reflected()), "invalid_response", null); recycled(2);
        reset("wifi"); FakeParcel.exceptionFailure = new SecurityException(PRIVATE);
        expect(execute(request("wifi"), 0, reflected()), "permission_denied", null); recycled(2);
        reset("wifi"); FakeParcel.exceptionFailure = new android.os.BadParcelableException(PRIVATE);
        expect(execute(request("wifi"), 0, reflected()), "invalid_response", null); recycled(2);
        reset("wifi"); FakeParcel.integerFailure = new android.os.ParcelFormatException(PRIVATE);
        expect(execute(request("wifi"), 0, reflected()), "invalid_response", null); recycled(2);
        reset("wifi"); FakeParcel.failObtainAt = 2;
        expect(execute(request("wifi"), 0, reflected()), "remote_error", null); recycled(1);
        reset("wifi"); FakeParcel.nullObtainAt = 2;
        expect(execute(request("wifi"), 0, reflected()), "invalid_response", null); recycled(1);
        reset("wifi"); FakeParcel.failRecycleReply = true;
        expect(execute(request("wifi"), 0, reflected()), "remote_error", null); recycled(2);
    }

    private static MloHalBridge.BackendFactory reflected() {
        return () -> new MloHalReflectionBackend(FakeServiceManager.class, FakeBinder.class, FakeParcel.class);
    }
    private static FakeBinder reset(String target) {
        FakeParcel.obtains = FakeParcel.recycles = FakeParcel.exceptionReads = FakeParcel.intReads = 0;
        FakeParcel.failObtainAt = FakeParcel.nullObtainAt = 0;
        FakeParcel.initialBytes = 8; FakeParcel.afterExceptionBytes = 4; FakeParcel.afterIntBytes = 0;
        FakeParcel.version = 1; FakeParcel.exceptionFailure = FakeParcel.integerFailure = null;
        FakeParcel.failRecycleReply = false;
        FakeServiceManager.calls = 0; FakeServiceManager.service = null; FakeServiceManager.failure = null;
        FakeBinder binder = new FakeBinder();
        binder.descriptor = target.equals("wifi") ? "android.hardware.wifi.IWifi" : "android.hardware.wifi.hostapd.IHostapd";
        FakeServiceManager.binder = binder;
        return binder;
    }
    private static Map<String, Object> request(Object target) {
        Map<String, Object> request = new HashMap<>();
        request.put("op", "mlo_hal_status"); request.put("target", target); return request;
    }
    private static String execute(Map<String, ?> request, int uid, MloHalBridge.BackendFactory factory) {
        String result = MloHalBridge.execute(request, uid, factory).toJson();
        has(result, "\"schema_version\":1"); responses.add(result); return result;
    }
    private static void expect(String result, String status, Integer version) {
        has(result, "\"status\":\"" + status + "\"");
        has(result, "\"interface_version\":" + version);
    }
    private static void recycled(int count) { check(FakeParcel.recycles == count, "all acquired Parcels recycled once"); }
    private static void has(String result, String fragment) { check(result.contains(fragment), "expected field " + fragment); }
    private static void check(boolean condition, String reason) {
        checks++; if (!condition) throw new AssertionError(reason);
    }

    public static final class FakeServiceManager {
        static Object binder; static Exception failure; static int calls; static String service;
        public static Object checkService(String name) throws Exception {
            calls++; service = name; if (failure != null) throw failure; return binder;
        }
    }
    public static final class FakeBinder {
        Object descriptor, handled = true;
        Exception descriptorFailure, transactFailure;
        int descriptorCalls, transactions, transactionCode, flags;
        String interfaceToken;
        public Object getInterfaceDescriptor() throws Exception {
            descriptorCalls++; if (descriptorFailure != null) throw descriptorFailure; return descriptor;
        }
        public Object transact(int code, FakeParcel data, FakeParcel reply, int flags) throws Exception {
            transactions++; transactionCode = code; this.flags = flags; interfaceToken = data.token;
            if (transactFailure != null) throw transactFailure; return handled;
        }
    }
    public static final class FakeParcel {
        static int obtains, recycles, exceptionReads, intReads, failObtainAt, nullObtainAt;
        static int initialBytes, afterExceptionBytes, afterIntBytes;
        static Object version;
        static Exception exceptionFailure, integerFailure;
        static boolean failRecycleReply;
        private int bytes = initialBytes;
        private final int index;
        private boolean recycled;
        String token;
        private FakeParcel(int index) { this.index = index; }
        public static FakeParcel obtain() {
            obtains++;
            if (obtains == failObtainAt) throw new IllegalStateException(PRIVATE);
            return obtains == nullObtainAt ? null : new FakeParcel(obtains);
        }
        public void writeInterfaceToken(String token) { this.token = token; }
        public int dataAvail() { return bytes; }
        public void readException() throws Exception {
            exceptionReads++; if (exceptionFailure != null) throw exceptionFailure; bytes = afterExceptionBytes;
        }
        public Object readInt() throws Exception {
            intReads++; if (integerFailure != null) throw integerFailure; bytes = afterIntBytes; return version;
        }
        public void recycle() {
            check(!recycled, "no double recycle"); recycled = true; recycles++;
            if (index == 2 && failRecycleReply) throw new IllegalStateException(PRIVATE);
        }
    }
}
