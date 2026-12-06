package com.dzk678.itemlimiter.mixin;

import com.dzk678.itemlimiter.config.LimiterConfig;
import com.dzk678.itemlimiter.tracking.LimitManager;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.HolderLookup;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.RecipeInput;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Crafting table + 2x2 inventory grid (shared static method). Covers custom {@code CraftingRecipe} classes that the
 * shaped/shapeless guard does not, and stamps a fresh tracking UUID on the preview so whatever the player takes
 * (click, shift-click, number keys) carries it; {@code ResultSlotMixin} registers it on take.
 */
@Mixin(CraftingMenu.class)
public abstract class CraftingMenuMixin {
    @WrapOperation(method = "slotChangedCraftingGrid",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/item/crafting/CraftingRecipe;assemble(Lnet/minecraft/world/item/crafting/RecipeInput;Lnet/minecraft/core/HolderLookup$Provider;)Lnet/minecraft/world/item/ItemStack;"))
    private static ItemStack itemlimiter$guardPreview(CraftingRecipe recipe, RecipeInput input, HolderLookup.Provider registries,
                                                      Operation<ItemStack> original) {
        ItemStack result = original.call(recipe, input, registries);
        if (result.isEmpty() || !LimiterConfig.isLimited(result.getItem()) || LimitManager.server() == null) return result;
        if (LimitManager.wouldExceed(result.getItem(), result.getCount())) return ItemStack.EMPTY;
        LimitManager.stampPreview(result);
        return result;
    }
}
