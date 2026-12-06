package com.dzk678.itemlimiter.advancement;

import com.dzk678.itemlimiter.ItemLimiter;
import net.minecraft.resources.ResourceLocation;

/** The trigger instance is created here; each loader registers it into {@code minecraft:trigger_type}. */
public final class ModTriggers {
    public static final ResourceLocation OBTAINED_LIMITED_ITEM_ID = ItemLimiter.id("obtained_limited_item");
    public static final ObtainedLimitedItemTrigger OBTAINED_LIMITED_ITEM = new ObtainedLimitedItemTrigger();

    private ModTriggers() {}
}
