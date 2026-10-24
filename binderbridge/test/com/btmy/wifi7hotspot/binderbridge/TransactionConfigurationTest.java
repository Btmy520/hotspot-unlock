package com.btmy.wifi7hotspot.binderbridge;

import java.lang.reflect.InvocationTargetException;
import java.util.Arrays;

/** Tests the actual reflection transport and preservation of fields outside the intended boolean. */
public final class TransactionConfigurationTest {
    private static int assertions;

    public static void main(String[] args) throws Exception {
        roundtripAndReverse();
        malformedParcels();
        unsupportedSetterAndFailures();
        System.err.println("PASS: " + assertions + " transaction Parcel/Builder assertions");
    }
    private static TransactionConfiguration configuration(Object service) {
        return new TransactionConfiguration(() -> service, FakeConfiguration.class, FakeParcel.class, FakeCreator.class);
    }
    private static void roundtripAndReverse() throws Exception {
        FakeParcel.reset();
        FakeService service = new FakeService();
        TransactionConfiguration configuration = configuration(service);
        TransactionBackend.Snapshot original = configuration.read();
        check(!original.enabled() && Arrays.equals(original.parcel(), new byte[]{0, 42, 17}), "complete baseline");
        TransactionBackend.Snapshot candidate = configuration.prepare(original, TransactionBridge.AutoShutdown.ENABLED);
        check(candidate.enabled() && Arrays.equals(candidate.parcel(), new byte[]{1, 42, 17}), "only boolean changed");
        check(service.writes == 0, "prepare never calls setter");
        int reads = service.reads;
        configuration.validate(original);
        configuration.validate(candidate);
        check(service.reads == reads, "saved validation does not read service");
        Object prepared = configuration.prepareWrite(candidate.parcel());
        check(service.writes == 0, "write preparation is side-effect free");
        check(Boolean.TRUE.equals(configuration.write(prepared)), "setter boolean transported");
        check(service.writes == 1 && service.current.enabled, "one actual setter");
        check(service.attribution.equals("com.android.shell"), "fixed caller attribution");
        configuration.write(configuration.prepareWrite(original.parcel()));
        check(service.writes == 2 && !service.current.enabled && service.current.vendor == 42 && service.current.timeout == 17,
                "original fields restored exactly");
        check(FakeParcel.obtains == FakeParcel.recycles, "all normal Parcels recycled");

        FakeParcel.reset(); service = new FakeService(); configuration = configuration(service); original = configuration.read();
        TransactionBackend.Snapshot kept = configuration.prepare(original, TransactionBridge.AutoShutdown.KEEP);
        check(Arrays.equals(kept.parcel(), original.parcel()) && FakeConfiguration.builds == 0, "keep clones bytes without Builder side effects");
        TransactionBackend.Snapshot same = configuration.prepare(original, TransactionBridge.AutoShutdown.DISABLED);
        check(Arrays.equals(same.parcel(), original.parcel()) && FakeConfiguration.builds == 0, "equal explicit value is no-op");
        FakeConfiguration.loseVendor = true;
        try { configuration.prepare(original, TransactionBridge.AutoShutdown.ENABLED); fail("OEM field loss accepted"); }
        catch (TransactionBridge.Failure expected) {
            check(expected.status == TransactionBridge.Status.UNAVAILABLE, "reverse field loss rejects candidate before setter");
        }
        check(service.writes == 0, "lossy Builder never submitted");
        check(FakeParcel.obtains == FakeParcel.recycles, "lossy Builder path recycles Parcels");
        FakeParcel.reset();
    }
    private static void malformedParcels() throws Exception {
        for (String fault : new String[]{"fd", "oversize", "empty", "wrong_size", "trailing", "roundtrip", "creator_null", "obtain_null"}) {
            FakeParcel.reset(); FakeParcel.fault = fault;
            FakeService service = new FakeService();
            try { configuration(service).read(); fail("malformed accepted " + fault); }
            catch (TransactionBridge.Failure expected) {
                check(expected.status == TransactionBridge.Status.INVALID_JOURNAL, "malformed Parcel " + fault);
            }
            check(service.writes == 0, "malformed read no setter");
            check(FakeParcel.recycles == FakeParcel.obtains - ("obtain_null".equals(fault) ? 1 : 0), "failure recycles " + fault);
        }
        FakeParcel.reset();
        TransactionConfiguration configuration = configuration(new FakeService());
        try { configuration.validate(new TransactionBackend.Snapshot(new byte[]{0, 42, 17}, true)); fail("mismatched flag"); }
        catch (TransactionBridge.Failure expected) { check(expected.status == TransactionBridge.Status.INVALID_JOURNAL, "saved flag must match full Parcel"); }
        for (byte[] bytes : new byte[][]{null, new byte[0], new byte[65537]}) {
            try { configuration.prepareWrite(bytes); fail("invalid write payload size"); }
            catch (TransactionBridge.Failure expected) { check(true, "size rejected"); }
        }
        check(FakeParcel.obtains == FakeParcel.recycles, "all size/flag failure Parcels recycled");
    }
    private static void unsupportedSetterAndFailures() throws Exception {
        FakeParcel.reset();
        TransactionConfiguration wrongReturn = configuration(new WrongReturnService());
        TransactionBackend.Snapshot original = wrongReturn.read();
        try { wrongReturn.prepare(original, TransactionBridge.AutoShutdown.KEEP); fail("wrong setter return accepted"); }
        catch (TransactionBridge.Failure expected) {
            check(expected.status == TransactionBridge.Status.UNAVAILABLE, "resolve setter even for keep");
        }
        FakeService service = new FakeService();
        TransactionConfiguration config = configuration(service);
        original = config.read();
        TransactionBackend.Snapshot candidate = config.prepare(original, TransactionBridge.AutoShutdown.ENABLED);
        service.throwAfterWrite = true;
        try { config.write(config.prepareWrite(candidate.parcel())); fail("setter exception lost"); }
        catch (InvocationTargetException expected) { check(service.writes == 1 && service.current.enabled, "IPC exception can follow effect"); }
        check(FakeParcel.obtains == FakeParcel.recycles, "exception path recycles before Binder");
    }
    public interface FakeCreator { Object createFromParcel(FakeParcel parcel); }
    public static final class FakeConfiguration {
        static boolean loseVendor;
        static int builds;
        public static final FakeCreator CREATOR = parcel -> {
            if ("creator_null".equals(FakeParcel.fault)) return null;
            parcel.remaining = "trailing".equals(FakeParcel.fault) ? 1 : 0;
            return new FakeConfiguration(parcel.bytes[0] == 1,
                    "roundtrip".equals(FakeParcel.fault) ? 9 : parcel.bytes[1], parcel.bytes[2]);
        };
        final boolean enabled;
        final int vendor;
        final int timeout;
        FakeConfiguration(boolean enabled, int vendor, int timeout) {
            this.enabled = enabled; this.vendor = vendor; this.timeout = timeout;
        }
        public boolean isAutoShutdownEnabled() { return enabled; }
        public void writeToParcel(FakeParcel parcel, int flags) {
            parcel.bytes = new byte[]{(byte) (enabled ? 1 : 0), (byte) vendor, (byte) timeout};
        }
        public static final class Builder {
            private boolean enabled;
            private final int vendor;
            private final int timeout;
            public Builder(FakeConfiguration source) {
                enabled = source.enabled; vendor = source.vendor; timeout = source.timeout;
            }
            public Builder setAutoShutdownEnabled(boolean value) { enabled = value; return this; }
            public FakeConfiguration build() {
                builds++;
                return new FakeConfiguration(enabled, loseVendor ? vendor + 1 : vendor, timeout);
            }
        }
    }
    public static final class FakeService {
        FakeConfiguration current = new FakeConfiguration(false, 42, 17);
        int reads, writes;
        String attribution;
        boolean throwAfterWrite;
        public FakeConfiguration getSoftApConfiguration() { reads++; return current; }
        public boolean setSoftApConfiguration(FakeConfiguration value, String caller) throws Exception {
            writes++; current = value; attribution = caller;
            if (throwAfterWrite) throw new Exception("PRIVATE Binder exception");
            return true;
        }
    }
    public static final class WrongReturnService {
        public FakeConfiguration getSoftApConfiguration() { return new FakeConfiguration(false, 42, 17); }
        public String setSoftApConfiguration(FakeConfiguration value, String caller) { return "true"; }
    }
    public static final class FakeParcel {
        static String fault;
        static int obtains, recycles;
        byte[] bytes;
        int remaining;
        static void reset() { fault = null; obtains = recycles = 0; FakeConfiguration.loseVendor = false; FakeConfiguration.builds = 0; }
        public static FakeParcel obtain() { obtains++; return "obtain_null".equals(fault) ? null : new FakeParcel(); }
        public void recycle() { recycles++; }
        public boolean hasFileDescriptors() { return "fd".equals(fault); }
        public int dataSize() { return "oversize".equals(fault) ? 65537 : "empty".equals(fault) ? 0 : bytes.length; }
        public byte[] marshall() { return "wrong_size".equals(fault) ? new byte[1] : bytes.clone(); }
        public void unmarshall(byte[] bytes, int offset, int count) { this.bytes = Arrays.copyOfRange(bytes, offset, offset + count); }
        public void setDataPosition(int position) { if (position != 0) fail("bad Parcel position"); }
        public int dataAvail() { return remaining; }
    }
    private static void check(boolean value, String message) { assertions++; if (!value) fail(message); }
    private static void fail(String message) { throw new AssertionError(message); }
}
