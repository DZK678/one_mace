package com.dzk678.itemlimiter.tracking;

import com.dzk678.itemlimiter.ItemLimiter;
import com.dzk678.itemlimiter.advancement.ModTriggers;
import com.dzk678.itemlimiter.config.LimiterConfig;
import com.dzk678.itemlimiter.data.ItemLimitSavedData;
import com.dzk678.itemlimiter.data.TrackedLocation;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Central policy: every crafting guard, sighting and destruction goes through here, and every check is an
 * O(1) lookup in {@link ItemLimitSavedData}. All methods must be called on the server thread.
 */
public final class LimitManager {
    private static final long MESSAGE_COOLDOWN_TICKS = 40;
    private static final Map<UUID, Long> LAST_MESSAGE = new HashMap<>();
    @Nullable
    private static MinecraftServer server;

    private LimitManager() {}

    // ---------------------------------------------------------------- lifecycle

    /**
     * Earliest server hook. On Fabric ({@code SERVER_STARTING}) the levels do not exist yet, so the ledger is not
     * touched here: {@link AuditService#runFull}, run once the server has started, syncs the limits into it.
     */
    public static void onServerStarting(MinecraftServer s) {
        server = s;
        LimiterConfig.resolve(); // modded items are registered by now
    }

    public static void onServerStopped() {
        server = null;
        LAST_MESSAGE.clear();
    }

    @Nullable
    public static MinecraftServer server() {
        return server;
    }

    public static ItemLimitSavedData data() {
        if (server == null) throw new IllegalStateException("Item limiter used without a running server");
        return ItemLimitSavedData.get(server);
    }

    /**
     * True only on the logical server's own thread. {@code Recipe#assemble} has no Level parameter and is also
     * called client-side (recipe book, JEI/EMI/REI). In singleplayer the integrated server shares this JVM (and this
     * static field) with the client, so the thread check is what keeps client-side calls out. Loader-neutral: the
     * server reference is set by the server start/stop hooks of whichever loader is running.
     */
    public static boolean onLogicalServerThread() {
        MinecraftServer s = server;
        return s != null && s.isSameThread();
    }

    // ---------------------------------------------------------------- O(1) checks

    /**
     * Strict threshold: creating {@code count} more items is refused only if it would push the world total
     * <em>past</em> the limit ({@code active + count > limit}). At {@code 0 / 1} one more mace is allowed.
     */
    public static boolean wouldExceed(Item item, int count) {
        int limit = LimiterConfig.limitOf(item);
        if (limit < 0 || server == null) return false;
        return data().activeCount(TrackingIds.key(item)) + count > limit;
    }

    public static boolean canCreate(Item item, int count) {
        return !wouldExceed(item, count);
    }

    public static boolean isRegistered(ItemStack stack) {
        UUID id = TrackingIds.get(stack);
        return id != null && server != null && data().get(id) != null;
    }

    // ---------------------------------------------------------------- crafting

    /**
     * {@code ShapedRecipe/ShapelessRecipe#assemble} result guard: EMPTY when one more would exceed the limit.
     * {@code assemble} has no Level parameter and also runs client-side (recipe book, JEI/EMI/REI), so it only acts on
     * the logical server thread.
     */
    public static ItemStack guardAssembledResult(ItemStack result) {
        if (result.isEmpty() || !LimiterConfig.isLimited(result.getItem()) || !onLogicalServerThread()) return result;
        return wouldExceed(result.getItem(), result.getCount()) ? ItemStack.EMPTY : result;
    }

    /** Puts a fresh, not-yet-registered UUID on a crafting preview so the copy the player takes carries it. */
    public static void stampPreview(ItemStack preview) {
        if (!preview.isEmpty() && LimiterConfig.isLimited(preview.getItem()) && TrackingIds.get(preview) == null) {
            TrackingIds.set(preview, UUID.randomUUID());
        }
    }

    /**
     * Registers a freshly crafted stack (stamping it if needed).
     *
     * @param who shown in the broadcast alert, e.g. the player's name or "Crafter at x y z"
     * @return false if the world limit does not allow it
     */
    public static boolean registerCrafted(ItemStack stack, Item item, int count, TrackedLocation loc,
                                          @Nullable ServerPlayer crafter, Component who) {
        if (server == null || !LimiterConfig.isLimited(item) || count <= 0) return true;
        ItemLimitSavedData data = data();
        UUID id = TrackingIds.get(stack);
        if (id != null && data.get(id) != null) return true; // already counted
        if (wouldExceed(item, count)) return false;
        if (id == null) {
            id = UUID.randomUUID();
            TrackingIds.set(stack, id);
        }
        ResourceLocation key = TrackingIds.key(item);
        data.register(key, id, count, loc, server.overworld().getGameTime());
        int active = data.activeCount(key);
        int limit = LimiterConfig.limitOf(item);
        ItemLimiter.LOGGER.info("[itemlimiter] {} crafted {} x{} ({}/{}) id={}", who.getString(), key, count, active, limit, id);
        if (LimiterConfig.broadcastCraftAlert()) {
            server.getPlayerList().broadcastSystemMessage(Component.translatable("itemlimiter.alert.crafted",
                    who, new ItemStack(item).getHoverName(), active, limit).withStyle(ChatFormatting.GOLD), false);
        }
        if (crafter != null) triggerAdvancement(crafter, stack);
        return true;
    }

    // ---------------------------------------------------------------- sightings (failsafe guard + audits)

    /** Builds a scanner visitor bound to a session. */
    public static DeepItemScanner.Visitor visitor(ScanSession session) {
        return (stack, where) -> observe(stack, where, session);
    }

    /**
     * Applies the limiter policy to one limited stack found somewhere. May mutate it in place.
     * <ul>
     *   <li>registered UUID: update last-seen; if more items carry this UUID than recorded, void the excess (dupe);</li>
     *   <li>no UUID / unknown UUID: register it if the limit has room, otherwise void it (failsafe guard),
     *       unless creative bypass applies. A UUID that was unknown when this sweep first saw it stays "unknown"
     *       for further copies, which get fresh UUIDs instead of being treated as duplicates;</li>
     *   <li>strip mode ({@code /itemlimit remove}): remove the tracking UUID.</li>
     * </ul>
     */
    public static boolean observe(ItemStack stack, TrackedLocation where, ScanSession session) {
        if (server == null) return false;
        Item item = stack.getItem();
        int limit = LimiterConfig.limitOf(item);
        if (limit < 0) return false;
        ItemLimitSavedData data = data();
        ResourceLocation key = TrackingIds.key(item);
        if (session.onlyItem != null && !session.onlyItem.equals(key)) return false;
        long now = server.overworld().getGameTime();
        UUID id = TrackingIds.get(stack);
        session.found++;

        if (session.stripIds) {
            if (id == null || session.presenceOnly) return false; // presence-only NBT is never rewritten
            TrackingIds.clear(stack);
            session.stripped += stack.getCount();
            return true;
        }

        if (session.presenceOnly) {
            if (id != null && key.equals(data.itemOf(id))) {
                session.present.add(id);
                session.presenceOnlyIds.add(id);
                data.touch(id, where, now);
            }
            return false;
        }

        if (id != null && key.equals(data.itemOf(id)) && !session.claimedUnindexed.contains(id)) {
            ItemLimitSavedData.Tracked tracked = data.get(id);
            data.touch(id, where, now);
            session.present.add(id);
            int seen = session.seenCounts.merge(id, stack.getCount(), Integer::sum);
            if (seen > tracked.count() && !session.bypass) {
                int excess = Math.min(seen - tracked.count(), stack.getCount());
                stack.shrink(excess);
                session.seenCounts.merge(id, -excess, Integer::sum);
                session.duplicatesRemoved += excess;
                ItemLimiter.LOGGER.warn("[itemlimiter] Removed {} duplicated {} (id {}) at {}", excess, key, id, where.describe().getString());
                notifyPlayer(session.player, Component.translatable("itemlimiter.message.duplicate", new ItemStack(item).getHoverName()));
                return true;
            }
            if (session.player != null && where.kind() == TrackedLocation.Kind.ONLINE_PLAYER) {
                triggerAdvancement(session.player, stack);
            }
            return false;
        }

        // Untracked (never stamped, stamp from another world, or freed earlier).
        if (session.bypass) return false;
        boolean changed = false;
        int room = limit - data.activeCount(key);
        if (room <= 0) {
            session.voided += stack.getCount();
            ItemLimiter.LOGGER.info("[itemlimiter] Voided {} x{} over the world limit at {}", key, stack.getCount(), where.describe().getString());
            notifyPlayer(session.player, Component.translatable("itemlimiter.message.voided", new ItemStack(item).getHoverName(), limit));
            stack.setCount(0);
            return true;
        }
        if (stack.getCount() > room) {
            session.voided += stack.getCount() - room;
            notifyPlayer(session.player, Component.translatable("itemlimiter.message.voided", new ItemStack(item).getHoverName(), limit));
            stack.setCount(room);
            changed = true;
        }
        // An unregistered UUID is kept (e.g. a creative move re-claims the same item), but only for its first copy:
        // further copies sharing it are other unindexed items, not duplicates of a tracked one.
        UUID newId = id != null && data.get(id) == null ? id : UUID.randomUUID();
        if (newId.equals(id)) {
            session.claimedUnindexed.add(id);
        } else {
            TrackingIds.set(stack, newId);
            changed = true;
        }
        data.register(key, newId, stack.getCount(), where, now);
        session.registered++;
        session.present.add(newId);
        session.seenCounts.merge(newId, stack.getCount(), Integer::sum);
        ItemLimiter.LOGGER.info("[itemlimiter] Registered {} x{} ({}/{}) id={} at {}", key, stack.getCount(),
                data.activeCount(key), limit, newId, where.describe().getString());
        if (session.player != null && where.kind() == TrackedLocation.Kind.ONLINE_PLAYER) {
            triggerAdvancement(session.player, stack);
        }
        return changed;
    }

    // ---------------------------------------------------------------- destruction

    /**
     * Frees every tracked UUID in a destroyed stack, including items nested inside shulker boxes,
     * bundles and backpacks. The stack itself is not modified.
     */
    public static void onDestroyed(ItemStack stack, String cause) {
        if (server == null || !DeepItemScanner.mayContainLimited(stack)) return;
        ItemLimitSavedData data = data();
        DeepItemScanner.scan(stack.copy(), TrackedLocation.UNKNOWN, server.registryAccess(), (found, where) -> {
            UUID id = TrackingIds.get(found);
            if (id != null && data.get(id) != null) {
                data.decrement(id, found.getCount());
                ItemLimiter.LOGGER.info("[itemlimiter] {} x{} (id {}) destroyed by {}; slot freed",
                        TrackingIds.key(found.getItem()), found.getCount(), id, cause);
            }
            return false;
        });
    }

    /** Counts tracked UUIDs in a stack (deep) without modifying it. Used for before/after diffs such as /clear. */
    public static void countInto(ItemStack stack, Map<UUID, Integer> out) {
        if (server == null || !DeepItemScanner.mayContainLimited(stack)) return;
        DeepItemScanner.scan(stack.copy(), TrackedLocation.UNKNOWN, server.registryAccess(), (found, where) -> {
            UUID id = TrackingIds.get(found);
            if (id != null) out.merge(id, found.getCount(), Integer::sum);
            return false;
        });
    }

    // ---------------------------------------------------------------- creative inventory

    /**
     * A creative-mode client is about to overwrite inventory slot contents ({@code ServerboundSetCreativeModeSlotPacket}).
     * The creative screen deletes items (trash slot, "destroy all", picking up and never placing) only by sending an
     * empty or different stack, so every tracked UUID present in the slot's previous contents (deep: shulker boxes,
     * bundles) and not carried over into {@code incoming} is freed right away. Items that reappear later (the client
     * moved them) are re-claimed by {@link #afterCreativeSlotChange}.
     * <p>
     * Then creative clones (middle-click copies the stack, tracking UUID included) are resolved, see
     * {@link #resolveCreativeClones}. {@code incoming} may be modified in place.
     *
     * @return true if {@code incoming} was changed, so the client's copy of the inventory is stale
     */
    public static boolean beforeCreativeSlotChange(ServerPlayer player, int slotNum, ItemStack incoming) {
        if (server == null) return false;
        ItemStack previous = player.inventoryMenu.getSlot(slotNum).getItem();
        if (DeepItemScanner.mayContainLimited(previous)) {
            Map<UUID, Integer> before = new HashMap<>();
            countInto(previous, before);
            if (!before.isEmpty()) {
                Map<UUID, Integer> after = new HashMap<>();
                countInto(incoming, after);
                ItemLimitSavedData data = data();
                before.forEach((id, n) -> {
                    int removed = n - after.getOrDefault(id, 0);
                    if (removed > 0 && data.get(id) != null) {
                        data.decrement(id, removed);
                        ItemLimiter.LOGGER.info("[itemlimiter] {} removed {} tracked item(s) (id {}) in creative mode; slot freed",
                                player.getGameProfile().getName(), removed, id);
                    }
                });
            }
        }
        return resolveCreativeClones(player, slotNum, incoming);
    }

    /**
     * A stack written by a creative client that carries a still-registered UUID, while the player's other slots
     * (cursor, 2x2 grid and ender chest included; the overwritten slot excluded) already hold as many items with that
     * UUID as the ledger records, is a clone. While {@code active < limit} the cloned items are registered under a fresh
     * UUID (or, when the stack also holds legitimate items of a shared stackable UUID, that UUID's count is raised);
     * past the limit exactly the cloned items are removed from {@code incoming}, never the original.
     * Skipped under creative bypass, which never dedupes.
     */
    private static boolean resolveCreativeClones(ServerPlayer player, int slotNum, ItemStack incoming) {
        if (!DeepItemScanner.mayContainLimited(incoming)) return false;
        if (LimiterConfig.allowCreativeBypass() && player.isCreative()) return false;
        Map<UUID, Integer> incomingIds = new HashMap<>();
        countInto(incoming, incomingIds);
        ItemLimitSavedData data = data();
        // allowance = how many more items carrying each UUID the ledger accounts for
        Map<UUID, Integer> allowance = new HashMap<>();
        for (UUID id : incomingIds.keySet()) {
            ItemLimitSavedData.Tracked t = data.get(id);
            if (t != null) allowance.put(id, t.count());
        }
        if (allowance.isEmpty()) return false;
        Map<UUID, Integer> elsewhere = new HashMap<>();
        for (int i = 0; i < player.inventoryMenu.slots.size(); i++) {
            if (i != slotNum) countInto(player.inventoryMenu.getSlot(i).getItem(), elsewhere);
        }
        countInto(player.inventoryMenu.getCarried(), elsewhere);
        for (int i = 0; i < player.getEnderChestInventory().getContainerSize(); i++) {
            countInto(player.getEnderChestInventory().getItem(i), elsewhere);
        }
        allowance.replaceAll((id, n) -> n - elsewhere.getOrDefault(id, 0));

        TrackedLocation loc = TrackedLocation.player(player);
        long now = server.overworld().getGameTime();
        Item[] dropped = {null};
        boolean changed = DeepItemScanner.scan(incoming, loc, server.registryAccess(), (stack, where) -> {
            UUID id = TrackingIds.get(stack);
            Integer left = id == null ? null : allowance.get(id);
            Item item = stack.getItem();
            ResourceLocation key = TrackingIds.key(item);
            int limit = LimiterConfig.limitOf(item);
            if (left == null || limit < 0 || !key.equals(data.itemOf(id))) return false;
            int legit = Math.min(stack.getCount(), Math.max(0, left));
            allowance.put(id, left - legit);
            int cloned = stack.getCount() - legit;
            if (cloned <= 0) return false;
            int room = Math.max(0, limit - data.activeCount(key));
            int keep = Math.min(cloned, room);
            if (cloned > keep) {
                stack.shrink(cloned - keep);
                dropped[0] = item;
                ItemLimiter.LOGGER.warn("[itemlimiter] Removed {} creative clone(s) of {} (id {}) from {}: limit reached",
                        cloned - keep, key, id, player.getGameProfile().getName());
            }
            if (keep > 0) {
                UUID newId = id;
                if (legit == 0) {
                    newId = UUID.randomUUID();
                    TrackingIds.set(stack, newId);
                    data.register(key, newId, keep, where, now);
                } else {
                    data.setCount(id, data.get(id).count() + keep);
                }
                ItemLimiter.LOGGER.info("[itemlimiter] {} cloned {} x{} in creative mode ({}/{}) id={}",
                        player.getGameProfile().getName(), key, keep, data.activeCount(key), limit, newId);
                triggerAdvancement(player, stack);
            }
            return true;
        });
        if (dropped[0] != null) {
            notifyPlayer(player, Component.translatable("itemlimiter.message.duplicate", new ItemStack(dropped[0]).getHoverName()));
        }
        return changed;
    }

    /**
     * After a creative slot write: re-check the player's items at once (re-claim moved items, void dupes).
     *
     * @return true if the check changed the player's items (voided an excess or duplicated copy, or stamped a new
     *         UUID), so the client's copy of the inventory is stale and must be re-sent
     */
    public static boolean afterCreativeSlotChange(ServerPlayer player) {
        if (server == null || !LimiterConfig.hasAnyLimits()) return false;
        ScanSession s = AuditService.runForPlayer(player, false);
        return s.voided > 0 || s.duplicatesRemoved > 0 || s.registered > 0;
    }

    // ---------------------------------------------------------------- feedback

    public static void notifyPlayer(@Nullable ServerPlayer player, Component message) {
        if (player == null || server == null) return;
        long now = server.overworld().getGameTime();
        Long last = LAST_MESSAGE.get(player.getUUID());
        if (last != null && now - last < MESSAGE_COOLDOWN_TICKS && now >= last) return;
        LAST_MESSAGE.put(player.getUUID(), now);
        player.sendSystemMessage(message.copy().withStyle(ChatFormatting.RED));
    }

    public static void triggerAdvancement(ServerPlayer player, ItemStack stack) {
        if (LimiterConfig.enableAdvancement()) {
            ModTriggers.OBTAINED_LIMITED_ITEM.trigger(player, stack);
        }
    }
}
