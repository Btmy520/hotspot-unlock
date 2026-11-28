package com.btmy.wifi7hotspot.binderbridge;

import java.lang.reflect.Method;
import java.util.Arrays;

/**
 * Complete same-build Parcelable transport; performs no field-by-field reconstruction or configuration writes.
 * 中文：同构建完整 Parcelable 配置传输器，不逐字段重建也不包含任何写配置接口。
 */
public final class CheckpointParcel implements CheckpointBackend.Configuration {
    /**
     * Supplier returning the reflective {@code IWifiManager} service proxy.
     * 中文：提供反射 {@code IWifiManager} 服务代理的工厂接口。
     */
    public interface ServiceFactory {
        /** Returns the Wi-Fi framework service proxy, or {@code null} if unavailable. 中文：获取 Wi-Fi 服务代理。 */
        Object get() throws Exception;
    }
    private final ServiceFactory services;
    private final Class<?> configurationClass;
    private final Class<?> parcelClass;
    private final Class<?> creatorClass;

    /**
     * Constructs a Parcelable configuration reader/validator with injectable Android runtime classes.
     * 中文：构造可注入 Android 平台类型的 Parcelable 配置读取与校验器。
     */
    public CheckpointParcel(ServiceFactory services, Class<?> configurationClass, Class<?> parcelClass,
            Class<?> creatorClass) {
        this.services = services;
        this.configurationClass = configurationClass;
        this.parcelClass = parcelClass;
        this.creatorClass = creatorClass;
    }

    /**
     * Reads {@code SoftApConfiguration} from the Wi-Fi service, marshalls it, and verifies roundtrip equality.
     * 中文：从 Wi-Fi 服务读取 {@code SoftApConfiguration}，序列化为 Parcel 字节并做往返一致性校验。
     */
    @Override public byte[] read() throws Exception {
        Object service = services.get();
        if (service == null) throw new CheckpointBridge.Failure(CheckpointBridge.Status.UNAVAILABLE);
        Object configuration = service.getClass().getMethod("getSoftApConfiguration").invoke(service);
        byte[] bytes = encode(configuration);
        validate(bytes);
        return bytes;
    }

    /**
     * Unmarshalls saved parcel bytes via {@code CREATOR} and verifies full consumption and byte-exact re-encoding.
     * 中文：通过 {@code CREATOR} 反序列化保存的 Parcel 字节，校验无剩余字节且重新编码后逐字节一致。
     */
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
