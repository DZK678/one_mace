package com.dzk678.itemlimiter.mixin;

import com.dzk678.itemlimiter.config.LimiterConfig;
import com.dzk678.itemlimiter.tracking.LimitManager;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Tool/armor breakage: free the slot just before the broken item is shrunk away (components still readable). */
@Mixin(ItemStack.class)
public abstract class ItemStackMixin {
    /**
     * Vanilla's signature takes a {@code ServerPlayer}; NeoForge patches it to {@code LivingEntity}. Both selectors are
     * listed (exactly one exists per loader) and the handler takes no arguments, so it fits either.
     */
    @Inject(method = {
            "hurtAndBreak(ILnet/minecraft/server/level/ServerLevel;Lnet/minecraft/server/level/ServerPlayer;Ljava/util/function/Consumer;)V",
            "hurtAndBreak(ILnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/entity/LivingEntity;Ljava/util/function/Consumer;)V"
    }, at = @At(value = "INVOKE", target = "Lnet/minecraft/world/item/ItemStack;shrink(I)V"))
    private void itemlimiter$onBreak(CallbackInfo ci) {
        ItemStack self = (ItemStack) (Object) this;
        if (LimiterConfig.isLimited(self.getItem())) {
            LimitManager.onDestroyed(self.copyWithCount(1), "breakage");
        }
    }
}
