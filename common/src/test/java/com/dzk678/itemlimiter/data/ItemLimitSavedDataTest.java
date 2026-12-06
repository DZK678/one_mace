package com.dzk678.itemlimiter.data;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Ledger bookkeeping: the cached per-item active count must always equal the sum of its UUID counts. */
class ItemLimitSavedDataTest {
    private static final ResourceLocation MACE = ResourceLocation.withDefaultNamespace("mace");
    private static final ResourceLocation APPLE = ResourceLocation.withDefaultNamespace("enchanted_golden_apple");
    private static final TrackedLocation HERE = TrackedLocation.offlinePlayer(UUID.randomUUID(), "Steve");

    private final ItemLimitSavedData data = new ItemLimitSavedData();

    private static int sumOfCounts(ItemLimitSavedData d, ResourceLocation item) {
        return d.entries(item).values().stream().mapToInt(ItemLimitSavedData.Tracked::count).sum();
    }

    @Test
    void activeCountsAggregatePerItem() {
        data.register(MACE, UUID.randomUUID(), 1, HERE, 0);
        data.register(MACE, UUID.randomUUID(), 1, HERE, 0);
        data.register(APPLE, UUID.randomUUID(), 16, HERE, 0);
        data.register(APPLE, UUID.randomUUID(), 5, HERE, 0);

        assertEquals(2, data.activeCount(MACE));
        assertEquals(21, data.activeCount(APPLE));
        assertEquals(0, data.activeCount(ResourceLocation.withDefaultNamespace("elytra")));
        assertEquals(sumOfCounts(data, APPLE), data.activeCount(APPLE));
    }

    @Test
    void reRegisteringAUuidReplacesInsteadOfDoubleCounting() {
        UUID id = UUID.randomUUID();
        data.register(APPLE, id, 16, HERE, 0);
        data.register(APPLE, id, 10, HERE, 5);
        assertEquals(10, data.activeCount(APPLE));
        assertEquals(1, data.entries(APPLE).size());
    }

    @Test
    void decrementAndSetCountKeepTheCacheInSync() {
        UUID id = UUID.randomUUID();
        data.register(APPLE, id, 16, HERE, 0);

        data.decrement(id, 6); // part of a split stack burned
        assertEquals(10, data.activeCount(APPLE));
        data.setCount(id, 12);
        assertEquals(12, data.activeCount(APPLE));
        data.decrement(id, 12); // the rest destroyed -> unregistered
        assertEquals(0, data.activeCount(APPLE));
        assertNull(data.get(id));
        assertNull(data.itemOf(id));
    }

    @Test
    void unknownUuidsAreIgnored() {
        UUID unknown = UUID.randomUUID();
        data.decrement(unknown, 1);
        data.setCount(unknown, 5);
        assertFalse(data.remove(unknown));
        assertTrue(data.trackedItems().isEmpty());
    }

    @Test
    void removeAndClearItem() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        UUID apple = UUID.randomUUID();
        data.register(MACE, a, 1, HERE, 0);
        data.register(MACE, b, 1, HERE, 0);
        data.register(APPLE, apple, 3, HERE, 0);

        assertTrue(data.remove(a));
        assertEquals(1, data.activeCount(MACE));
        data.clearItem(MACE);
        assertEquals(0, data.activeCount(MACE));
        assertNull(data.itemOf(b));
        assertEquals(3, data.activeCount(APPLE), "other items are untouched");
    }

    @Test
    void touchUpdatesLocation() {
        UUID id = UUID.randomUUID();
        data.register(MACE, id, 1, TrackedLocation.UNKNOWN, 0);
        data.touch(id, HERE, 10);
        assertEquals(HERE, data.get(id).location());
        assertEquals(10, data.get(id).lastSeenTick());
    }

    @Test
    void saveLoadRoundTrip() {
        UUID mace = UUID.randomUUID();
        UUID apple = UUID.randomUUID();
        data.syncLimit(MACE, 1);
        data.register(MACE, mace, 1, HERE, 42);
        data.register(APPLE, apple, 7, TrackedLocation.UNKNOWN, 7);

        ItemLimitSavedData loaded = ItemLimitSavedData.load(data.save(new CompoundTag(), null), null);

        assertEquals(1, loaded.activeCount(MACE));
        assertEquals(7, loaded.activeCount(APPLE));
        assertEquals(MACE, loaded.itemOf(mace));
        ItemLimitSavedData.Tracked t = loaded.get(mace);
        assertNotNull(t);
        assertEquals(HERE, t.location());
        assertEquals(42, t.lastSeenTick());
    }

    @Test
    void loadSkipsCorruptEntriesAndClampsCounts() {
        data.register(MACE, UUID.randomUUID(), 1, HERE, 0);
        CompoundTag root = data.save(new CompoundTag(), null);
        root.getList("items", 10).getCompound(0).getList("active", 10).getCompound(0).putInt("count", 0);
        CompoundTag corrupt = new CompoundTag();
        corrupt.putString("item", "Not Valid!");
        root.getList("items", 10).add(corrupt);

        ItemLimitSavedData loaded = ItemLimitSavedData.load(root, null);
        assertEquals(1, loaded.activeCount(MACE), "a stored count below 1 is read as 1");
        assertEquals(java.util.Set.of(MACE), loaded.trackedItems());
    }
}
