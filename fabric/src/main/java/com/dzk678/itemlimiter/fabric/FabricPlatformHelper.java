package com.dzk678.itemlimiter.fabric;

import com.dzk678.itemlimiter.platform.ItemSlots;
import com.dzk678.itemlimiter.platform.PlatformHelper;
import net.fabricmc.fabric.api.transfer.v1.item.ItemStorage;
import net.fabricmc.fabric.api.transfer.v1.item.ItemVariant;
import net.fabricmc.fabric.api.transfer.v1.storage.SlottedStorage;
import net.fabricmc.fabric.api.transfer.v1.storage.Storage;
import net.fabricmc.fabric.api.transfer.v1.storage.StorageView;
import net.fabricmc.fabric.api.transfer.v1.storage.base.SingleSlotStorage;
import net.fabricmc.fabric.api.transfer.v1.transaction.Transaction;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Fabric: config dir from Fabric Loader, block storage through the Fabric Transfer API ({@link ItemStorage#SIDED}).
 * Item and entity storages have no standard Fabric lookup; component/NBT scanning covers shulker boxes, bundles and
 * component-based backpacks there.
 */
public final class FabricPlatformHelper implements PlatformHelper {

    @Override
    public String loaderName() {
        return "Fabric";
    }

    @Override
    public Path configDir() {
        return FabricLoader.getInstance().getConfigDir();
    }

    @Override
    public boolean isModLoaded(String modId) {
        return FabricLoader.getInstance().isModLoaded(modId);
    }

    @Override
    @Nullable
    public String lastKnownUsername(UUID player) {
        return null; // Fabric keeps no username cache of its own; usercache.json is checked by the caller
    }

    @Override
    public boolean mayHaveItemStorage(ItemStack stack) {
        return false;
    }

    @Override
    @Nullable
    public ItemSlots itemStorage(ItemStack stack) {
        return null;
    }

    @Override
    @Nullable
    public ItemSlots blockStorage(ServerLevel level, BlockPos pos, BlockState state, BlockEntity blockEntity) {
        Storage<ItemVariant> storage = ItemStorage.SIDED.find(level, pos, state, blockEntity, null);
        if (storage == null) return null;
        if (storage instanceof SlottedStorage<ItemVariant> slotted) return new Slotted(slotted);
        return new Views(storage);
    }

    @Override
    @Nullable
    public ItemSlots entityStorage(Entity entity) {
        return null;
    }

    private static ItemStack toStack(StorageView<ItemVariant> view) {
        if (view.isResourceBlank() || view.getAmount() <= 0) return ItemStack.EMPTY;
        return view.getResource().toStack((int) Math.min(Integer.MAX_VALUE, view.getAmount()));
    }

    /** Extracts what the slot held and inserts the replacement, all-or-nothing. */
    private static boolean swap(StorageView<ItemVariant> view, Storage<ItemVariant> insertInto, ItemStack original,
                                ItemStack replacement) {
        try (Transaction tx = Transaction.openOuter()) {
            ItemVariant was = ItemVariant.of(original);
            if (view.extract(was, original.getCount(), tx) != original.getCount()) return false;
            if (!replacement.isEmpty()) {
                long in = insertInto.insert(ItemVariant.of(replacement), replacement.getCount(), tx);
                if (in != replacement.getCount()) return false;
            }
            tx.commit();
            return true;
        }
    }

    private record Slotted(SlottedStorage<ItemVariant> storage) implements ItemSlots {
        @Override
        public int size() {
            return storage.getSlotCount();
        }

        @Override
        public ItemStack get(int slot) {
            return toStack(storage.getSlot(slot));
        }

        @Override
        public boolean replace(int slot, ItemStack original, ItemStack replacement) {
            SingleSlotStorage<ItemVariant> s = storage.getSlot(slot);
            return swap(s, s, original, replacement);
        }
    }

    /** Non-slotted storage: a snapshot of its non-empty views. */
    private static final class Views implements ItemSlots {
        private final Storage<ItemVariant> storage;
        private final List<StorageView<ItemVariant>> views = new ArrayList<>();

        Views(Storage<ItemVariant> storage) {
            this.storage = storage;
            for (StorageView<ItemVariant> view : storage.nonEmptyViews()) views.add(view);
        }

        @Override
        public int size() {
            return views.size();
        }

        @Override
        public ItemStack get(int slot) {
            return toStack(views.get(slot));
        }

        @Override
        public boolean replace(int slot, ItemStack original, ItemStack replacement) {
            return swap(views.get(slot), storage, original, replacement);
        }
    }
}
