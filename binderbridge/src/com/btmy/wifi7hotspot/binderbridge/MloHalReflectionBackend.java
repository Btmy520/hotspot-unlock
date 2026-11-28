package com.btmy.wifi7hotspot.binderbridge;

import java.lang.reflect.Method;

/**
 * Reflection backend reading only stable AIDL {@code getInterfaceVersion} metadata without starting lazy HALs.
 * 中文：仅通过反射读取稳定 AIDL 接口版本号的后端实现，且绝不唤醒懒加载 HAL 服务。
 */
public final class MloHalReflectionBackend implements MloHalBridge.Backend {
    private static final int GET_INTERFACE_VERSION = 16777215;
    private final Class<?> serviceManagerClass;
    private final Class<?> binderClass;
    private final Class<?> parcelClass;

    /**
     * Constructs a production backend resolving Android {@code ServiceManager}, {@code IBinder}, and {@code Parcel}.
     * 中文：构造生产环境后端，动态解析 Android {@code ServiceManager}、{@code IBinder} 与 {@code Parcel} 类型。
     */
    public MloHalReflectionBackend() throws ClassNotFoundException {
        this(Class.forName("android.os.ServiceManager"), Class.forName("android.os.IBinder"),
                Class.forName("android.os.Parcel"));
    }

    MloHalReflectionBackend(Class<?> serviceManagerClass, Class<?> binderClass, Class<?> parcelClass) {
        this.serviceManagerClass = serviceManagerClass;
        this.binderClass = binderClass;
        this.parcelClass = parcelClass;
    }

    /**
     * Queries the target HAL via {@code checkService} and invokes {@code INTERFACE_TRANSACTION} version lookup.
     * 中文：通过非唤醒的 {@code checkService} 获取目标 HAL 并执行 AIDL 版本事务查询。
     */
    @Override public Object readVersion(MloHalBridge.Target target) throws Exception {
        // checkService does not wait for or start a lazy HAL. Never use getService/waitForService here.
        Object binder = serviceManagerClass.getMethod("checkService", String.class).invoke(null, target.service);
        if (binder == null) throw new MloHalBridge.ServiceUnavailableException();
        if (!binderClass.isInstance(binder)) throw new MloHalBridge.InvalidResponseException();
        Object descriptor = binderClass.getMethod("getInterfaceDescriptor").invoke(binder);
        if (!target.descriptor.equals(descriptor)) throw new MloHalBridge.InvalidResponseException();

        Method obtain = parcelClass.getMethod("obtain");
        Method recycle = parcelClass.getMethod("recycle");
        Method token = parcelClass.getMethod("writeInterfaceToken", String.class);
        Method transact = binderClass.getMethod("transact", int.class, parcelClass, parcelClass, int.class);
        Method readException = parcelClass.getMethod("readException");
        Method available = parcelClass.getMethod("dataAvail");
        Method readInt = parcelClass.getMethod("readInt");
        Object data = null;
        Object reply = null;
        try {
            data = obtain.invoke(null);
            if (!parcelClass.isInstance(data)) throw new MloHalBridge.InvalidResponseException();
            reply = obtain.invoke(null);
            if (!parcelClass.isInstance(reply)) throw new MloHalBridge.InvalidResponseException();
            token.invoke(data, target.descriptor);
            Object handled = transact.invoke(binder, GET_INTERFACE_VERSION, data, reply, 0);
            if (Boolean.FALSE.equals(handled)) throw new UnsupportedOperationException();
            if (!Boolean.TRUE.equals(handled)) throw new MloHalBridge.InvalidResponseException();
            if (byteCount(available, reply) < 4) throw new MloHalBridge.InvalidResponseException();
            readException.invoke(reply);
            if (byteCount(available, reply) != 4) throw new MloHalBridge.InvalidResponseException();
            Object version = readInt.invoke(reply);
            if (!(version instanceof Integer) || (Integer) version <= 0 || byteCount(available, reply) != 0) {
                throw new MloHalBridge.InvalidResponseException();
            }
            return version;
        } finally {
            // A failed second allocation/transaction/read still releases every acquired Parcel.
            try {
                if (parcelClass.isInstance(reply)) recycle.invoke(reply);
            } finally {
                if (parcelClass.isInstance(data)) recycle.invoke(data);
            }
        }
    }

    private static int byteCount(Method available, Object parcel) throws Exception {
        Object value = available.invoke(parcel);
        if (!(value instanceof Integer) || (Integer) value < 0) throw new MloHalBridge.InvalidResponseException();
        return (Integer) value;
    }
}
