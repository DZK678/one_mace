package com.dzk678.itemlimiter.advancement;

import com.dzk678.itemlimiter.ItemLimiter;
import net.minecraft.advancements.CriterionTrigger;
import net.minecraft.core.registries.Registries;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class ModTriggers {
    public static final DeferredRegister<CriterionTrigger<?>> TRIGGERS =
            DeferredRegister.create(Registries.TRIGGER_TYPE, ItemLimiter.MOD_ID);

    public static final DeferredHolder<CriterionTrigger<?>, ObtainedLimitedItemTrigger> OBTAINED_LIMITED_ITEM =
            TRIGGERS.register("obtained_limited_item", ObtainedLimitedItemTrigger::new);

    private ModTriggers() {}
}
