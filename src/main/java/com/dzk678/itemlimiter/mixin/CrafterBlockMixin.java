package com.dzk678.itemlimiter.mixin;

import com.dzk678.itemlimiter.config.LimiterConfig;
import com.dzk678.itemlimiter.data.TrackedLocation;
import com.dzk678.itemlimiter.tracking.LimitManager;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.RecipeInput;
import net.minecraft.world.level.block.CrafterBlock;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Vanilla Crafter: an empty result makes {@code dispenseFrom} play the "fail" sound and consume nothing.
 * Below the limit, the output is stamped and registered before it is dispensed.
 */
@Mixin(CrafterBlock.class)
public abstract class CrafterBlockMixin {
    @WrapOperation(method = "dispenseFrom",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/item/crafting/CraftingRecipe;assemble(Lnet/minecraft/world/item/crafting/RecipeInput;Lnet/minecraft/core/HolderLookup$Provider;)Lnet/minecraft/world/item/ItemStack;"))
    private ItemStack itemlimiter$guardCrafter(CraftingRecipe recipe, RecipeInput input, HolderLookup.Provider registries,
                                               Operation<ItemStack> original,
                                               @Local(argsOnly = true) ServerLevel level, @Local(argsOnly = true) BlockPos pos) {
        ItemStack result = original.call(recipe, input, registries);
        if (result.isEmpty() || !LimiterConfig.isLimited(result.getItem()) || LimitManager.server() == null) return result;
        boolean allowed = LimitManager.registerCrafted(result, result.getItem(), result.getCount(),
                TrackedLocation.crafted(level, pos, "minecraft:crafter"), null,
                Component.translatable("itemlimiter.crafter.vanilla", pos.getX(), pos.getY(), pos.getZ()));
        return allowed ? result : ItemStack.EMPTY;
    }
}
