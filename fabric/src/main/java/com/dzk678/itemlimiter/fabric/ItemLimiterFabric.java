package com.dzk678.itemlimiter.fabric;

import com.dzk678.itemlimiter.ItemLimiter;
import com.dzk678.itemlimiter.advancement.ModTriggers;
import com.dzk678.itemlimiter.command.ItemLimitCommand;
import com.dzk678.itemlimiter.tracking.TrackingEvents;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.item.ItemEntity;

/**
 * Fabric entry point: registers the trigger and forwards Fabric API events to the common handlers.
 * <p>
 * Fabric cannot cancel an entity join, so a voided item entity is left with an empty stack, which
 * {@code ItemEntity#tick} discards on its next tick. Destruction by damage/despawn, container close, creative slot
 * edits, Curse of Vanishing, tool breakage and {@code /clear} are common mixins and work the same as on NeoForge.
 */
public final class ItemLimiterFabric implements ModInitializer {

    @Override
    public void onInitialize() {
        Registry.register(BuiltInRegistries.TRIGGER_TYPES, ModTriggers.OBTAINED_LIMITED_ITEM_ID, ModTriggers.OBTAINED_LIMITED_ITEM);
        ItemLimiter.init();

        ServerLifecycleEvents.SERVER_STARTING.register(TrackingEvents::onServerStarting);
        ServerLifecycleEvents.SERVER_STARTED.register(TrackingEvents::onServerStarted);
        ServerLifecycleEvents.SERVER_STOPPED.register(TrackingEvents::onServerStopped);
        CommandRegistrationCallback.EVENT.register((dispatcher, registries, environment) -> ItemLimitCommand.register(dispatcher));
        ServerTickEvents.END_SERVER_TICK.register(TrackingEvents::onServerTickEnd);
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> TrackingEvents.onPlayerLogin(handler.player));
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> TrackingEvents.onPlayerLogout(handler.player));
        ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> {
            if (entity instanceof ItemEntity item) TrackingEvents.onItemEntityJoin(item, level);
        });
        ServerEntityEvents.ENTITY_UNLOAD.register(TrackingEvents::onEntityLeave);
    }
}
