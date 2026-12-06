package com.dzk678.itemlimiter.mixin;

import com.dzk678.itemlimiter.tracking.LimitManager;
import net.minecraft.network.protocol.game.ServerboundSetCreativeModeSlotPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Creative inventory: the client deletes items (trash slot, "destroy all", picking an item up and closing the screen)
 * by sending a {@code SetCreativeModeSlot} packet with an empty or different stack. Free whatever tracked UUIDs the
 * overwritten slot held, deep, before vanilla replaces it, then re-check the player (re-claims moved items).
 */
@Mixin(ServerGamePacketListenerImpl.class)
public abstract class ServerGamePacketListenerImplMixin {
    @Shadow
    public ServerPlayer player;

    @Inject(method = "handleSetCreativeModeSlot",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/inventory/Slot;setByPlayer(Lnet/minecraft/world/item/ItemStack;)V"))
    private void itemlimiter$beforeCreativeOverwrite(ServerboundSetCreativeModeSlotPacket packet, CallbackInfo ci) {
        LimitManager.beforeCreativeSlotChange(this.player,
                this.player.inventoryMenu.getSlot(packet.slotNum()).getItem(), packet.itemStack());
    }

    @Inject(method = "handleSetCreativeModeSlot",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/inventory/Slot;setByPlayer(Lnet/minecraft/world/item/ItemStack;)V",
                    shift = At.Shift.AFTER))
    private void itemlimiter$afterCreativeOverwrite(ServerboundSetCreativeModeSlotPacket packet, CallbackInfo ci) {
        LimitManager.afterCreativeSlotChange(this.player);
    }
}
