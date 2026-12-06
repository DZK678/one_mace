package com.dzk678.itemlimiter.compat.create;

import com.dzk678.itemlimiter.config.LimiterConfig;
import com.dzk678.itemlimiter.data.TrackedLocation;
import com.dzk678.itemlimiter.tracking.LimitManager;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Create 6 Mechanical Crafter. {@code tryToApplyRecipe} returns {@code null} for "no valid recipe", in which case the
 * crafters keep their ingredients. We return null when the limit is reached (also when our shaped-recipe guard
 * already turned the result empty), otherwise stamp + register the output.
 * <p>
 * {@code @Pseudo} + string target: Create is not on the compile classpath, and this does nothing without Create.
 */
@Pseudo
@Mixin(targets = "com.simibubi.create.content.kinetics.crafter.RecipeGridHandler", remap = false)
public abstract class RecipeGridHandlerMixin {
    @Inject(method = "tryToApplyRecipe", at = @At("RETURN"), cancellable = true, remap = false, require = 0)
    private static void itemlimiter$guardMechanicalCrafter(Level level, @Coerce Object groupedItems,
                                                           CallbackInfoReturnable<ItemStack> cir) {
        ItemStack result = cir.getReturnValue();
        if (result == null || level.isClientSide || LimitManager.server() == null) return;
        if (result.isEmpty()) {
            cir.setReturnValue(null);
            return;
        }
        if (!LimiterConfig.isLimited(result.getItem())) return;
        boolean allowed = LimitManager.registerCrafted(result, result.getItem(), result.getCount(),
                TrackedLocation.crafted(level, null, "create:mechanical_crafter"), null,
                Component.translatable("itemlimiter.crafter.create"));
        if (!allowed) cir.setReturnValue(null);
    }
}
