package com.dzk678.itemlimiter.mixin;

import com.dzk678.itemlimiter.ItemLimiter;
import com.dzk678.itemlimiter.config.LimiterConfig;
import com.dzk678.itemlimiter.data.TrackedLocation;
import com.dzk678.itemlimiter.tracking.LimitManager;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeInput;
import net.minecraft.world.level.block.CrafterBlock;
import net.minecraft.world.level.block.entity.CrafterBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Vanilla Crafter, in two steps so the ledger can never hold an entry for an item that was not produced:
 * <ol>
 *   <li>{@code dispenseFrom} assembles the recipe: only the strict limit check runs here
 *       ({@code active + count > limit} turns the result empty, so the Crafter plays its "fail" sound and keeps its
 *       ingredients) and the result gets a fresh, <em>unregistered</em> tracking UUID;</li>
 *   <li>the UUID is registered when that exact stack reaches {@code dispenseItem}, i.e. once vanilla has committed to
 *       the craft and is about to dispense the item and consume the ingredients.</li>
 * </ol>
 * Nothing is registered while the recipe is only being previewed or assembled.
 */
@Mixin(CrafterBlock.class)
public abstract class CrafterBlockMixin {
    /** The assembled, not yet dispensed result of the running {@code dispenseFrom} (server thread only). */
    @Unique
    @Nullable
    private static ItemStack itemlimiter$pending;

    @WrapOperation(method = "dispenseFrom",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/item/crafting/CraftingRecipe;assemble(Lnet/minecraft/world/item/crafting/RecipeInput;Lnet/minecraft/core/HolderLookup$Provider;)Lnet/minecraft/world/item/ItemStack;"))
    private ItemStack itemlimiter$guardCrafter(CraftingRecipe recipe, RecipeInput input, HolderLookup.Provider registries,
                                               Operation<ItemStack> original) {
        itemlimiter$pending = null;
        ItemStack result = original.call(recipe, input, registries);
        if (result.isEmpty() || !LimiterConfig.isLimited(result.getItem()) || LimitManager.server() == null) return result;
        if (LimitManager.wouldExceed(result.getItem(), result.getCount())) return ItemStack.EMPTY;
        LimitManager.stampPreview(result); // UUID only; registered in itemlimiter$registerOnDispense
        itemlimiter$pending = result;
        return result;
    }

    @Inject(method = "dispenseItem", at = @At("HEAD"))
    private void itemlimiter$registerOnDispense(ServerLevel level, BlockPos pos, CrafterBlockEntity crafter, ItemStack stack,
                                                BlockState state, RecipeHolder<CraftingRecipe> recipe, CallbackInfo ci) {
        if (stack != itemlimiter$pending) return; // recipe remainders (buckets...) are not the crafted result
        itemlimiter$pending = null;
        boolean registered = LimitManager.registerCrafted(stack, stack.getItem(), stack.getCount(),
                TrackedLocation.crafted(level, pos, "minecraft:crafter"), null,
                Component.translatable("itemlimiter.crafter.vanilla", pos.getX(), pos.getY(), pos.getZ()));
        if (!registered) {
            // Cannot happen (same tick, same thread as the check), but never let an unregistered copy out.
            ItemLimiter.LOGGER.warn("[itemlimiter] Crafter at {} lost the race for the last {}; output voided", pos, stack.getItem());
            stack.setCount(0);
        }
    }

    @Inject(method = "dispenseFrom", at = @At("RETURN"))
    private void itemlimiter$clearPending(CallbackInfo ci) {
        itemlimiter$pending = null;
    }
}
