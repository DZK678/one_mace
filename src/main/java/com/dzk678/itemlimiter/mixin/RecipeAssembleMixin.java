package com.dzk678.itemlimiter.mixin;

import com.dzk678.itemlimiter.config.LimiterConfig;
import com.dzk678.itemlimiter.tracking.LimitManager;
import net.minecraft.core.HolderLookup;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.item.crafting.ShapelessRecipe;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Recipe-level block: any server-side machine that assembles a shaped/shapeless crafting recipe (vanilla Crafter,
 * Create Mechanical Crafter - its recipe extends ShapedRecipe - and most modded autocrafters) gets an empty result
 * once the world limit is reached.
 * <p>
 * {@code assemble} has no Level parameter and also runs client-side (recipe book, JEI/EMI), so we only act on the
 * logical server thread.
 */
@Mixin({ShapedRecipe.class, ShapelessRecipe.class})
public abstract class RecipeAssembleMixin {
    @Inject(method = "assemble(Lnet/minecraft/world/item/crafting/CraftingInput;Lnet/minecraft/core/HolderLookup$Provider;)Lnet/minecraft/world/item/ItemStack;",
            at = @At("RETURN"), cancellable = true)
    private void itemlimiter$blockAtLimit(CraftingInput input, HolderLookup.Provider registries, CallbackInfoReturnable<ItemStack> cir) {
        ItemStack result = cir.getReturnValue();
        if (result.isEmpty() || !LimiterConfig.isLimited(result.getItem())) return;
        if (!LimitManager.onLogicalServerThread()) return;
        if (!LimitManager.canCreate(result.getItem(), result.getCount())) {
            cir.setReturnValue(ItemStack.EMPTY);
        }
    }
}
