package com.dzk678.itemlimiter.platform;

import net.minecraft.world.item.ItemStack;

/** Loader-neutral view of a slotted item storage (NeoForge {@code IItemHandler}, Fabric {@code Storage<ItemVariant>}). */
public interface ItemSlots {
    int size();

    /** The stack in a slot. Callers never mutate it; they copy first. */
    ItemStack get(int slot);

    /**
     * Replaces the contents of a slot that held {@code original} with {@code replacement} (may be empty).
     *
     * @return false if the storage refused (the caller logs it)
     */
    boolean replace(int slot, ItemStack original, ItemStack replacement);
}
