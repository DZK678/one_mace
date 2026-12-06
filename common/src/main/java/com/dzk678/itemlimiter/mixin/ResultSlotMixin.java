package com.dzk678.itemlimiter.mixin;

import com.dzk678.itemlimiter.config.LimiterConfig;
import com.dzk678.itemlimiter.data.TrackedLocation;
import com.dzk678.itemlimiter.tracking.LimitManager;
import com.dzk678.itemlimiter.tracking.TrackingIds;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ResultSlot;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Crafting output slot: refuse the take (click and shift-click both check {@code mayPickup}) when the limit is reached,
 * and register the crafted UUID the moment it is taken.
 */
@Mixin(ResultSlot.class)
public abstract class ResultSlotMixin extends Slot {
    @Shadow
    private int removeCount;

    @Shadow
    @Final
    private Player player;

    private ResultSlotMixin(Container container, int slot, int x, int y) {
        super(container, slot, x, y);
    }

    @Override
    public boolean mayPickup(Player player) {
        if (player instanceof ServerPlayer sp && LimitManager.server() != null) {
            ItemStack preview = this.getItem();
            if (!preview.isEmpty() && LimiterConfig.isLimited(preview.getItem())
                    && !LimitManager.isRegistered(preview)
                    && LimitManager.wouldExceed(preview.getItem(), preview.getCount())
                    && !(LimiterConfig.allowCreativeBypass() && sp.isCreative())) {
                LimitManager.notifyPlayer(sp, Component.translatable("itemlimiter.message.limit_reached",
                        preview.getHoverName(), LimiterConfig.limitOf(preview.getItem())));
                return false;
            }
        }
        return super.mayPickup(player);
    }

    /**
     * Called for every take path (click, shift-click via onQuickCraft, number-key swap via onTake) while
     * {@code removeCount} still holds the crafted amount; it resets the counter afterwards.
     */
    @Inject(method = "checkTakeAchievements", at = @At("HEAD"))
    private void itemlimiter$registerCrafted(ItemStack stack, CallbackInfo ci) {
        if (this.removeCount <= 0 || !(this.player instanceof ServerPlayer sp) || LimitManager.server() == null) return;
        Item item = TrackingIds.rawItem(stack);
        if (!LimiterConfig.isLimited(item)) return;
        LimitManager.registerCrafted(stack, item, this.removeCount, TrackedLocation.player(sp), sp, sp.getDisplayName());
    }
}
