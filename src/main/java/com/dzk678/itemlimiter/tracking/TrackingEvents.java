package com.dzk678.itemlimiter.tracking;

import com.dzk678.itemlimiter.ItemLimiter;
import com.dzk678.itemlimiter.config.LimiterConfig;
import com.dzk678.itemlimiter.data.TrackedLocation;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.item.ItemExpireEvent;
import net.neoforged.neoforge.event.entity.player.PlayerContainerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStartingEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.IdentityHashMap;
import java.util.Map;

/** Lifecycle, failsafe guard and destruction tracking. */
@EventBusSubscriber(modid = ItemLimiter.MOD_ID)
public final class TrackingEvents {
    /** Player inventories are re-checked once a second, never every tick. */
    private static final int GUARD_INTERVAL_TICKS = 20;

    private TrackingEvents() {}

    // ---------------------------------------------------------------- lifecycle

    @SubscribeEvent
    public static void onServerStarting(ServerStartingEvent event) {
        LimitManager.onServerStarting(event.getServer());
    }

    @SubscribeEvent
    public static void onServerStarted(ServerStartedEvent event) {
        AuditService.runFull(event.getServer());
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        LimitManager.onServerStopped();
    }

    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && LimiterConfig.hasAnyLimits()) {
            AuditService.runForPlayer(player, false);
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && LimiterConfig.hasAnyLimits()) {
            AuditService.runForPlayer(player, true); // relabel last-seen as "offline player"
        }
    }

    // ---------------------------------------------------------------- failsafe guard

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        if (!LimiterConfig.hasAnyLimits() || server.getTickCount() % GUARD_INTERVAL_TICKS != 0) return;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            AuditService.runForPlayer(player, false);
        }
    }

    @SubscribeEvent
    public static void onEntityJoin(EntityJoinLevelEvent event) {
        if (!(event.getEntity() instanceof ItemEntity item) || !(event.getLevel() instanceof ServerLevel level)) return;
        ItemStack stack = item.getItem();
        if (!DeepItemScanner.mayContainLimited(stack)) return;
        ScanSession session = new ScanSession();
        if (item.getOwner() instanceof ServerPlayer thrower) {
            session.setPlayer(thrower, LimiterConfig.allowCreativeBypass() && thrower.isCreative());
        }
        ItemStack result = DeepItemScanner.scanSingle(stack, TrackedLocation.dropped(level, item.blockPosition()),
                level.registryAccess(), LimitManager.visitor(session));
        if (result == null) return;
        if (!result.isEmpty()) {
            item.setItem(result);
        } else if (event.loadedFromDisk()) {
            item.setItem(ItemStack.EMPTY); // removed by ItemEntity#tick
        } else {
            event.setCanceled(true);
        }
    }

    /** Items a player leaves in a chest: update last-seen and claim/void anything untracked. */
    @SubscribeEvent
    public static void onContainerClose(PlayerContainerEvent.Close event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || !LimiterConfig.hasAnyLimits()) return;
        AbstractContainerMenu menu = event.getContainer();
        if (menu == player.inventoryMenu) return;
        ScanSession session = new ScanSession(player, LimiterConfig.allowCreativeBypass() && player.isCreative());
        Map<Container, TrackedLocation> locations = new IdentityHashMap<>();
        for (Slot slot : menu.slots) {
            if (slot.container instanceof Inventory) continue;
            ItemStack stack = slot.getItem();
            if (!DeepItemScanner.mayContainLimited(stack)) continue;
            TrackedLocation loc = locations.computeIfAbsent(slot.container, c -> containerLocation(player, menu, c));
            ItemStack result = DeepItemScanner.scanSingle(stack, loc, player.registryAccess(), LimitManager.visitor(session));
            if (result != null) slot.set(result);
        }
    }

    private static TrackedLocation containerLocation(ServerPlayer player, AbstractContainerMenu menu, Container container) {
        if (container instanceof BlockEntity be) {
            ResourceLocation type = BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(be.getType());
            return TrackedLocation.container(player.level(), be.getBlockPos(), type == null ? "?" : type.toString());
        }
        if (container instanceof Entity entity) {
            return TrackedLocation.entity(player.level(), entity.blockPosition(),
                    BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString());
        }
        String what;
        try {
            what = BuiltInRegistries.MENU.getKey(menu.getType()).toString();
        } catch (UnsupportedOperationException e) {
            what = "menu";
        }
        BlockPos near = player.blockPosition();
        return TrackedLocation.container(player.level(), near, what + " (near player)");
    }

    // ---------------------------------------------------------------- destruction

    /**
     * Item entities removed with a non-empty stack. Pick-ups and merges always empty the stack first, so they
     * never get here. Damage (lava, fire, cactus, explosions) is handled by {@code ItemEntityMixin} and despawn
     * by {@link #onItemExpire}; here: {@code /kill} ({@code KILLED}) and falling into the void.
     */
    @SubscribeEvent
    public static void onEntityLeave(EntityLeaveLevelEvent event) {
        if (!(event.getEntity() instanceof ItemEntity item) || !(event.getLevel() instanceof ServerLevel level)) return;
        Entity.RemovalReason reason = item.getRemovalReason();
        ItemStack stack = item.getItem();
        if (reason == null || stack.isEmpty()) return;
        if (reason == Entity.RemovalReason.KILLED) {
            LimitManager.onDestroyed(stack, "kill");
        } else if (reason == Entity.RemovalReason.DISCARDED && item.getY() < level.getMinBuildHeight() - 64) {
            LimitManager.onDestroyed(stack, "void");
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onItemExpire(ItemExpireEvent event) {
        ItemEntity item = event.getEntity();
        if (event.getExtraLife() <= 0 && !item.level().isClientSide) {
            LimitManager.onDestroyed(item.getItem(), "despawn");
        }
    }
}
