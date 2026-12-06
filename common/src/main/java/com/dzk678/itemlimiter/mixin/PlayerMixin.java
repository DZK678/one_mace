package com.dzk678.itemlimiter.mixin;

import com.dzk678.itemlimiter.tracking.LimitManager;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Player death: items with Curse of Vanishing are deleted instead of dropped, so free their slots (deep). */
@Mixin(Player.class)
public abstract class PlayerMixin {
    @Inject(method = "destroyVanishingCursedItems",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Inventory;removeItemNoUpdate(I)Lnet/minecraft/world/item/ItemStack;"))
    private void itemlimiter$onVanish(CallbackInfo ci, @Local ItemStack stack) {
        if (!((Player) (Object) this).level().isClientSide) {
            LimitManager.onDestroyed(stack, "curse of vanishing");
        }
    }
}
