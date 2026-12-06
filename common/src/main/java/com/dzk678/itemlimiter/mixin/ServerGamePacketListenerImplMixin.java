package com.dzk678.itemlimiter.mixin;

import com.dzk678.itemlimiter.tracking.LimitManager;
import net.minecraft.network.protocol.game.ServerboundSetCreativeModeSlotPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Creative inventory: the client deletes items (trash slot, "destroy all", picking an item up and closing the screen)
 * by sending a {@code SetCreativeModeSlot} packet with an empty or different stack. Free whatever tracked UUIDs the
 * overwritten slot held, deep, before vanilla replaces it, then re-check the player (re-claims moved items).
 * <p>
 * A middle-click clone carries the original's tracking UUID: below the limit it is given a fresh UUID and registered,
 * at the limit the cloned copy (not the original) is removed. See {@code LimitManager#beforeCreativeSlotChange}.
 * <p>
 * If either step changed the stack or removed an excess copy, the client still shows the
 * stack it sent: vanilla never updates the menu's remote-slot cache from a creative packet, so
 * {@code broadcastChanges} sees no difference and sends nothing. The whole inventory is re-sent at {@code RETURN}.
 */
@Mixin(ServerGamePacketListenerImpl.class)
public abstract class ServerGamePacketListenerImplMixin {
    @Shadow
    public ServerPlayer player;

    @Unique
    private boolean itemlimiter$resyncInventory;

    @Inject(method = "handleSetCreativeModeSlot",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/inventory/Slot;setByPlayer(Lnet/minecraft/world/item/ItemStack;)V"))
    private void itemlimiter$beforeCreativeOverwrite(ServerboundSetCreativeModeSlotPacket packet, CallbackInfo ci) {
        // May re-stamp a within-limit clone with a fresh UUID or strip an over-limit clone from the packet's stack
        // (the very instance vanilla places next); either way the client's copy is stale.
        if (LimitManager.beforeCreativeSlotChange(this.player, packet.slotNum(), packet.itemStack())) {
            this.itemlimiter$resyncInventory = true;
        }
    }

    @Inject(method = "handleSetCreativeModeSlot",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/inventory/Slot;setByPlayer(Lnet/minecraft/world/item/ItemStack;)V",
                    shift = At.Shift.AFTER))
    private void itemlimiter$afterCreativeOverwrite(ServerboundSetCreativeModeSlotPacket packet, CallbackInfo ci) {
        if (LimitManager.afterCreativeSlotChange(this.player)) this.itemlimiter$resyncInventory = true;
    }

    @Inject(method = "handleSetCreativeModeSlot", at = @At("RETURN"))
    private void itemlimiter$resyncAfterCreativeOverwrite(ServerboundSetCreativeModeSlotPacket packet, CallbackInfo ci) {
        if (!this.itemlimiter$resyncInventory) return;
        this.itemlimiter$resyncInventory = false;
        // Full contents + carried stack; also resets the remote-slot cache so later broadcasts diff correctly.
        this.player.inventoryMenu.sendAllDataToRemote();
    }
}
