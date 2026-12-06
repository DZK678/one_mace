package com.dzk678.itemlimiter.platform;

import com.dzk678.itemlimiter.ItemLimiter;

import java.util.ServiceLoader;

public final class Services {
    public static final PlatformHelper PLATFORM = load(PlatformHelper.class);

    private Services() {}

    private static <T> T load(Class<T> type) {
        T impl = ServiceLoader.load(type, type.getClassLoader()).findFirst()
                .orElseThrow(() -> new IllegalStateException("No " + type.getName() + " implementation on the classpath"));
        ItemLimiter.LOGGER.debug("[itemlimiter] Loaded {} for {}", impl.getClass().getName(), type.getSimpleName());
        return impl;
    }
}
