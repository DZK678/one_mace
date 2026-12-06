package com.dzk678.itemlimiter.tracking;

import com.dzk678.itemlimiter.ItemLimiter;
import com.dzk678.itemlimiter.config.LimiterConfig;
import com.dzk678.itemlimiter.data.TrackedLocation;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.NonNullList;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.BundleContents;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemContainerContents;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.IItemHandlerModifiable;

import java.util.ArrayList;
import java.util.List;

/**
 * Recursive finder for limited items. Walks, in order of preference:
 * <ol>
 *   <li>{@code minecraft:container} (shulker boxes, Create packages, modded component-based storage),</li>
 *   <li>{@code minecraft:bundle_contents},</li>
 *   <li>the NeoForge item {@link IItemHandler} capability (e.g. Sophisticated Backpacks, whose contents live outside the stack),</li>
 *   <li>raw NBT in {@code custom_data} / {@code block_entity_data} (anything else that serialises items).</li>
 * </ol>
 * The {@link Visitor} may mutate a found stack in place (stamp it, shrink it, set its count to 0 to delete it);
 * the scanner then writes the change back into every enclosing container.
 */
public final class DeepItemScanner {
    public static final int MAX_ITEM_DEPTH = 8;
    private static final int MAX_NBT_DEPTH = 96;
    private static final int UNCHANGED = 0, CHANGED = 1, REMOVED = 2;

    @FunctionalInterface
    public interface Visitor {
        /** @return true if the stack was mutated. */
        boolean visit(ItemStack limitedStack, TrackedLocation where);
    }

    private DeepItemScanner() {}

    /** Cheap pre-check so hot paths skip ordinary items without copying. */
    public static boolean mayContainLimited(ItemStack stack) {
        if (stack.isEmpty() || !LimiterConfig.hasAnyLimits()) return false;
        return LimiterConfig.isLimited(stack.getItem())
                || stack.has(DataComponents.CONTAINER)
                || stack.has(DataComponents.BUNDLE_CONTENTS)
                || stack.has(DataComponents.CUSTOM_DATA)
                || stack.has(DataComponents.BLOCK_ENTITY_DATA)
                || stack.getCapability(Capabilities.ItemHandler.ITEM) != null;
    }

    /** Scans a stack and everything nested in it, mutating it in place. */
    public static boolean scan(ItemStack stack, TrackedLocation where, HolderLookup.Provider registries, Visitor visitor) {
        return scan(stack, where, registries, visitor, 0);
    }

    private static boolean scan(ItemStack stack, TrackedLocation where, HolderLookup.Provider reg, Visitor v, int depth) {
        if (stack.isEmpty() || depth > MAX_ITEM_DEPTH) return false;
        boolean changed = false;
        if (depth < MAX_ITEM_DEPTH && mayContainLimited(stack)) {
            changed = scanChildren(stack, where, reg, v, depth + 1);
        }
        if (LimiterConfig.isLimited(stack.getItem())) {
            changed |= v.visit(stack, where);
        }
        return changed;
    }

    private static boolean scanChildren(ItemStack stack, TrackedLocation parentWhere, HolderLookup.Provider reg, Visitor v, int depth) {
        TrackedLocation where = null;
        boolean changed = false;
        boolean structured = false;

        ItemContainerContents contents = stack.get(DataComponents.CONTAINER);
        if (contents != null && contents.getSlots() > 0) {
            structured = true;
            where = parentWhere.nested(stack.getHoverName().getString());
            NonNullList<ItemStack> list = NonNullList.withSize(contents.getSlots(), ItemStack.EMPTY);
            contents.copyInto(list);
            boolean any = false;
            for (ItemStack child : list) any |= scan(child, where, reg, v, depth);
            if (any) {
                stack.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(list));
                changed = true;
            }
        }

        BundleContents bundle = stack.get(DataComponents.BUNDLE_CONTENTS);
        if (bundle != null && !bundle.isEmpty()) {
            structured = true;
            if (where == null) where = parentWhere.nested(stack.getHoverName().getString());
            List<ItemStack> list = new ArrayList<>();
            bundle.itemsCopy().forEach(list::add);
            boolean any = false;
            for (ItemStack child : list) any |= scan(child, where, reg, v, depth);
            if (any) {
                list.removeIf(ItemStack::isEmpty);
                stack.set(DataComponents.BUNDLE_CONTENTS, new BundleContents(list));
                changed = true;
            }
        }

        if (!structured) {
            IItemHandler handler = stack.getCapability(Capabilities.ItemHandler.ITEM);
            if (handler != null) {
                structured = true;
                where = parentWhere.nested(stack.getHoverName().getString());
                changed |= scanHandler(handler, where, reg, v, depth);
            }
        }

        if (!structured) {
            if (where == null) where = parentWhere.nested(stack.getHoverName().getString());
            changed |= scanCustomData(stack, DataComponents.CUSTOM_DATA, where, reg, v, depth);
            changed |= scanCustomData(stack, DataComponents.BLOCK_ENTITY_DATA, where, reg, v, depth);
        }
        return changed;
    }

    private static boolean scanCustomData(ItemStack stack, DataComponentType<CustomData> type, TrackedLocation where,
                                          HolderLookup.Provider reg, Visitor v, int depth) {
        CustomData data = stack.get(type);
        if (data == null || !mentionsLimited(data.getUnsafe(), 0)) return false;
        CompoundTag copy = data.copyTag();
        if (scanTag(copy, where, reg, v, depth, 0) == UNCHANGED) return false;
        stack.set(type, CustomData.of(copy));
        return true;
    }

    // ---------------------------------------------------------------- containers / handlers

    /** Scans every slot of a vanilla {@link Container}, writing changed stacks back via {@code setItem}. */
    public static boolean scanContainer(Container container, TrackedLocation where, HolderLookup.Provider reg, Visitor v) {
        boolean changed = false;
        for (int i = 0; i < container.getContainerSize(); i++) {
            ItemStack orig = container.getItem(i);
            if (!mayContainLimited(orig)) continue;
            ItemStack copy = orig.copy();
            if (scan(copy, where, reg, v, 0)) {
                container.setItem(i, copy.isEmpty() ? ItemStack.EMPTY : copy);
                changed = true;
            }
        }
        if (changed) container.setChanged();
        return changed;
    }

    public static boolean scanHandler(IItemHandler handler, TrackedLocation where, HolderLookup.Provider reg, Visitor v) {
        return scanHandler(handler, where, reg, v, 0);
    }

    private static boolean scanHandler(IItemHandler handler, TrackedLocation where, HolderLookup.Provider reg, Visitor v, int depth) {
        boolean changed = false;
        for (int i = 0; i < handler.getSlots(); i++) {
            ItemStack orig = handler.getStackInSlot(i);
            if (!mayContainLimited(orig)) continue;
            ItemStack copy = orig.copy();
            if (!scan(copy, where, reg, v, depth)) continue;
            changed = true;
            ItemStack out = copy.isEmpty() ? ItemStack.EMPTY : copy;
            if (handler instanceof IItemHandlerModifiable modifiable) {
                modifiable.setStackInSlot(i, out);
            } else {
                handler.extractItem(i, orig.getCount(), false);
                if (!out.isEmpty()) {
                    ItemStack rest = handler.insertItem(i, out, false);
                    if (!rest.isEmpty()) {
                        ItemLimiter.LOGGER.warn("[itemlimiter] Could not write back {} into {} at {}", rest, handler, where);
                    }
                }
            }
        }
        return changed;
    }

    /**
     * Scans a single standalone stack (cursor, item frame, equipment slot...).
     * @return the replacement stack, or {@code null} if nothing changed.
     */
    public static ItemStack scanSingle(ItemStack orig, TrackedLocation where, HolderLookup.Provider reg, Visitor v) {
        if (!mayContainLimited(orig)) return null;
        ItemStack copy = orig.copy();
        if (!scan(copy, where, reg, v, 0)) return null;
        return copy.isEmpty() ? ItemStack.EMPTY : copy;
    }

    // ---------------------------------------------------------------- raw NBT (offline players, block entities)

    /** Scans raw NBT (e.g. a {@code playerdata/*.dat} file) in place. @return true if the tag was modified. */
    public static boolean scanNbt(CompoundTag root, TrackedLocation where, HolderLookup.Provider reg, Visitor v) {
        if (!mentionsLimited(root, 0)) return false;
        return scanTag(root, where, reg, v, 0, 0) != UNCHANGED;
    }

    private static int scanTag(Tag tag, TrackedLocation where, HolderLookup.Provider reg, Visitor v, int itemDepth, int nbtDepth) {
        if (nbtDepth > MAX_NBT_DEPTH) return UNCHANGED;
        if (tag instanceof CompoundTag c) {
            if (looksLikeItem(c)) {
                if (!mentionsLimited(c, 0)) return UNCHANGED;
                var parsed = ItemStack.CODEC.parse(reg.createSerializationContext(NbtOps.INSTANCE), c).result();
                if (parsed.isPresent()) {
                    ItemStack stack = parsed.get();
                    if (!scan(stack, where, reg, v, itemDepth)) return UNCHANGED;
                    if (stack.isEmpty()) return REMOVED;
                    CompoundTag saved = (CompoundTag) stack.save(reg);
                    for (String k : List.of("id", "count", "Count", "components", "tag")) c.remove(k);
                    c.merge(saved); // keeps sibling keys such as "Slot"
                    return CHANGED;
                }
            }
            boolean changed = false;
            for (String key : List.copyOf(c.getAllKeys())) {
                Tag child = c.get(key);
                if (child == null) continue;
                int r = scanTag(child, where, reg, v, itemDepth, nbtDepth + 1);
                if (r == REMOVED) {
                    c.remove(key);
                    changed = true;
                } else if (r == CHANGED) {
                    changed = true;
                }
            }
            return changed ? CHANGED : UNCHANGED;
        }
        if (tag instanceof ListTag list) {
            boolean changed = false;
            for (int i = list.size() - 1; i >= 0; i--) {
                int r = scanTag(list.get(i), where, reg, v, itemDepth, nbtDepth + 1);
                if (r == REMOVED) {
                    list.remove(i);
                    changed = true;
                } else if (r == CHANGED) {
                    changed = true;
                }
            }
            return changed ? CHANGED : UNCHANGED;
        }
        return UNCHANGED;
    }

    private static boolean looksLikeItem(CompoundTag c) {
        return c.contains("id", Tag.TAG_STRING) && (c.contains("count") || c.contains("Count"));
    }

    /** True if any string in the tree is a limited item id. Skips whole subtrees that cannot matter. */
    public static boolean mentionsLimited(Tag tag, int depth) {
        if (depth > MAX_NBT_DEPTH) return false;
        if (tag instanceof StringTag s) return LimiterConfig.limitedIds().contains(s.getAsString());
        if (tag instanceof CompoundTag c) {
            for (String key : c.getAllKeys()) {
                Tag child = c.get(key);
                if (child != null && mentionsLimited(child, depth + 1)) return true;
            }
            return false;
        }
        if (tag instanceof ListTag list) {
            if (list.isEmpty()) return false;
            byte type = list.getElementType();
            if (type != Tag.TAG_STRING && type != Tag.TAG_COMPOUND && type != Tag.TAG_LIST) return false;
            for (Tag child : list) if (mentionsLimited(child, depth + 1)) return true;
        }
        return false;
    }
}
