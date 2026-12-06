package com.dzk678.itemlimiter.mixin;

import com.dzk678.itemlimiter.tracking.LimitManager;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.commands.ClearInventoryCommands;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

/** {@code /clear}: diff tracked UUIDs before/after and free whatever was deleted. */
@Mixin(ClearInventoryCommands.class)
public abstract class ClearInventoryCommandsMixin {
    @Unique
    private static Map<ServerPlayer, Map<UUID, Integer>> itemlimiter$before = Map.of();

    @Inject(method = "clearInventory", at = @At("HEAD"))
    private static void itemlimiter$snapshot(CommandSourceStack source, Collection<ServerPlayer> targets,
                                             Predicate<ItemStack> filter, int maxCount, CallbackInfoReturnable<Integer> cir) {
        Map<ServerPlayer, Map<UUID, Integer>> before = new HashMap<>();
        if (LimitManager.server() != null && maxCount != 0) {
            for (ServerPlayer p : targets) before.put(p, itemlimiter$count(p));
        }
        itemlimiter$before = before;
    }

    @Inject(method = "clearInventory", at = @At("RETURN"))
    private static void itemlimiter$free(CommandSourceStack source, Collection<ServerPlayer> targets,
                                         Predicate<ItemStack> filter, int maxCount, CallbackInfoReturnable<Integer> cir) {
        Map<ServerPlayer, Map<UUID, Integer>> before = itemlimiter$before;
        itemlimiter$before = Map.of();
        if (LimitManager.server() == null) return;
        before.forEach((player, counts) -> {
            Map<UUID, Integer> after = itemlimiter$count(player);
            counts.forEach((id, n) -> {
                int removed = n - after.getOrDefault(id, 0);
                if (removed > 0 && LimitManager.data().get(id) != null) {
                    LimitManager.data().decrement(id, removed);
                }
            });
        });
    }

    @Unique
    private static Map<UUID, Integer> itemlimiter$count(ServerPlayer p) {
        Map<UUID, Integer> out = new HashMap<>();
        for (int i = 0; i < p.getInventory().getContainerSize(); i++) LimitManager.countInto(p.getInventory().getItem(i), out);
        for (int i = 0; i < p.inventoryMenu.getCraftSlots().getContainerSize(); i++) {
            LimitManager.countInto(p.inventoryMenu.getCraftSlots().getItem(i), out);
        }
        LimitManager.countInto(p.containerMenu.getCarried(), out);
        return out;
    }
}
