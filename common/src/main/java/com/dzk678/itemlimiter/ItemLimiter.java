package com.dzk678.itemlimiter;

import com.dzk678.itemlimiter.config.LimiterConfig;
import com.mojang.logging.LogUtils;
import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;

/**
 * Global Item Limiter: world-wide quantity limits for arbitrary items.
 * <p>
 * Loader-independent entry point. The NeoForge ({@code ItemLimiterNeoForge}) and Fabric ({@code ItemLimiterFabric})
 * entry points call {@link #init()} and forward their loader events to
 * {@link com.dzk678.itemlimiter.tracking.TrackingEvents}; everything loader-specific goes through
 * {@link com.dzk678.itemlimiter.platform.Services#PLATFORM}.
 */
public final class ItemLimiter {
    public static final String MOD_ID = "itemlimiter";
    public static final Logger LOGGER = LogUtils.getLogger();

    private ItemLimiter() {}

    public static void init() {
        LimiterConfig.load();
    }

    public static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(MOD_ID, path);
    }
}
