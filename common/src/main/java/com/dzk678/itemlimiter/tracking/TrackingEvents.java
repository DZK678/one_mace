package com.dzk678.itemlimiter.tracking;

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

import java.util.IdentityHashMap;
import java.util.Map;

/**
 * Lifecycle, failsafe guard and destruction tracking, as plain methods. The NeoForge and Fabric entry points
 * subscribe to their own loader events and forward them here; the rest is hooked with common mixins
 * (despawn and damage in {@code ItemEntityMixin}, container close in {@code ServerPlayerMixin}, creative slot edits
 * in {@code ServerGamePacketListenerImplMixin}).
 */
public final class TrackingEvents {
    /** Player inventories are re-checked once a second, never every tick. */
    private static final int GUARD_INTERVAL_TICKS = 20;

    private TrackingEvents() {}

    // ---------------------------------------------------------------- lifecycle

    public static void onServerStarting(MinecraftServer server) {
        LimitManager.onServerStarting(server);
    }

    public static void onServerStarted(MinecraftServer server) {
        AuditService.runFull(server);
    }

    public static void onServerStopped(MinecraftServer server) {
        LimitManager.onServerStopped();
    }

    public static void onPlayerLogin(ServerPlayer player) {
        if (LimiterConfig.hasAnyLimits()) AuditService.runForPlayer(player, false);
    }

    public static void onPlayerLogout(ServerPlayer player) {
        if (LimiterConfig.hasAnyLimits()) AuditService.runForPlayer(player, true); // relabel last-seen as "offline player"
    }

    // ---------------------------------------------------------------- failsafe guard

    public static void onServerTickEnd(MinecraftServer server) {
        if (!LimiterConfig.hasAnyLimits() || server.getTickCount() % GUARD_INTERVAL_TICKS != 0) return;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            AuditService.runForPlayer(player, false);
        }
    }

    /** Outcome of {@link #onItemEntityJoin}. */
    public enum JoinResult {
        /** Nothing to do. */
        KEEP,
        /** The stack was replaced in place. */
        CHANGED,
        /** Everything in the stack was voided: cancel the spawn if the loader allows it, otherwise it is emptied. */
        VOIDED
    }

    /**
     * Item entity added to a level (freshly spawned or loaded from disk): claim untracked limited items while the
     * limit has room, void the rest. On {@link JoinResult#VOIDED} the entity's stack is already empty, so
     * {@code ItemEntity#tick} discards it even when the loader cannot cancel the join.
     */
    public static JoinResult onItemEntityJoin(ItemEntity item, ServerLevel level) {
        ItemStack stack = item.getItem();
        if (!DeepItemScanner.mayContainLimited(stack)) return JoinResult.KEEP;
        ScanSession session = new ScanSession();
        if (item.getOwner() instanceof ServerPlayer thrower) {
            session.setPlayer(thrower, LimiterConfig.allowCreativeBypass() && thrower.isCreative());
        }
        ItemStack result = DeepItemScanner.scanSingle(stack, TrackedLocation.dropped(level, item.blockPosition()),
                level.registryAccess(), LimitManager.visitor(session));
        if (result == null) return JoinResult.KEEP;
        item.setItem(result.isEmpty() ? ItemStack.EMPTY : result);
        return result.isEmpty() ? JoinResult.VOIDED : JoinResult.CHANGED;
    }

    /** Items a player leaves in a container (called right before the menu closes): update last-seen and claim/void. */
    public static void onContainerClose(ServerPlayer player, AbstractContainerMenu menu) {
        if (!LimiterConfig.hasAnyLimits() || LimitManager.server() == null || menu == player.inventoryMenu) return;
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
     * Entity removed from a level. For item entities with a non-empty stack: pick-ups and merges always empty the
     * stack first, so they never get here. Damage (lava, fire, cactus, explosions) and despawning are handled in
     * {@code ItemEntityMixin}; here: {@code /kill} ({@code KILLED}) and falling into the void.
     */
    public static void onEntityLeave(Entity entity, ServerLevel level) {
        if (!(entity instanceof ItemEntity item)) return;
        Entity.RemovalReason reason = item.getRemovalReason();
        ItemStack stack = item.getItem();
        if (reason == null || stack.isEmpty()) return;
        if (reason == Entity.RemovalReason.KILLED) {
            LimitManager.onDestroyed(stack, "kill");
        } else if (reason == Entity.RemovalReason.DISCARDED && item.getY() < level.getMinBuildHeight() - 64) {
            LimitManager.onDestroyed(stack, "void");
        }
    }
}
