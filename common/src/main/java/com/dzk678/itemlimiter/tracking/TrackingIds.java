package com.dzk678.itemlimiter.tracking;

import com.dzk678.itemlimiter.mixin.ItemStackAccessor;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/** Reads/writes the {@code itemlimiter:tracking_id} UUID stored in an item's {@code minecraft:custom_data}. */
public final class TrackingIds {
    public static final String KEY = "itemlimiter:tracking_id";

    private TrackingIds() {}

    /** Works even on stacks whose count already dropped to 0 (vanilla hides components of empty stacks). */
    @Nullable
    public static UUID get(ItemStack stack) {
        if (stack == ItemStack.EMPTY) return null;
        CustomData data = ((ItemStackAccessor) (Object) stack).itemlimiter$components().get(DataComponents.CUSTOM_DATA);
        if (data == null) return null;
        CompoundTag tag = data.getUnsafe();
        return tag.hasUUID(KEY) ? tag.getUUID(KEY) : null;
    }

    public static void set(ItemStack stack, UUID id) {
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.putUUID(KEY, id));
    }

    /** Removes the tracking UUID; drops {@code custom_data} entirely if nothing else is left in it. */
    public static void clear(ItemStack stack) {
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.remove(KEY));
    }

    /** The stack's real item, even when its count is 0 (where {@link ItemStack#getItem()} returns air). */
    public static Item rawItem(ItemStack stack) {
        return stack == ItemStack.EMPTY ? stack.getItem() : ((ItemStackAccessor) (Object) stack).itemlimiter$item();
    }

    public static ResourceLocation key(Item item) {
        return BuiltInRegistries.ITEM.getKey(item);
    }
}
