package com.dzk678.itemlimiter.data;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/** Where a tracked item was last seen. Shown by {@code /itemlimit info}, used by audits to decide what was re-checked. */
public record TrackedLocation(Kind kind, @Nullable UUID owner, @Nullable String ownerName,
                              @Nullable ResourceKey<Level> dimension, @Nullable BlockPos pos, String detail) {

    public enum Kind {
        ONLINE_PLAYER, OFFLINE_PLAYER, ENDER_CHEST, CONTAINER, DROPPED_ITEM, ENTITY, CRAFTED, UNKNOWN
    }

    public static final TrackedLocation UNKNOWN = new TrackedLocation(Kind.UNKNOWN, null, null, null, null, "");

    public static TrackedLocation player(ServerPlayer p) {
        return new TrackedLocation(Kind.ONLINE_PLAYER, p.getUUID(), p.getGameProfile().getName(), null, null, "");
    }

    public static TrackedLocation offlinePlayer(UUID id, @Nullable String name) {
        return new TrackedLocation(Kind.OFFLINE_PLAYER, id, name, null, null, "");
    }

    public static TrackedLocation enderChest(UUID id, @Nullable String name) {
        return new TrackedLocation(Kind.ENDER_CHEST, id, name, null, null, "");
    }

    public static TrackedLocation container(Level level, BlockPos pos, String what) {
        return new TrackedLocation(Kind.CONTAINER, null, null, level.dimension(), pos.immutable(), what);
    }

    public static TrackedLocation dropped(Level level, BlockPos pos) {
        return new TrackedLocation(Kind.DROPPED_ITEM, null, null, level.dimension(), pos.immutable(), "");
    }

    public static TrackedLocation entity(Level level, BlockPos pos, String entityType) {
        return new TrackedLocation(Kind.ENTITY, null, null, level.dimension(), pos.immutable(), entityType);
    }

    public static TrackedLocation crafted(Level level, @Nullable BlockPos pos, String by) {
        return new TrackedLocation(Kind.CRAFTED, null, null, level.dimension(), pos == null ? null : pos.immutable(), by);
    }

    /** Same location, but noting the item sits inside a container item (shulker box, bundle, backpack...). */
    public TrackedLocation nested(String containerItemName) {
        String d = detail.isEmpty() ? "in " + containerItemName : detail + " > " + containerItemName;
        return new TrackedLocation(kind, owner, ownerName, dimension, pos, d);
    }

    public boolean isPlayerBound() {
        return kind == Kind.ONLINE_PLAYER || kind == Kind.OFFLINE_PLAYER || kind == Kind.ENDER_CHEST;
    }

    /**
     * Whether a full audit has definitely inspected this location, i.e. "not found there" means "gone".
     * Unloaded chunks are never covered, so items there are not freed by mistake.
     */
    public boolean coveredByFullAudit(MinecraftServer server) {
        if (isPlayerBound()) return true;
        if (dimension == null || pos == null) return false;
        ServerLevel level = server.getLevel(dimension);
        if (level == null || !level.isLoaded(pos)) return false;
        return switch (kind) {
            case CONTAINER, CRAFTED -> true;
            case DROPPED_ITEM, ENTITY -> level.areEntitiesLoaded(ChunkPos.asLong(pos));
            default -> false;
        };
    }

    public Component describe() {
        String who = ownerName != null ? ownerName : owner != null ? owner.toString() : "?";
        String where = pos == null ? "" : pos.getX() + " " + pos.getY() + " " + pos.getZ();
        String dim = dimension == null ? "" : dimension.location().toString();
        Component base = switch (kind) {
            case ONLINE_PLAYER -> Component.translatable("itemlimiter.location.online_player", who);
            case OFFLINE_PLAYER -> Component.translatable("itemlimiter.location.offline_player", who);
            case ENDER_CHEST -> Component.translatable("itemlimiter.location.ender_chest", who);
            case CONTAINER -> Component.translatable("itemlimiter.location.container", where, dim);
            case DROPPED_ITEM -> Component.translatable("itemlimiter.location.dropped", where, dim);
            case ENTITY -> Component.translatable("itemlimiter.location.entity", where, dim);
            case CRAFTED -> Component.translatable("itemlimiter.location.crafted", pos == null ? "?" : where, dim);
            case UNKNOWN -> Component.translatable("itemlimiter.location.unknown");
        };
        return detail.isEmpty() ? base : base.copy().append(" (" + detail + ")");
    }

    public CompoundTag save() {
        CompoundTag t = new CompoundTag();
        t.putString("kind", kind.name());
        if (owner != null) t.putUUID("owner", owner);
        if (ownerName != null) t.putString("ownerName", ownerName);
        if (dimension != null) t.putString("dim", dimension.location().toString());
        if (pos != null) t.putLong("pos", pos.asLong());
        if (!detail.isEmpty()) t.putString("detail", detail);
        return t;
    }

    public static TrackedLocation load(CompoundTag t) {
        Kind kind;
        try {
            kind = Kind.valueOf(t.getString("kind"));
        } catch (IllegalArgumentException e) {
            kind = Kind.UNKNOWN;
        }
        ResourceKey<Level> dim = null;
        if (t.contains("dim")) {
            ResourceLocation rl = ResourceLocation.tryParse(t.getString("dim"));
            if (rl != null) dim = ResourceKey.create(Registries.DIMENSION, rl);
        }
        return new TrackedLocation(kind,
                t.hasUUID("owner") ? t.getUUID("owner") : null,
                t.contains("ownerName") ? t.getString("ownerName") : null,
                dim,
                t.contains("pos") ? BlockPos.of(t.getLong("pos")) : null,
                t.getString("detail"));
    }
}
