package com.dzk678.itemlimiter.neoforge;

import com.dzk678.itemlimiter.platform.ItemSlots;
import com.dzk678.itemlimiter.platform.PlatformHelper;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.fml.loading.LoadingModList;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.common.UsernameCache;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.IItemHandlerModifiable;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.UUID;

/** NeoForge: config dir from FML, item storage through the {@code ItemHandler} capabilities. */
public final class NeoForgePlatformHelper implements PlatformHelper {

    @Override
    public String loaderName() {
        return "NeoForge";
    }

    @Override
    public Path configDir() {
        return FMLPaths.CONFIGDIR.get();
    }

    @Override
    public boolean isModLoaded(String modId) {
        ModList mods = ModList.get();
        if (mods != null) return mods.isLoaded(modId);
        LoadingModList loading = LoadingModList.get();
        return loading != null && loading.getModFileById(modId) != null;
    }

    @Override
    @Nullable
    public String lastKnownUsername(UUID player) {
        return UsernameCache.getLastKnownUsername(player);
    }

    @Override
    public boolean mayHaveItemStorage(ItemStack stack) {
        return stack.getCapability(Capabilities.ItemHandler.ITEM) != null;
    }

    @Override
    @Nullable
    public ItemSlots itemStorage(ItemStack stack) {
        return wrap(stack.getCapability(Capabilities.ItemHandler.ITEM));
    }

    @Override
    @Nullable
    public ItemSlots blockStorage(ServerLevel level, BlockPos pos, BlockState state, BlockEntity blockEntity) {
        return wrap(level.getCapability(Capabilities.ItemHandler.BLOCK, pos, state, blockEntity, null));
    }

    @Override
    @Nullable
    public ItemSlots entityStorage(Entity entity) {
        return wrap(entity.getCapability(Capabilities.ItemHandler.ENTITY, null));
    }

    @Nullable
    private static ItemSlots wrap(@Nullable IItemHandler handler) {
        return handler == null ? null : new HandlerSlots(handler);
    }

    private record HandlerSlots(IItemHandler handler) implements ItemSlots {
        @Override
        public int size() {
            return handler.getSlots();
        }

        @Override
        public ItemStack get(int slot) {
            return handler.getStackInSlot(slot);
        }

        @Override
        public boolean replace(int slot, ItemStack original, ItemStack replacement) {
            if (handler instanceof IItemHandlerModifiable modifiable) {
                modifiable.setStackInSlot(slot, replacement);
                return true;
            }
            handler.extractItem(slot, original.getCount(), false);
            return replacement.isEmpty() || handler.insertItem(slot, replacement, false).isEmpty();
        }
    }
}
