package com.btmy.wifi7hotspot.binderbridge;

import java.lang.reflect.Method;
import java.util.Arrays;

/** Complete same-build Parcelable transport; no field-by-field reconstruction or config setters. */
public final class CheckpointParcel implements CheckpointBackend.Configuration {
    public interface ServiceFactory { Object get() throws Exception; }
    private final ServiceFactory services;
    private final Class<?> configurationClass;
    private final Class<?> parcelClass;
    private final Class<?> creatorClass;

    public CheckpointParcel(ServiceFactory services, Class<?> configurationClass, Class<?> parcelClass,
            Class<?> creatorClass) {
        this.services = services;
        this.configurationClass = configurationClass;
        this.parcelClass = parcelClass;
        this.creatorClass = creatorClass;
    }

    @Override public byte[] read() throws Exception {
        Object service = services.get();
        if (service == null) throw new CheckpointBridge.Failure(CheckpointBridge.Status.UNAVAILABLE);
        Object configuration = service.getClass().getMethod("getSoftApConfiguration").invoke(service);
        byte[] bytes = encode(configuration);
        validate(bytes);
        return bytes;
    }

    @Override public void validate(byte[] bytes) throws Exception {
        if (bytes == null || bytes.length == 0 || bytes.length > CheckpointRecord.MAX_PARCEL_BYTES) throw CheckpointRecord.invalid();
        Object parcel = obtain();
        try {
            parcelClass.getMethod("unmarshall", byte[].class, int.class, int.class).invoke(parcel, bytes, 0, bytes.length);
            parcelClass.getMethod("setDataPosition", int.class).invoke(parcel, 0);
            Object creator = configurationClass.getField("CREATOR").get(null);
            if (!creatorClass.isInstance(creator)) throw CheckpointRecord.invalid();
            Object decoded = creatorClass.getMethod("createFromParcel", parcelClass).invoke(creator, parcel);
            Object remaining = parcelClass.getMethod("dataAvail").invoke(parcel);
            if (!(remaining instanceof Integer) || (Integer) remaining != 0
                    || !Arrays.equals(bytes, encode(decoded))) throw CheckpointRecord.invalid();
        } finally {
            recycle(parcel);
        }
    }

    private byte[] encode(Object configuration) throws Exception {
        if (!configurationClass.isInstance(configuration)) throw CheckpointRecord.invalid();
        Object parcel = obtain();
        try {
            configurationClass.getMethod("writeToParcel", parcelClass, int.class).invoke(configuration, parcel, 0);
            Object descriptors = parcelClass.getMethod("hasFileDescriptors").invoke(parcel);
            Object size = parcelClass.getMethod("dataSize").invoke(parcel);
            if (!Boolean.FALSE.equals(descriptors) || !(size instanceof Integer) || (Integer) size < 1
                    || (Integer) size > CheckpointRecord.MAX_PARCEL_BYTES) throw CheckpointRecord.invalid();
            Object raw = parcelClass.getMethod("marshall").invoke(parcel);
            if (!(raw instanceof byte[]) || ((byte[]) raw).length != (Integer) size) throw CheckpointRecord.invalid();
            return ((byte[]) raw).clone();
        } finally {
            recycle(parcel);
        }
    }

    private Object obtain() throws Exception {
        Object parcel = parcelClass.getMethod("obtain").invoke(null);
        if (!parcelClass.isInstance(parcel)) throw CheckpointRecord.invalid();
        return parcel;
    }

    private void recycle(Object parcel) throws Exception {
        Method recycle = parcelClass.getMethod("recycle");
        recycle.invoke(parcel);
    }
}
