package com.dzk678.itemlimiter.platform;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.UUID;

/**
 * The few calls that differ between NeoForge and Fabric. Implemented once per loader and found with
 * {@link java.util.ServiceLoader} ({@code META-INF/services/com.dzk678.itemlimiter.platform.PlatformHelper}).
 */
public interface PlatformHelper {

    /** "NeoForge" or "Fabric", for logs. */
    String loaderName();

    /** The game's {@code config/} directory. */
    Path configDir();

    boolean isModLoaded(String modId);

    /** Last known name for a player UUID from a loader-maintained cache, if the loader keeps one. */
    @Nullable
    String lastKnownUsername(UUID player);

    /**
     * Cheap test: might this stack expose a loader item-storage (e.g. a backpack whose contents live outside the
     * stack's components)? Must not allocate much: it runs for every scanned stack.
     */
    boolean mayHaveItemStorage(ItemStack stack);

    /** Item storage exposed by a stack (NeoForge {@code IItemHandler} capability), or null. */
    @Nullable
    ItemSlots itemStorage(ItemStack stack);

    /** Item storage of a block that is not a vanilla {@code Container} (NeoForge capability / Fabric Transfer API). */
    @Nullable
    ItemSlots blockStorage(ServerLevel level, BlockPos pos, BlockState state, BlockEntity blockEntity);

    /** Item storage of an entity that is not a vanilla container/inventory carrier, or null. */
    @Nullable
    ItemSlots entityStorage(Entity entity);
}
