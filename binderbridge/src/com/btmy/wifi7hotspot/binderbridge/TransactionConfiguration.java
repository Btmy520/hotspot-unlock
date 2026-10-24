package com.btmy.wifi7hotspot.binderbridge;

import java.lang.reflect.Method;
import java.util.Arrays;

/** Full Parcelable configuration transport; the only mutable field is auto-shutdown enabled. */
public final class TransactionConfiguration implements TransactionBackend.Configuration {
    public interface ServiceFactory { Object get() throws Exception; }
    private static final String PACKAGE_SHELL = "com.android.shell";
    private final ServiceFactory services;
    private final Class<?> configClass;
    private final Class<?> parcelClass;
    private final Class<?> creatorClass;
    private Object service;

    public TransactionConfiguration(ServiceFactory services, Class<?> configClass, Class<?> parcelClass, Class<?> creatorClass) {
        this.services = services; this.configClass = configClass; this.parcelClass = parcelClass; this.creatorClass = creatorClass;
    }
    @Override public TransactionBackend.Snapshot read() throws Exception {
        Object owner = service();
        Object config = owner.getClass().getMethod("getSoftApConfiguration").invoke(owner);
        byte[] bytes = encode(config);
        Object decoded = decode(bytes);
        return new TransactionBackend.Snapshot(bytes, enabled(decoded));
    }
    @Override public TransactionBackend.Snapshot prepare(TransactionBackend.Snapshot original,
            TransactionBridge.AutoShutdown target) throws Exception {
        if (target == null) throw unavailable();
        resolveSetter();
        Object before = decode(original.parcel());
        if (enabled(before) != original.enabled()) throw unavailable();
        boolean requested = target == TransactionBridge.AutoShutdown.KEEP ? original.enabled()
                : target == TransactionBridge.AutoShutdown.ENABLED;
        if (requested == original.enabled()) return new TransactionBackend.Snapshot(original.parcel(), requested);
        Object candidate = withEnabled(before, requested);
        byte[] bytes = encode(candidate);
        Object roundtrip = decode(bytes);
        if (enabled(roundtrip) != requested) throw unavailable();
        // OEM fields must survive both Builder copies; never reconstruct only public fields.
        byte[] reversed = encode(withEnabled(roundtrip, original.enabled()));
        if (!Arrays.equals(reversed, original.parcel())) throw unavailable();
        decode(reversed);
        return new TransactionBackend.Snapshot(bytes, requested);
    }
    @Override public void validate(TransactionBackend.Snapshot saved) throws Exception {
        Object config = decode(saved.parcel());
        if (enabled(config) != saved.enabled()) throw TransactionRecord.invalid();
    }
    @Override public Object prepareWrite(byte[] bytes) throws Exception {
        Method method = resolveSetter();
        return new Prepared(service(), method, decode(bytes));
    }
    @Override public Object write(Object prepared) throws Exception {
        Prepared call = (Prepared) prepared;
        return call.method.invoke(call.service, call.configuration, PACKAGE_SHELL);
    }
    private Object service() throws Exception {
        if (service == null) service = services.get();
        if (service == null) throw unavailable();
        return service;
    }
    private Method resolveSetter() throws Exception {
        Method setter = service().getClass().getMethod("setSoftApConfiguration", configClass, String.class);
        if (setter.getReturnType() != boolean.class && setter.getReturnType() != Boolean.class) throw unavailable();
        return setter;
    }
    private Object withEnabled(Object config, boolean enabled) throws Exception {
        Class<?> builderClass = Class.forName(configClass.getName() + "$Builder");
        Object builder = builderClass.getConstructor(configClass).newInstance(config);
        builderClass.getMethod("setAutoShutdownEnabled", boolean.class).invoke(builder, enabled);
        Object result = builderClass.getMethod("build").invoke(builder);
        if (!configClass.isInstance(result)) throw unavailable();
        return result;
    }
    private boolean enabled(Object config) throws Exception {
        if (!configClass.isInstance(config)) throw TransactionRecord.invalid();
        Object value = configClass.getMethod("isAutoShutdownEnabled").invoke(config);
        if (!(value instanceof Boolean)) throw TransactionRecord.invalid();
        return (Boolean) value;
    }
    private byte[] encode(Object config) throws Exception {
        if (!configClass.isInstance(config)) throw TransactionRecord.invalid();
        Object parcel = obtain();
        try {
            configClass.getMethod("writeToParcel", parcelClass, int.class).invoke(config, parcel, 0);
            Object descriptors = parcelClass.getMethod("hasFileDescriptors").invoke(parcel);
            Object size = parcelClass.getMethod("dataSize").invoke(parcel);
            if (!Boolean.FALSE.equals(descriptors) || !(size instanceof Integer) || (Integer) size < 1
                    || (Integer) size > CheckpointRecord.MAX_PARCEL_BYTES) throw TransactionRecord.invalid();
            Object bytes = parcelClass.getMethod("marshall").invoke(parcel);
            if (!(bytes instanceof byte[]) || ((byte[]) bytes).length != (Integer) size) throw TransactionRecord.invalid();
            return ((byte[]) bytes).clone();
        } finally { parcelClass.getMethod("recycle").invoke(parcel); }
    }
    private Object decode(byte[] bytes) throws Exception {
        if (bytes == null || bytes.length == 0 || bytes.length > CheckpointRecord.MAX_PARCEL_BYTES) throw TransactionRecord.invalid();
        Object parcel = obtain();
        try {
            parcelClass.getMethod("unmarshall", byte[].class, int.class, int.class).invoke(parcel, bytes, 0, bytes.length);
            parcelClass.getMethod("setDataPosition", int.class).invoke(parcel, 0);
            Object creator = configClass.getField("CREATOR").get(null);
            if (!creatorClass.isInstance(creator)) throw TransactionRecord.invalid();
            Object config = creatorClass.getMethod("createFromParcel", parcelClass).invoke(creator, parcel);
            Object remaining = parcelClass.getMethod("dataAvail").invoke(parcel);
            if (!(remaining instanceof Integer) || (Integer) remaining != 0 || !Arrays.equals(bytes, encode(config)))
                throw TransactionRecord.invalid();
            return config;
        } finally { parcelClass.getMethod("recycle").invoke(parcel); }
    }
    private Object obtain() throws Exception {
        Object parcel = parcelClass.getMethod("obtain").invoke(null);
        if (!parcelClass.isInstance(parcel)) throw TransactionRecord.invalid();
        return parcel;
    }
    private static TransactionBridge.Failure unavailable() { return new TransactionBridge.Failure(TransactionBridge.Status.UNAVAILABLE); }
    private static final class Prepared {
        final Object service;
        final Method method;
        final Object configuration;
        Prepared(Object service, Method method, Object configuration) {
            this.service = service; this.method = method; this.configuration = configuration;
        }
    }
}
