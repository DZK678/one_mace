package com.dzk678.itemlimiter.compat.create;

import com.dzk678.itemlimiter.config.LimiterConfig;
import com.dzk678.itemlimiter.tracking.LimitManager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Create 6 basin processing (mixing, compacting, packing). Refuses the recipe - both the "can it run" test and the
 * actual application - when its item output is a limited item at its limit. Outputs below the limit are stamped
 * when first seen by the failsafe guard / audit.
 */
@Pseudo
@Mixin(targets = "com.simibubi.create.content.processing.basin.BasinRecipe", remap = false)
public abstract class BasinRecipeMixin {
    // Regex selector: the private apply(BasinBlockEntity, Recipe, boolean) overload, matched without naming
    // net.minecraft.world.item.crafting.Recipe, which is "class_1860" at runtime on Fabric (intermediary).
    @Inject(method = "name=/^apply$/ desc=/^\\(Lcom.simibubi.create.content.processing.basin.BasinBlockEntity;L[^;]+;Z\\)Z$/",
            at = @At("HEAD"), cancellable = true, remap = false, require = 0)
    private static void itemlimiter$guardBasin(@Coerce BlockEntity basin, Recipe<?> recipe, boolean test,
                                               CallbackInfoReturnable<Boolean> cir) {
        Level level = basin.getLevel();
        if (level == null || level.isClientSide || LimitManager.server() == null) return;
        ItemStack output = recipe.getResultItem(level.registryAccess());
        if (!output.isEmpty() && LimiterConfig.isLimited(output.getItem())
                && LimitManager.wouldExceed(output.getItem(), Math.max(1, output.getCount()))) {
            cir.setReturnValue(false);
        }
    }
}
