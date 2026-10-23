package com.btmy.wifi7hotspot.binderbridge;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;

/** Reflection transport shared by Android and host fixture tests of the actual handler. */
public final class IdleTimeoutReflectionBackend implements IdleTimeoutBridge.Backend {
    private final Object service;
    private final Class<?> configurationClass;
    private static final String PACKAGE_SHELL = "com.android.shell";

    public IdleTimeoutReflectionBackend(Object service, Class<?> configurationClass)
            throws IdleTimeoutBridge.ServiceUnavailableException {
        if (service == null) throw new IdleTimeoutBridge.ServiceUnavailableException();
        this.service = service;
        this.configurationClass = configurationClass;
    }

    @Override public IdleTimeoutBridge.Snapshot read() throws Exception {
        Object config = service.getClass().getMethod("getSoftApConfiguration").invoke(service);
        if (config == null || !configurationClass.isInstance(config)) {
            throw new IdleTimeoutBridge.InvalidResponseException();
        }
        Object enabled = configurationClass.getMethod("isAutoShutdownEnabled").invoke(config);
        Object timeout = configurationClass.getMethod("getShutdownTimeoutMillis").invoke(config);
        if (!(enabled instanceof Boolean) || !(timeout instanceof Long)) {
            throw new IdleTimeoutBridge.InvalidResponseException();
        }
        return new IdleTimeoutBridge.Snapshot(config, (Boolean) enabled, (Long) timeout);
    }

    @Override public Object prepare(IdleTimeoutBridge.Snapshot current, boolean enabled) throws Exception {
        // Resolve the setter, its return type and builder APIs before any mutating invocation.
        Method write = service.getClass().getMethod("setSoftApConfiguration", configurationClass, String.class);
        if (write.getReturnType() != boolean.class && write.getReturnType() != Boolean.class) {
            throw new UnsupportedOperationException();
        }
        Class<?> builderClass = Class.forName(configurationClass.getName() + "$Builder");
        Constructor<?> copy = builderClass.getConstructor(configurationClass);
        Method setEnabled = builderClass.getMethod("setAutoShutdownEnabled", boolean.class);
        Method build = builderClass.getMethod("build");
        Object builder = copy.newInstance(current.configuration);
        setEnabled.invoke(builder, enabled);
        Object changed = build.invoke(builder);
        if (changed == null || !configurationClass.isInstance(changed)) {
            throw new IdleTimeoutBridge.InvalidResponseException();
        }
        return new Prepared(write, changed);
    }

    @Override public Object write(Object prepared) throws Exception {
        Prepared call = (Prepared) prepared;
        return call.method.invoke(service, call.configuration, PACKAGE_SHELL);
    }

    private static final class Prepared {
        final Method method;
        final Object configuration;
        Prepared(Method method, Object configuration) {
            this.method = method;
            this.configuration = configuration;
        }
    }
}
