package com.dzk678.itemlimiter.neoforge;

import com.dzk678.itemlimiter.ItemLimiter;
import com.dzk678.itemlimiter.advancement.ModTriggers;
import com.dzk678.itemlimiter.command.ItemLimitCommand;
import com.dzk678.itemlimiter.tracking.TrackingEvents;
import net.minecraft.advancements.CriterionTrigger;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStartingEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.registries.DeferredRegister;

/** NeoForge entry point: registers the trigger and forwards NeoForge events to the common handlers. */
@Mod(ItemLimiter.MOD_ID)
public final class ItemLimiterNeoForge {
    private static final DeferredRegister<CriterionTrigger<?>> TRIGGERS =
            DeferredRegister.create(Registries.TRIGGER_TYPE, ItemLimiter.MOD_ID);

    static {
        TRIGGERS.register(ModTriggers.OBTAINED_LIMITED_ITEM_ID.getPath(), () -> ModTriggers.OBTAINED_LIMITED_ITEM);
    }

    public ItemLimiterNeoForge(IEventBus modBus, ModContainer container) {
        TRIGGERS.register(modBus);
        ItemLimiter.init();

        IEventBus bus = NeoForge.EVENT_BUS;
        bus.addListener((ServerStartingEvent e) -> TrackingEvents.onServerStarting(e.getServer()));
        bus.addListener((ServerStartedEvent e) -> TrackingEvents.onServerStarted(e.getServer()));
        bus.addListener((ServerStoppedEvent e) -> TrackingEvents.onServerStopped(e.getServer()));
        bus.addListener((RegisterCommandsEvent e) -> ItemLimitCommand.register(e.getDispatcher()));
        bus.addListener((ServerTickEvent.Post e) -> TrackingEvents.onServerTickEnd(e.getServer()));
        bus.addListener((PlayerEvent.PlayerLoggedInEvent e) -> {
            if (e.getEntity() instanceof ServerPlayer player) TrackingEvents.onPlayerLogin(player);
        });
        bus.addListener((PlayerEvent.PlayerLoggedOutEvent e) -> {
            if (e.getEntity() instanceof ServerPlayer player) TrackingEvents.onPlayerLogout(player);
        });
        bus.addListener(ItemLimiterNeoForge::onEntityJoin);
        bus.addListener((EntityLeaveLevelEvent e) -> {
            if (e.getLevel() instanceof ServerLevel level) TrackingEvents.onEntityLeave(e.getEntity(), level);
        });
    }

    private static void onEntityJoin(EntityJoinLevelEvent event) {
        if (!(event.getEntity() instanceof ItemEntity item) || !(event.getLevel() instanceof ServerLevel level)) return;
        // A voided fresh spawn is cancelled; one loaded from disk is left empty and removed by ItemEntity#tick.
        if (TrackingEvents.onItemEntityJoin(item, level) == TrackingEvents.JoinResult.VOIDED && !event.loadedFromDisk()) {
            event.setCanceled(true);
        }
    }
}
