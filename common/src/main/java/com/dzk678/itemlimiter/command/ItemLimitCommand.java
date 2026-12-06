package com.dzk678.itemlimiter.command;

import com.dzk678.itemlimiter.config.LimiterConfig;
import com.dzk678.itemlimiter.data.ItemLimitSavedData;
import com.dzk678.itemlimiter.tracking.AuditService;
import com.dzk678.itemlimiter.tracking.ScanSession;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.DynamicCommandExceptionType;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.Map;
import java.util.UUID;

/** {@code /itemlimit set|remove|info|audit|advancement} (permission level 2). Registered by each loader entry point. */
public final class ItemLimitCommand {
    private static final int INFO_MAX_LINES = 25;

    private static final DynamicCommandExceptionType UNKNOWN_ITEM = new DynamicCommandExceptionType(
            id -> Component.translatable("itemlimiter.command.unknown_item", String.valueOf(id)));
    private static final DynamicCommandExceptionType NOT_LIMITED = new DynamicCommandExceptionType(
            id -> Component.translatable("itemlimiter.command.not_limited", String.valueOf(id)));

    private static final SuggestionProvider<CommandSourceStack> ALL_ITEMS =
            (ctx, builder) -> SharedSuggestionProvider.suggestResource(BuiltInRegistries.ITEM.keySet(), builder);
    private static final SuggestionProvider<CommandSourceStack> LIMITED_ITEMS =
            (ctx, builder) -> SharedSuggestionProvider.suggestResource(LimiterConfig.limits().keySet(), builder);

    private ItemLimitCommand() {}

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("itemlimit")
                .requires(src -> src.hasPermission(Commands.LEVEL_GAMEMASTERS))
                .then(Commands.literal("set")
                        .then(Commands.argument("item", ResourceLocationArgument.id()).suggests(ALL_ITEMS)
                                .then(Commands.argument("max_count", IntegerArgumentType.integer(0))
                                        .executes(ItemLimitCommand::set))))
                .then(Commands.literal("remove")
                        .then(Commands.argument("item", ResourceLocationArgument.id()).suggests(LIMITED_ITEMS)
                                .executes(ItemLimitCommand::remove)))
                .then(Commands.literal("info")
                        .then(Commands.argument("item", ResourceLocationArgument.id()).suggests(LIMITED_ITEMS)
                                .executes(ItemLimitCommand::info)))
                .then(Commands.literal("audit")
                        .executes(ItemLimitCommand::audit))
                .then(Commands.literal("advancement")
                        .then(Commands.argument("enabled", BoolArgumentType.bool())
                                .executes(ItemLimitCommand::advancement))));
    }

    private static Item item(CommandContext<CommandSourceStack> ctx, ResourceLocation id) throws CommandSyntaxException {
        return BuiltInRegistries.ITEM.getOptional(id).orElseThrow(() -> UNKNOWN_ITEM.create(id));
    }

    private static int set(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ResourceLocation id = ResourceLocationArgument.getId(ctx, "item");
        Item item = item(ctx, id);
        int max = IntegerArgumentType.getInteger(ctx, "max_count");
        LimiterConfig.setLimit(id, max);
        MinecraftServer server = ctx.getSource().getServer();
        ItemLimitSavedData data = ItemLimitSavedData.get(server);
        data.syncLimit(id, max);
        // Copies that existed before the limit (never stamped) are claimed or removed right away, so the reported
        // count is the real one rather than 0 until the next audit.
        ScanSession s = AuditService.runForItem(server, id).session();
        int active = data.activeCount(id);
        ctx.getSource().sendSuccess(() -> Component.translatable("itemlimiter.command.set",
                new ItemStack(item).getHoverName(), max, active), true);
        if (s.registered > 0 || s.voided > 0 || s.duplicatesRemoved > 0 || s.freed > 0) {
            ctx.getSource().sendSuccess(() -> Component.translatable("itemlimiter.command.set.audit",
                    s.registered, s.voided, s.duplicatesRemoved, s.freed).withStyle(ChatFormatting.GRAY), true);
        }
        if (active > max) {
            ctx.getSource().sendSuccess(() -> Component.translatable("itemlimiter.command.set.over", active, max)
                    .withStyle(ChatFormatting.YELLOW), false);
        }
        return max;
    }

    private static int remove(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ResourceLocation id = ResourceLocationArgument.getId(ctx, "item");
        if (!LimiterConfig.limits().containsKey(id)) throw NOT_LIMITED.create(id);
        MinecraftServer server = ctx.getSource().getServer();
        // Strip the tracking UUIDs while the item still counts as limited (the scanner only visits limited items), so
        // re-adding a limit later starts from plain items instead of stale UUIDs that look like duplicates.
        ScanSession s = AuditService.stripForItem(server, id).session();
        LimiterConfig.removeLimit(id);
        ItemLimitSavedData.get(server).clearItem(id);
        ctx.getSource().sendSuccess(() -> Component.translatable("itemlimiter.command.remove", id.toString()), true);
        if (s.stripped > 0) {
            ctx.getSource().sendSuccess(() -> Component.translatable("itemlimiter.command.remove.stripped", s.stripped)
                    .withStyle(ChatFormatting.GRAY), true);
        }
        return 1;
    }

    private static int info(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ResourceLocation id = ResourceLocationArgument.getId(ctx, "item");
        Integer limit = LimiterConfig.limits().get(id);
        if (limit == null) throw NOT_LIMITED.create(id);
        CommandSourceStack src = ctx.getSource();
        ItemLimitSavedData data = ItemLimitSavedData.get(src.getServer());
        Map<UUID, ItemLimitSavedData.Tracked> entries = data.entries(id);
        int active = data.activeCount(id);
        src.sendSuccess(() -> Component.translatable("itemlimiter.command.info.header", id.toString(), active, limit)
                .withStyle(ChatFormatting.GOLD), false);
        if (entries.isEmpty()) {
            src.sendSuccess(() -> Component.translatable("itemlimiter.command.info.none").withStyle(ChatFormatting.GRAY), false);
            return active;
        }
        long now = src.getServer().overworld().getGameTime();
        int shown = 0;
        for (Map.Entry<UUID, ItemLimitSavedData.Tracked> e : entries.entrySet()) {
            if (shown++ >= INFO_MAX_LINES) {
                int rest = entries.size() - INFO_MAX_LINES;
                src.sendSuccess(() -> Component.translatable("itemlimiter.command.info.more", rest), false);
                break;
            }
            ItemLimitSavedData.Tracked t = e.getValue();
            String shortId = e.getKey().toString().substring(0, 8);
            long ago = Math.max(0, (now - t.lastSeenTick()) / 20);
            Component line = Component.translatable("itemlimiter.command.info.entry", shortId, t.count(),
                            t.location().describe(), ago)
                    .withStyle(style -> style.withInsertion(e.getKey().toString()));
            src.sendSuccess(() -> line, false);
        }
        return active;
    }

    private static int audit(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack src = ctx.getSource();
        src.sendSuccess(() -> Component.translatable("itemlimiter.command.audit.started"), true);
        AuditService.Report r = AuditService.runFull(src.getServer());
        var s = r.session();
        src.sendSuccess(() -> Component.translatable("itemlimiter.command.audit.done",
                r.millis(), r.onlinePlayers(), r.offlinePlayers(), r.chunks(), r.blockEntities(), r.entities()), true);
        src.sendSuccess(() -> Component.translatable("itemlimiter.command.audit.result",
                s.found, s.registered, s.voided, s.duplicatesRemoved, s.freed, s.adjusted), true);
        if (r.failedFiles() > 0) {
            src.sendSuccess(() -> Component.translatable("itemlimiter.command.audit.failed", r.failedFiles())
                    .withStyle(ChatFormatting.YELLOW), true);
        }
        return s.found;
    }

    private static int advancement(CommandContext<CommandSourceStack> ctx) {
        boolean enabled = BoolArgumentType.getBool(ctx, "enabled");
        LimiterConfig.setEnableAdvancement(enabled);
        ctx.getSource().sendSuccess(() -> Component.translatable(
                enabled ? "itemlimiter.command.advancement.on" : "itemlimiter.command.advancement.off"), true);
        return enabled ? 1 : 0;
    }
}
