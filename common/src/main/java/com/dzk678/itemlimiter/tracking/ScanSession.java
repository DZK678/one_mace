package com.dzk678.itemlimiter.tracking;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * State for one sweep (a player inventory check, one dropped item, or a full audit).
 * <p>
 * {@link #seenCounts} sums items per tracking UUID across everything seen in this sweep, so a stack
 * that was legitimately split (both halves share a UUID) is only treated as duplicated when the
 * combined count exceeds what the ledger recorded for that UUID.
 */
public final class ScanSession {
    /** The player whose items are being scanned (for messages, advancement and creative bypass), if any. */
    @Nullable
    ServerPlayer player;
    /** Creative-bypass in effect for the stacks currently being scanned. */
    boolean bypass;
    /** Presence-only mode: record which UUIDs exist but never claim/void/count (used for raw block-entity NBT). */
    boolean presenceOnly;
    /** When set, only this item is examined; stacks of every other limited item are left alone. */
    @Nullable
    ResourceLocation onlyItem;

    final Map<UUID, Integer> seenCounts = new HashMap<>();
    final Set<UUID> present = new HashSet<>();
    final Set<UUID> presenceOnlyIds = new HashSet<>();

    public int found, registered, voided, duplicatesRemoved, freed, adjusted;

    public ScanSession() {}

    public ScanSession(@Nullable ServerPlayer player, boolean bypass) {
        this.player = player;
        this.bypass = bypass;
    }

    public void setPlayer(@Nullable ServerPlayer player, boolean bypass) {
        this.player = player;
        this.bypass = bypass;
    }
}
