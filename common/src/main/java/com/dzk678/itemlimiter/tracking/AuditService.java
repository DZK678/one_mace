package com.dzk678.itemlimiter.tracking;

import com.dzk678.itemlimiter.ItemLimiter;
import com.dzk678.itemlimiter.config.LimiterConfig;
import com.dzk678.itemlimiter.data.ItemLimitSavedData;
import com.dzk678.itemlimiter.data.TrackedLocation;
import com.dzk678.itemlimiter.mixin.ChunkMapAccessor;
import com.dzk678.itemlimiter.platform.ItemSlots;
import com.dzk678.itemlimiter.platform.Services;
import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.Container;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.npc.InventoryCarrier;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.storage.LevelResource;

import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Deep reconciliation. Never runs per tick: only at server start, for one player on login/logout,
 * and on demand via {@code /itemlimit audit}.
 */
public final class AuditService {

    public record Report(int onlinePlayers, int offlinePlayers, int failedFiles, int chunks, int blockEntities,
                         int entities, ScanSession session, long millis) {}

    private AuditService() {}

    // ---------------------------------------------------------------- players

    /** Scans an online player's inventory, cursor, 2x2 grid and ender chest. */
    public static void scanPlayer(ServerPlayer p, ScanSession session, boolean asOffline) {
        boolean bypass = LimiterConfig.allowCreativeBypass() && p.isCreative();
        session.setPlayer(asOffline ? null : p, bypass);
        HolderLookup.Provider reg = p.registryAccess();
        DeepItemScanner.Visitor v = LimitManager.visitor(session);
        String name = p.getGameProfile().getName();
        TrackedLocation inv = asOffline ? TrackedLocation.offlinePlayer(p.getUUID(), name) : TrackedLocation.player(p);

        DeepItemScanner.scanContainer(p.getInventory(), inv, reg, v);
        ItemStack carried = DeepItemScanner.scanSingle(p.containerMenu.getCarried(), inv, reg, v);
        if (carried != null) p.containerMenu.setCarried(carried);
        DeepItemScanner.scanContainer(p.inventoryMenu.getCraftSlots(), inv, reg, v);
        DeepItemScanner.scanContainer(p.getEnderChestInventory(), TrackedLocation.enderChest(p.getUUID(), name), reg, v);
        session.setPlayer(null, false);
    }

    /** Login/logout: claim/void/dedupe this player's items only. Never frees anything (partial view). */
    public static ScanSession runForPlayer(ServerPlayer player, boolean asOffline) {
        ScanSession session = new ScanSession();
        scanPlayer(player, session, asOffline);
        return session;
    }

    // ---------------------------------------------------------------- full audit

    public static Report runFull(MinecraftServer server) {
        return run(server, null);
    }

    /**
     * Same sweep as {@link #runFull}, but only for one limited item (used by {@code /itemlimit set}): pre-existing
     * copies of it are stamped and registered up to the limit, untracked copies over the limit and duplicated copies
     * are removed, and ledger entries for copies that are gone are freed. Other items are not touched.
     */
    public static Report runForItem(MinecraftServer server, ResourceLocation item) {
        return run(server, item);
    }

    /**
     * Used by {@code /itemlimit remove} while the limit is still configured: removes the tracking UUID from every
     * reachable copy of {@code item} (online and offline players, loaded chunks), so a later {@code /itemlimit set}
     * finds plain, unindexed items. The ledger is not touched. Copies in unloaded chunks or in block entity NBT that
     * is only read (never rewritten) keep their UUID; {@link LimitManager#observe} treats those as unindexed.
     */
    public static Report stripForItem(MinecraftServer server, ResourceLocation item) {
        return run(server, item, true);
    }

    private static Report run(MinecraftServer server, @Nullable ResourceLocation onlyItem) {
        return run(server, onlyItem, false);
    }

    private static Report run(MinecraftServer server, @Nullable ResourceLocation onlyItem, boolean strip) {
        long start = System.currentTimeMillis();
        ScanSession session = new ScanSession();
        session.onlyItem = onlyItem;
        session.stripIds = strip;
        ItemLimitSavedData data = ItemLimitSavedData.get(server);

        Map<ResourceLocation, Integer> limits = LimiterConfig.limits();
        if (onlyItem == null) {
            // Limits removed from the config while the server was down: forget their ledgers.
            for (ResourceLocation item : data.trackedItems()) {
                if (!limits.containsKey(item)) data.clearItem(item);
            }
            limits.forEach(data::syncLimit);
        } else if (!strip) {
            Integer limit = limits.get(onlyItem);
            if (limit != null) data.syncLimit(onlyItem, limit);
        }

        // 1. Online players
        Set<UUID> online = new HashSet<>();
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            online.add(p.getUUID());
            scanPlayer(p, session, false);
        }

        // 2. Offline players (playerdata/*.dat)
        Set<UUID> failedOwners = new HashSet<>();
        int[] offline = {0};
        scanOfflinePlayers(server, session, online, failedOwners, offline);

        // 3. Loaded chunks: block entities, then entities
        int chunks = 0, blockEntities = 0, entities = 0;
        for (ServerLevel level : server.getAllLevels()) {
            for (ChunkHolder holder : ((ChunkMapAccessor) level.getChunkSource().chunkMap).itemlimiter$getChunks()) {
                ChunkAccess access = holder.getLatestChunk();
                if (!(access instanceof LevelChunk chunk)) continue;
                chunks++;
                for (BlockEntity be : List.copyOf(chunk.getBlockEntities().values())) {
                    blockEntities++;
                    scanBlockEntity(level, be, session);
                }
            }
            List<Entity> all = new ArrayList<>();
            level.getAllEntities().forEach(all::add);
            for (Entity e : all) {
                if (e instanceof Player || e.isRemoved()) continue;
                entities++;
                scanEntity(level, e, session);
            }
        }

        // 4. Reconcile: free UUIDs that are gone from places we fully inspected.
        for (ResourceLocation item : strip ? Set.<ResourceLocation>of() : data.trackedItems()) {
            if (onlyItem != null && !onlyItem.equals(item)) continue;
            for (var entry : List.copyOf(data.entries(item).entrySet())) {
                UUID id = entry.getKey();
                ItemLimitSavedData.Tracked t = entry.getValue();
                TrackedLocation loc = t.location();
                boolean covered = loc.coveredByFullAudit(server) && !(loc.isPlayerBound() && failedOwners.contains(loc.owner()));
                if (!covered) continue;
                if (!session.present.contains(id)) {
                    data.remove(id);
                    session.freed++;
                    ItemLimiter.LOGGER.info("[itemlimiter] Audit: {} id={} no longer exists (last seen {}); slot freed",
                            item, id, loc.describe().getString());
                } else {
                    int seen = session.seenCounts.getOrDefault(id, 0);
                    if (seen > 0 && seen < t.count() && !session.presenceOnlyIds.contains(id)) {
                        data.setCount(id, seen); // part of a stack was consumed
                        session.adjusted++;
                    }
                }
            }
        }
        data.setDirty();
        Report report = new Report(online.size(), offline[0], failedOwners.size(), chunks, blockEntities, entities,
                session, System.currentTimeMillis() - start);
        ItemLimiter.LOGGER.info("[itemlimiter] Audit{} finished in {} ms: {} online / {} offline players, {} chunks, {} block entities, "
                        + "{} entities; found={} registered={} voided={} duplicates={} freed={} adjusted={} stripped={}",
                (strip ? " (strip)" : "") + (onlyItem == null ? "" : " of " + onlyItem), report.millis(), report.onlinePlayers(), report.offlinePlayers(), chunks, blockEntities, entities,
                session.found, session.registered, session.voided, session.duplicatesRemoved, session.freed, session.adjusted,
                session.stripped);
        return report;
    }

    private static void scanOfflinePlayers(MinecraftServer server, ScanSession session, Set<UUID> online,
                                           Set<UUID> failedOwners, int[] counter) {
        Path dir = server.getWorldPath(LevelResource.PLAYER_DATA_DIR);
        if (!Files.isDirectory(dir)) return;
        HolderLookup.Provider reg = server.registryAccess();
        DeepItemScanner.Visitor v = LimitManager.visitor(session);
        // Singleplayer: the host's inventory lives in level.dat under the host's UUID. A playerdata file with the
        // host's name but another UUID is a leftover (e.g. copied from a multiplayer backup with online-mode UUIDs)
        // and must not be counted, or its items collide with the host's own copies.
        GameProfile host = server.isSingleplayer() ? server.getSingleplayerProfile() : null;
        try (DirectoryStream<Path> files = Files.newDirectoryStream(dir, "*.dat")) {
            for (Path file : files) {
                String fileName = file.getFileName().toString();
                UUID id;
                try {
                    id = UUID.fromString(fileName.substring(0, fileName.length() - 4));
                } catch (IllegalArgumentException e) {
                    continue;
                }
                if (online.contains(id)) continue;
                try {
                    CompoundTag tag = NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap());
                    String name = storedName(server, tag, id);
                    if (isStaleHostFile(host, id, name)) {
                        ItemLimiter.LOGGER.info("[itemlimiter] Skipping {}: stale player file of singleplayer host '{}' "
                                + "(host UUID is {})", file.getFileName(), name, host.getId());
                        continue;
                    }
                    counter[0]++;
                    tag = DataFixTypes.PLAYER.updateToCurrentVersion(server.getFixerUpper(), tag, NbtUtils.getDataVersion(tag, -1));
                    boolean changed = false;
                    for (String key : List.copyOf(tag.getAllKeys())) {
                        Tag child = tag.get(key);
                        if (!(child instanceof CompoundTag) && !(child instanceof net.minecraft.nbt.ListTag)) continue;
                        TrackedLocation loc = key.equals("EnderItems")
                                ? TrackedLocation.enderChest(id, name)
                                : TrackedLocation.offlinePlayer(id, name);
                        CompoundTag wrapper = new CompoundTag();
                        wrapper.put("v", child);
                        if (DeepItemScanner.scanNbt(wrapper, loc, reg, v)) {
                            changed = true;
                            if (wrapper.contains("v")) tag.put(key, wrapper.get("v"));
                            else tag.remove(key);
                        }
                    }
                    if (changed) writePlayerFile(file, NbtUtils.addCurrentDataVersion(tag));
                } catch (Exception ex) {
                    counter[0]++;
                    failedOwners.add(id);
                    ItemLimiter.LOGGER.warn("[itemlimiter] Could not audit player file {}", file, ex);
                }
            }
        } catch (IOException ex) {
            ItemLimiter.LOGGER.error("[itemlimiter] Could not list {}", dir, ex);
        }
    }

    private static void writePlayerFile(Path file, CompoundTag tag) throws IOException {
        Path tmp = file.resolveSibling(file.getFileName() + ".itemlimiter.tmp");
        NbtIo.writeCompressed(tag, tmp);
        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
    }

    /**
     * True for a {@code playerdata/*.dat} file that belongs to the singleplayer host's name under a different UUID.
     * The host's own UUID is never skipped here (while the host is online it is skipped as an online player anyway).
     */
    public static boolean isStaleHostFile(@Nullable GameProfile host, UUID fileOwner, @Nullable String storedName) {
        return host != null && host.getName() != null && storedName != null
                && !fileOwner.equals(host.getId()) && storedName.equalsIgnoreCase(host.getName());
    }

    /**
     * The player name for a playerdata file. Vanilla does not write names into player files, so this checks the
     * names other servers store there (Bukkit/Paper {@code bukkit.lastKnownName}), then the loader's username cache
     * (NeoForge {@code usernamecache.json}), then the server's profile cache ({@code usercache.json}).
     */
    @Nullable
    static String storedName(MinecraftServer server, CompoundTag tag, UUID id) {
        CompoundTag bukkit = tag.getCompound("bukkit");
        if (bukkit.contains("lastKnownName", Tag.TAG_STRING)) return bukkit.getString("lastKnownName");
        String cached = Services.PLATFORM.lastKnownUsername(id);
        if (cached != null) return cached;
        var cache = server.getProfileCache();
        return cache == null ? null : cache.get(id).map(GameProfile::getName).orElse(null);
    }

    // ---------------------------------------------------------------- world

    static void scanBlockEntity(ServerLevel level, BlockEntity be, ScanSession session) {
        HolderLookup.Provider reg = level.registryAccess();
        DeepItemScanner.Visitor v = LimitManager.visitor(session);
        BlockPos pos = be.getBlockPos();
        ResourceLocation type = BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(be.getType());
        TrackedLocation loc = TrackedLocation.container(level, pos, type == null ? "?" : type.toString());
        if (be instanceof Container container) {
            DeepItemScanner.scanContainer(container, loc, reg, v);
            return;
        }
        ItemSlots slots = Services.PLATFORM.blockStorage(level, pos, be.getBlockState(), be);
        if (slots != null) {
            DeepItemScanner.scanSlots(slots, loc, reg, v);
        }
        // Items not exposed through Container/capability (e.g. Create belts, displays): presence-only NBT pass,
        // so such items are not wrongly freed. Never rewritten - arbitrary block entity NBT is not safe to edit.
        CompoundTag nbt;
        try {
            nbt = be.saveWithoutMetadata(reg);
        } catch (Exception ex) {
            return;
        }
        session.presenceOnly = true;
        try {
            DeepItemScanner.scanNbt(nbt, loc, reg, v);
        } finally {
            session.presenceOnly = false;
        }
    }

    static void scanEntity(ServerLevel level, Entity e, ScanSession session) {
        HolderLookup.Provider reg = level.registryAccess();
        DeepItemScanner.Visitor v = LimitManager.visitor(session);
        BlockPos pos = e.blockPosition();
        if (e instanceof ItemEntity item) {
            ItemStack r = DeepItemScanner.scanSingle(item.getItem(), TrackedLocation.dropped(level, pos), reg, v);
            if (r != null) {
                if (r.isEmpty()) item.discard();
                else item.setItem(r);
            }
            return;
        }
        ResourceLocation typeId = BuiltInRegistries.ENTITY_TYPE.getKey(e.getType());
        TrackedLocation loc = TrackedLocation.entity(level, pos, typeId.toString());
        boolean handled = false;
        if (e instanceof ItemFrame frame) {
            handled = true;
            ItemStack r = DeepItemScanner.scanSingle(frame.getItem(), loc, reg, v);
            if (r != null) frame.setItem(r, false);
        }
        if (e instanceof Container container) {
            handled = true;
            DeepItemScanner.scanContainer(container, loc, reg, v);
        }
        if (e instanceof InventoryCarrier carrier) {
            handled = true;
            DeepItemScanner.scanContainer(carrier.getInventory(), loc, reg, v);
        }
        if (e instanceof LivingEntity living) {
            handled = true;
            for (EquipmentSlot slot : EquipmentSlot.values()) {
                ItemStack r = DeepItemScanner.scanSingle(living.getItemBySlot(slot), loc, reg, v);
                if (r != null) living.setItemSlot(slot, r);
            }
        }
        if (!handled) {
            ItemSlots slots = Services.PLATFORM.entityStorage(e);
            if (slots != null) DeepItemScanner.scanSlots(slots, loc, reg, v);
        }
    }
}
