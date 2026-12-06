package com.dzk678.itemlimiter;

import com.dzk678.itemlimiter.advancement.ModTriggers;
import com.dzk678.itemlimiter.config.LimiterConfig;
import com.mojang.logging.LogUtils;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import org.slf4j.Logger;

/**
 * Global Item Limiter: world-wide quantity limits for arbitrary items.
 * <p>
 * Event handlers live in {@link com.dzk678.itemlimiter.tracking.TrackingEvents} and
 * {@link com.dzk678.itemlimiter.command.ItemLimitCommand} (auto-subscribed via {@code @EventBusSubscriber}).
 */
@Mod(ItemLimiter.MOD_ID)
public final class ItemLimiter {
    public static final String MOD_ID = "itemlimiter";
    public static final Logger LOGGER = LogUtils.getLogger();

    public ItemLimiter(IEventBus modBus, ModContainer container) {
        ModTriggers.TRIGGERS.register(modBus);
        LimiterConfig.load();
    }

    public static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(MOD_ID, path);
    }
}
