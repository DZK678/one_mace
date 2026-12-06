package com.dzk678.itemlimiter.data;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * World ledger ({@code data/itemlimiter_ledger.dat} in the overworld):
 * {@code item id -> { limit, activeUuids -> {count, last seen} }}.
 * <p>
 * {@code count} is the number of items carrying that UUID. It is always 1 for unstackable items like the
 * Mace; for stackable items a split stack keeps one UUID shared by both halves, and the ledger count
 * is the total across all halves.
 */
public final class ItemLimitSavedData extends SavedData {
    public static final String NAME = "itemlimiter_ledger";

    public static final class Tracked {
        int count;
        TrackedLocation location;
        long lastSeenTick;

        Tracked(int count, TrackedLocation location, long lastSeenTick) {
            this.count = count;
            this.location = location;
            this.lastSeenTick = lastSeenTick;
        }

        public int count() {
            return count;
        }

        public TrackedLocation location() {
            return location;
        }

        public long lastSeenTick() {
            return lastSeenTick;
        }
    }

    private static final class ItemEntry {
        int limit = -1; // snapshot of the configured limit, informational
        int active;     // cached sum of counts -> O(1) checks
        final LinkedHashMap<UUID, Tracked> uuids = new LinkedHashMap<>();
    }

    private final Map<ResourceLocation, ItemEntry> items = new HashMap<>();
    private final Map<UUID, ResourceLocation> index = new HashMap<>();

    public static ItemLimitSavedData get(MinecraftServer server) {
        return server.overworld().getDataStorage()
                .computeIfAbsent(new Factory<>(ItemLimitSavedData::new, ItemLimitSavedData::load, null), NAME);
    }

    // ---------------------------------------------------------------- queries (O(1))

    public int activeCount(ResourceLocation item) {
        ItemEntry e = items.get(item);
        return e == null ? 0 : e.active;
    }

    @Nullable
    public Tracked get(UUID id) {
        ResourceLocation item = index.get(id);
        return item == null ? null : items.get(item).uuids.get(id);
    }

    @Nullable
    public ResourceLocation itemOf(UUID id) {
        return index.get(id);
    }

    public Map<UUID, Tracked> entries(ResourceLocation item) {
        ItemEntry e = items.get(item);
        return e == null ? Map.of() : Collections.unmodifiableMap(e.uuids);
    }

    public Set<ResourceLocation> trackedItems() {
        return Set.copyOf(items.keySet());
    }

    // ---------------------------------------------------------------- mutations

    public void syncLimit(ResourceLocation item, int limit) {
        items.computeIfAbsent(item, k -> new ItemEntry()).limit = limit;
        setDirty();
    }

    public void register(ResourceLocation item, UUID id, int count, TrackedLocation loc, long tick) {
        remove(id);
        ItemEntry e = items.computeIfAbsent(item, k -> new ItemEntry());
        e.uuids.put(id, new Tracked(count, loc, tick));
        e.active += count;
        index.put(id, item);
        setDirty();
    }

    public void touch(UUID id, TrackedLocation loc, long tick) {
        Tracked t = get(id);
        if (t != null && (!t.location.equals(loc) || tick - t.lastSeenTick > 1200)) {
            t.location = loc;
            t.lastSeenTick = tick;
            setDirty();
        }
    }

    /** Sets the item count carried by a UUID; {@code <= 0} unregisters it. */
    public void setCount(UUID id, int count) {
        ResourceLocation item = index.get(id);
        if (item == null) return;
        if (count <= 0) {
            remove(id);
            return;
        }
        ItemEntry e = items.get(item);
        Tracked t = e.uuids.get(id);
        e.active += count - t.count;
        t.count = count;
        setDirty();
    }

    /** Decrements by {@code amount} (a destroyed stack, or part of a split stack). */
    public void decrement(UUID id, int amount) {
        Tracked t = get(id);
        if (t != null) setCount(id, t.count - amount);
    }

    public boolean remove(UUID id) {
        ResourceLocation item = index.remove(id);
        if (item == null) return false;
        ItemEntry e = items.get(item);
        Tracked t = e.uuids.remove(id);
        if (t != null) e.active -= t.count;
        setDirty();
        return true;
    }

    public void clearItem(ResourceLocation item) {
        ItemEntry e = items.remove(item);
        if (e != null) {
            e.uuids.keySet().forEach(index::remove);
            setDirty();
        }
    }

    // ---------------------------------------------------------------- persistence

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        ListTag list = new ListTag();
        items.forEach((item, e) -> {
            CompoundTag it = new CompoundTag();
            it.putString("item", item.toString());
            it.putInt("limit", e.limit);
            ListTag uuids = new ListTag();
            e.uuids.forEach((id, t) -> {
                CompoundTag u = new CompoundTag();
                u.putUUID("id", id);
                u.putInt("count", t.count);
                u.putLong("seen", t.lastSeenTick);
                u.put("loc", t.location.save());
                uuids.add(u);
            });
            it.put("active", uuids);
            list.add(it);
        });
        tag.put("items", list);
        return tag;
    }

    public static ItemLimitSavedData load(CompoundTag tag, HolderLookup.Provider registries) {
        ItemLimitSavedData data = new ItemLimitSavedData();
        for (Tag raw : tag.getList("items", Tag.TAG_COMPOUND)) {
            CompoundTag it = (CompoundTag) raw;
            ResourceLocation item = ResourceLocation.tryParse(it.getString("item"));
            if (item == null) continue;
            ItemEntry e = data.items.computeIfAbsent(item, k -> new ItemEntry());
            e.limit = it.getInt("limit");
            for (Tag rawU : it.getList("active", Tag.TAG_COMPOUND)) {
                CompoundTag u = (CompoundTag) rawU;
                if (!u.hasUUID("id")) continue;
                UUID id = u.getUUID("id");
                int count = Math.max(1, u.getInt("count"));
                e.uuids.put(id, new Tracked(count, TrackedLocation.load(u.getCompound("loc")), u.getLong("seen")));
                e.active += count;
                data.index.put(id, item);
            }
        }
        return data;
    }
}
