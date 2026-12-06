package com.dzk678.itemlimiter.mixin;

import com.dzk678.itemlimiter.tracking.LimitManager;
import net.minecraft.core.HolderLookup;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.ShapedRecipe;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Recipe-level block: any server-side machine that assembles a shaped crafting recipe (vanilla Crafter, Create
 * Mechanical Crafter - its recipe extends ShapedRecipe - and most modded autocrafters) gets an empty result once the
 * world limit would be exceeded. See {@link LimitManager#guardAssembledResult}.
 * <p>
 * One mixin per recipe class on purpose: {@code assemble} has a different intermediary name in ShapedRecipe
 * ({@code method_17727}) and ShapelessRecipe ({@code method_17729}), so a single mixin targeting both cannot be
 * remapped for Fabric.
 */
@Mixin(ShapedRecipe.class)
public abstract class ShapedRecipeMixin {
    @Inject(method = "assemble(Lnet/minecraft/world/item/crafting/CraftingInput;Lnet/minecraft/core/HolderLookup$Provider;)Lnet/minecraft/world/item/ItemStack;",
            at = @At("RETURN"), cancellable = true)
    private void itemlimiter$blockAtLimit(CraftingInput input, HolderLookup.Provider registries, CallbackInfoReturnable<ItemStack> cir) {
        ItemStack guarded = LimitManager.guardAssembledResult(cir.getReturnValue());
        if (guarded != cir.getReturnValue()) cir.setReturnValue(guarded);
    }
}
