package com.dzk678.itemlimiter.gametest;

import java.util.ArrayList;
import java.nio.file.Path;
import java.nio.file.Files;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.chat.Component;
import net.minecraft.nbt.Tag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.commands.CommandSource;
import com.dzk678.itemlimiter.ItemLimiter;
import com.dzk678.itemlimiter.config.LimiterConfig;
import com.dzk678.itemlimiter.data.ItemLimitSavedData;
import com.dzk678.itemlimiter.data.TrackedLocation;
import com.dzk678.itemlimiter.tracking.AuditService;
import com.dzk678.itemlimiter.tracking.DeepItemScanner;
import com.dzk678.itemlimiter.tracking.LimitManager;
import com.dzk678.itemlimiter.tracking.ScanSession;
import com.dzk678.itemlimiter.tracking.TrackingIds;
import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.core.NonNullList;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.protocol.game.ServerboundSetCreativeModeSlotPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.CrafterBlockEntity;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.UUID;

/**
 * In-world tests: {@code ./gradlew runGameTestServer}. Each test owns its own batch (tests run one after another)
 * and, where possible, its own limited item, because the ledger is world-global.
 */
@GameTestHolder(ItemLimiter.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ItemLimiterGameTests {
    private static final String EMPTY = "empty";

    // ---------------------------------------------------------------- helpers

    private static ItemLimitSavedData reset(Item item, int limit) {
        ResourceLocation id = TrackingIds.key(item);
        LimiterConfig.setLimit(id, limit);
        ItemLimitSavedData data = LimitManager.data();
        data.clearItem(id);
        return data;
    }

    private static int active(Item item) {
        return LimitManager.data().activeCount(TrackingIds.key(item));
    }

    private static UUID registerFake(Item item, int count) {
        UUID id = UUID.randomUUID();
        LimitManager.data().register(TrackingIds.key(item), id, count, TrackedLocation.UNKNOWN, 0);
        return id;
    }

    private static ItemStack stamped(Item item, int count) {
        ItemStack stack = new ItemStack(item, count);
        TrackingIds.set(stack, registerFake(item, count));
        return stack;
    }

    private static void check(GameTestHelper h, boolean condition, String message) {
        if (!condition) h.fail(message);
    }

    /** Create's login sync packets cannot go through the GameTest mock player's fake connection. */
    private static boolean mockPlayersUnsupported(GameTestHelper h) {
        if (net.neoforged.fml.ModList.get().isLoaded("create")) {
            h.succeed();
            return true;
        }
        return false;
    }

    private static void dispose(GameTestHelper h, ServerPlayer player) {
        player.getInventory().clearContent();
        player.containerMenu.setCarried(ItemStack.EMPTY);
        h.getLevel().getServer().getPlayerList().remove(player);
    }

    // ---------------------------------------------------------------- crafting

    @GameTest(template = EMPTY, batch = "itemlimiter_assemble")
    public static void assembleBlockedAtLimit(GameTestHelper h) {
        reset(Items.MACE, 1);
        CraftingRecipe recipe = (CraftingRecipe) h.getLevel().getRecipeManager()
                .byKey(ResourceLocation.withDefaultNamespace("mace")).orElseThrow().value();
        var regs = h.getLevel().registryAccess();
        check(h, !recipe.assemble(CraftingInput.EMPTY, regs).isEmpty(), "recipe should assemble below the limit");
        registerFake(Items.MACE, 1);
        check(h, recipe.assemble(CraftingInput.EMPTY, regs).isEmpty(), "recipe must assemble to EMPTY at the limit");
        h.succeed();
    }

    @GameTest(template = EMPTY, batch = "itemlimiter_table")
    public static void craftingTableShiftClickRegistersThenBlocks(GameTestHelper h) {
        if (mockPlayersUnsupported(h)) return;
        reset(Items.MACE, 1);
        ServerPlayer player = h.makeMockServerPlayerInLevel();
        player.setGameMode(GameType.SURVIVAL);
        CraftingMenu menu = new CraftingMenu(1, player.getInventory(),
                ContainerLevelAccess.create(h.getLevel(), h.absolutePos(BlockPos.ZERO)));
        player.containerMenu = menu;
        // grid slots 1..9 (row-major): " # " / " I "
        menu.getSlot(2).set(new ItemStack(Items.HEAVY_CORE));
        menu.getSlot(5).set(new ItemStack(Items.BREEZE_ROD));
        ItemStack preview = menu.getSlot(0).getItem();
        check(h, preview.is(Items.MACE), "expected a mace preview, got " + preview);
        check(h, TrackingIds.get(preview) != null, "preview should carry a tracking UUID");
        check(h, active(Items.MACE) == 0, "preview alone must not count");

        menu.clicked(0, 0, ClickType.QUICK_MOVE, player);
        check(h, active(Items.MACE) == 1, "taking the result should register it, active=" + active(Items.MACE));
        ItemStack inInv = player.getInventory().items.stream().filter(s -> s.is(Items.MACE)).findFirst().orElse(ItemStack.EMPTY);
        check(h, !inInv.isEmpty() && LimitManager.isRegistered(inInv), "crafted mace must be in the inventory and registered");

        menu.getSlot(2).set(new ItemStack(Items.HEAVY_CORE));
        menu.getSlot(5).set(new ItemStack(Items.BREEZE_ROD));
        check(h, menu.getSlot(0).getItem().isEmpty(), "at the limit the result slot must stay empty");
        dispose(h, player);
        h.succeed();
    }

    private static CrafterBlockEntity placeMaceCrafter(GameTestHelper h, BlockPos pos) {
        h.setBlock(pos, Blocks.CRAFTER);
        CrafterBlockEntity crafter = (CrafterBlockEntity) h.getBlockEntity(pos);
        crafter.setItem(1, new ItemStack(Items.HEAVY_CORE));
        crafter.setItem(4, new ItemStack(Items.BREEZE_ROD));
        return crafter;
    }

    @GameTest(template = EMPTY, batch = "itemlimiter_crafter_ok")
    public static void crafterRegistersBelowLimit(GameTestHelper h) {
        reset(Items.MACE, 1);
        BlockPos pos = new BlockPos(2, 1, 2);
        placeMaceCrafter(h, pos);
        h.setBlock(pos.east(), Blocks.REDSTONE_BLOCK);
        h.succeedWhen(() -> {
            h.assertItemEntityPresent(Items.MACE);
            check(h, active(Items.MACE) == 1, "crafter output must be registered");
        });
    }

    /** Regression: at 0 / 1 a powered Crafter must dispense the mace, consume its ingredients and record exactly 1 / 1. */
    @GameTest(template = EMPTY, batch = "itemlimiter_crafter_zero_of_one")
    public static void crafterZeroOfOneDispensesAndRegistersOnce(GameTestHelper h) {
        ItemLimitSavedData data = reset(Items.MACE, 1);
        BlockPos pos = new BlockPos(2, 1, 2);
        CrafterBlockEntity crafter = placeMaceCrafter(h, pos);
        // Assembling the recipe (what the Crafter screen preview does) must not register anything.
        CraftingRecipe recipe = (CraftingRecipe) h.getLevel().getRecipeManager()
                .byKey(ResourceLocation.withDefaultNamespace("mace")).orElseThrow().value();
        ItemStack preview = recipe.assemble(crafter.asCraftInput(), h.getLevel().registryAccess());
        check(h, preview.is(Items.MACE), "preview at 0/1 must show the mace, got " + preview);
        check(h, active(Items.MACE) == 0, "preview/assembly must not register a UUID");
        h.setBlock(pos.east(), Blocks.REDSTONE_BLOCK);
        h.succeedWhen(() -> {
            h.assertItemEntityPresent(Items.MACE);
            ItemEntity dropped = h.getEntities(net.minecraft.world.entity.EntityType.ITEM).stream()
                    .filter(e -> e.getItem().is(Items.MACE)).findFirst().orElseThrow();
            UUID id = TrackingIds.get(dropped.getItem());
            check(h, id != null && data.get(id) != null, "dispensed mace must carry the registered UUID");
            check(h, active(Items.MACE) == 1, "exactly 1/1 expected, active=" + active(Items.MACE));
            check(h, data.entries(TrackingIds.key(Items.MACE)).size() == 1, "no phantom ledger entries");
            check(h, crafter.getItem(1).isEmpty() && crafter.getItem(4).isEmpty(), "ingredients must be consumed");
        });
    }

    @GameTest(template = EMPTY, batch = "itemlimiter_crafter_block")
    public static void crafterBlockedAtLimit(GameTestHelper h) {
        reset(Items.MACE, 1);
        registerFake(Items.MACE, 1);
        BlockPos pos = new BlockPos(2, 1, 2);
        CrafterBlockEntity crafter = placeMaceCrafter(h, pos);
        h.setBlock(pos.east(), Blocks.REDSTONE_BLOCK);
        h.runAfterDelay(15, () -> {
            h.assertItemEntityNotPresent(Items.MACE);
            check(h, crafter.getItem(1).is(Items.HEAVY_CORE), "ingredients must not be consumed");
            h.succeed();
        });
    }

    // ---------------------------------------------------------------- creative inventory

    @GameTest(template = EMPTY, batch = "itemlimiter_creative_delete")
    public static void creativeSlotDeleteFreesNestedAndDirect(GameTestHelper h) {
        if (mockPlayersUnsupported(h)) return;
        reset(Items.ECHO_SHARD, 2);
        ServerPlayer player = h.makeMockServerPlayerInLevel();
        player.setGameMode(GameType.CREATIVE);
        ItemStack direct = stamped(Items.ECHO_SHARD, 1);
        ItemStack shulker = new ItemStack(Items.SHULKER_BOX);
        shulker.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(stamped(Items.ECHO_SHARD, 1))));
        player.inventoryMenu.getSlot(36).set(direct);
        player.inventoryMenu.getSlot(37).set(shulker);
        check(h, active(Items.ECHO_SHARD) == 2, "setup");

        player.connection.handleSetCreativeModeSlot(new ServerboundSetCreativeModeSlotPacket(36, ItemStack.EMPTY));
        check(h, active(Items.ECHO_SHARD) == 1, "deleting the item in creative must free it, active=" + active(Items.ECHO_SHARD));
        player.connection.handleSetCreativeModeSlot(new ServerboundSetCreativeModeSlotPacket(37, ItemStack.EMPTY));
        check(h, active(Items.ECHO_SHARD) == 0, "deleting the shulker must free the nested item, active=" + active(Items.ECHO_SHARD));
        dispose(h, player);
        h.succeed();
    }

    @GameTest(template = EMPTY, batch = "itemlimiter_creative_move")
    public static void creativeSlotMoveKeepsItemTracked(GameTestHelper h) {
        if (mockPlayersUnsupported(h)) return;
        reset(Items.NAUTILUS_SHELL, 1);
        ServerPlayer player = h.makeMockServerPlayerInLevel();
        player.setGameMode(GameType.CREATIVE);
        ItemStack shell = stamped(Items.NAUTILUS_SHELL, 1);
        UUID id = TrackingIds.get(shell);
        player.inventoryMenu.getSlot(36).set(shell.copy());
        // The creative screen moves an item as "clear old slot" + "set new slot".
        player.connection.handleSetCreativeModeSlot(new ServerboundSetCreativeModeSlotPacket(36, ItemStack.EMPTY));
        check(h, active(Items.NAUTILUS_SHELL) == 0, "picked up in creative: freed");
        player.connection.handleSetCreativeModeSlot(new ServerboundSetCreativeModeSlotPacket(40, shell.copy()));
        check(h, active(Items.NAUTILUS_SHELL) == 1 && LimitManager.data().get(id) != null,
                "placed back: re-claimed under the same UUID, active=" + active(Items.NAUTILUS_SHELL));
        // Overwriting with the same tracked item must not free it.
        player.connection.handleSetCreativeModeSlot(new ServerboundSetCreativeModeSlotPacket(40, shell.copy()));
        check(h, active(Items.NAUTILUS_SHELL) == 1, "same item rewritten: still 1");
        dispose(h, player);
        h.succeed();
    }

    // ---------------------------------------------------------------- singleplayer stale player files

    @GameTest(template = EMPTY, batch = "itemlimiter_stale_host")
    public static void staleHostPlayerFileIsSkipped(GameTestHelper h) {
        UUID hostId = UUID.randomUUID();
        GameProfile host = new GameProfile(hostId, "Dev");
        UUID backupId = UUID.randomUUID();
        check(h, AuditService.isStaleHostFile(host, backupId, "dev"), "same name, other UUID: stale backup file");
        check(h, !AuditService.isStaleHostFile(host, hostId, "Dev"), "the host's own file is never skipped");
        check(h, !AuditService.isStaleHostFile(host, backupId, "Alex"), "other players are scanned");
        check(h, !AuditService.isStaleHostFile(host, backupId, null), "unknown name: scanned");
        check(h, !AuditService.isStaleHostFile(null, backupId, "Dev"), "dedicated servers: nothing skipped");
        h.succeed();
    }

    // ---------------------------------------------------------------- failsafe guard / dupes

    @GameTest(template = EMPTY, batch = "itemlimiter_void_unstamped")
    public static void unstampedDropVoidedAtLimit(GameTestHelper h) {
        reset(Items.TOTEM_OF_UNDYING, 1);
        h.spawnItem(Items.TOTEM_OF_UNDYING, 2, 2, 2);
        check(h, active(Items.TOTEM_OF_UNDYING) == 1, "first drop should be claimed");
        h.spawnItem(Items.TOTEM_OF_UNDYING, 2, 2, 2);
        h.runAfterDelay(2, () -> {
            check(h, active(Items.TOTEM_OF_UNDYING) == 1, "limit must hold");
            long n = h.getEntities(net.minecraft.world.entity.EntityType.ITEM).stream()
                    .filter(e -> e.getItem().is(Items.TOTEM_OF_UNDYING)).count();
            check(h, n == 1, "the extra drop must be voided, found " + n);
            h.succeed();
        });
    }

    @GameTest(template = EMPTY, batch = "itemlimiter_split")
    public static void splitStackIsNotADupe(GameTestHelper h) {
        reset(Items.NETHER_STAR, 10);
        ItemStack whole = stamped(Items.NETHER_STAR, 6);
        ItemStack a = whole.split(4); // both halves share the UUID
        ItemStack b = whole;
        ScanSession session = new ScanSession();
        TrackedLocation loc = TrackedLocation.UNKNOWN;
        LimitManager.observe(a, loc, session);
        LimitManager.observe(b, loc, session);
        check(h, a.getCount() == 4 && b.getCount() == 2 && session.duplicatesRemoved == 0, "split halves must be kept");
        ItemStack copy = a.copy(); // a real duplicate (e.g. creative middle-click)
        LimitManager.observe(copy, loc, session);
        check(h, copy.isEmpty() && session.duplicatesRemoved == 4, "dupe beyond the recorded count must be voided");
        h.succeed();
    }

    @GameTest(template = EMPTY, batch = "itemlimiter_offline_nbt")
    public static void offlineNbtScanVoidsExcessInsideShulker(GameTestHelper h) {
        reset(Items.HEART_OF_THE_SEA, 1);
        registerFake(Items.HEART_OF_THE_SEA, 1);
        var regs = h.getLevel().registryAccess();
        ItemStack shulker = new ItemStack(Items.SHULKER_BOX);
        shulker.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(
                NonNullList.of(ItemStack.EMPTY, new ItemStack(Items.HEART_OF_THE_SEA), new ItemStack(Items.DIRT))));
        CompoundTag slot = (CompoundTag) shulker.save(regs);
        slot.putByte("Slot", (byte) 3);
        ListTag inventory = new ListTag();
        inventory.add(slot);
        CompoundTag playerFile = new CompoundTag();
        playerFile.put("Inventory", inventory);

        ScanSession session = new ScanSession();
        boolean changed = DeepItemScanner.scanNbt(playerFile, TrackedLocation.offlinePlayer(UUID.randomUUID(), "x"),
                regs, LimitManager.visitor(session));
        check(h, changed && session.voided == 1, "unregistered nested item over the limit must be voided");
        CompoundTag after = playerFile.getList("Inventory", 10).getCompound(0);
        check(h, after.getByte("Slot") == 3, "sibling keys like Slot must survive the rewrite");
        ItemStack parsed = ItemStack.parseOptional(regs, after);
        List<ItemStack> inside = parsed.getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY).stream().toList();
        check(h, inside.stream().noneMatch(s -> s.is(Items.HEART_OF_THE_SEA)), "heart must be gone from the shulker");
        check(h, inside.stream().anyMatch(s -> s.is(Items.DIRT)), "other contents must be kept");
        h.succeed();
    }

    // ---------------------------------------------------------------- destruction

    @GameTest(template = EMPTY, batch = "itemlimiter_lava")
    public static void damageFreesSlot(GameTestHelper h) {
        reset(Items.TRIDENT, 1);
        ItemEntity item = h.spawnItem(Items.TRIDENT, 2, 2, 2);
        check(h, active(Items.TRIDENT) == 1, "drop should be claimed on spawn");
        item.hurt(h.getLevel().damageSources().lava(), 100);
        check(h, item.isRemoved() && active(Items.TRIDENT) == 0, "burnt item must free its slot");
        h.succeed();
    }

    private static ItemEntity dropShulkerWith(GameTestHelper h, ItemStack content) {
        ItemStack shulker = new ItemStack(Items.SHULKER_BOX);
        shulker.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(content)));
        BlockPos at = h.absolutePos(new BlockPos(2, 2, 2));
        ItemEntity entity = new ItemEntity(h.getLevel(), at.getX() + 0.5, at.getY(), at.getZ() + 0.5, shulker);
        h.getLevel().addFreshEntity(entity);
        return entity;
    }

    /** Vanilla spills a destroyed shulker's contents: the nested item survives and must stay tracked. */
    @GameTest(template = EMPTY, batch = "itemlimiter_shulker_spill")
    public static void explodedShulkerSpillsTrackedItem(GameTestHelper h) {
        reset(Items.ELYTRA, 1);
        ItemEntity shulker = dropShulkerWith(h, new ItemStack(Items.ELYTRA));
        check(h, active(Items.ELYTRA) == 1, "nested elytra should be claimed when the shulker is dropped");
        shulker.hurt(h.getLevel().damageSources().explosion(null, null), 100);
        check(h, shulker.isRemoved(), "shulker item should be destroyed");
        check(h, active(Items.ELYTRA) == 1, "spilled elytra still exists, its slot must stay taken");
        ItemEntity spilled = h.getEntities(net.minecraft.world.entity.EntityType.ITEM).stream()
                .filter(e -> e.getItem().is(Items.ELYTRA)).findFirst().orElse(null);
        check(h, spilled != null && LimitManager.isRegistered(spilled.getItem()), "spilled elytra keeps its UUID");
        spilled.hurt(h.getLevel().damageSources().lava(), 100);
        check(h, active(Items.ELYTRA) == 0, "burning the spilled elytra frees the slot");
        h.succeed();
    }

    /** No spill when the container entity itself vanishes (void, /kill): nested UUIDs are freed from the stack. */
    @GameTest(template = EMPTY, batch = "itemlimiter_shulker_void")
    public static void shulkerInVoidFreesNestedItem(GameTestHelper h) {
        reset(Items.RECOVERY_COMPASS, 1);
        ItemEntity shulker = dropShulkerWith(h, new ItemStack(Items.RECOVERY_COMPASS));
        check(h, active(Items.RECOVERY_COMPASS) == 1, "nested item should be claimed");
        shulker.kill();
        check(h, active(Items.RECOVERY_COMPASS) == 0, "/kill on the shulker must free the nested item");
        h.succeed();
    }

    @GameTest(template = EMPTY, batch = "itemlimiter_void")
    public static void fallingIntoVoidFreesSlot(GameTestHelper h) {
        reset(Items.BEACON, 1);
        ItemEntity item = h.spawnItem(Items.BEACON, 2, 2, 2);
        check(h, active(Items.BEACON) == 1, "drop should be claimed");
        item.setPos(item.getX(), h.getLevel().getMinBuildHeight() - 100, item.getZ());
        h.succeedWhen(() -> check(h, item.isRemoved() && active(Items.BEACON) == 0, "void must free the slot"));
    }

    @GameTest(template = EMPTY, batch = "itemlimiter_despawn")
    public static void despawnFreesSlot(GameTestHelper h) {
        reset(Items.CONDUIT, 1);
        ItemEntity item = h.spawnItem(Items.CONDUIT, 2, 2, 2);
        check(h, active(Items.CONDUIT) == 1, "drop should be claimed");
        item.lifespan = 1;
        h.succeedWhen(() -> check(h, item.isRemoved() && active(Items.CONDUIT) == 0, "despawn must free the slot"));
    }

    @GameTest(template = EMPTY, batch = "itemlimiter_break")
    public static void breakageFreesSlot(GameTestHelper h) {
        reset(Items.SHEARS, 1);
        ItemStack shears = stamped(Items.SHEARS, 1);
        shears.setDamageValue(shears.getMaxDamage() - 1);
        shears.hurtAndBreak(1, h.getLevel(), (LivingEntity) null, item -> {});
        check(h, shears.isEmpty() && active(Items.SHEARS) == 0, "broken item must free its slot");
        h.succeed();
    }

    @GameTest(template = EMPTY, batch = "itemlimiter_clear")
    public static void clearCommandFreesSlot(GameTestHelper h) {
        if (mockPlayersUnsupported(h)) return;
        reset(Items.DRAGON_HEAD, 1);
        ServerPlayer player = h.makeMockServerPlayerInLevel();
        player.getInventory().add(stamped(Items.DRAGON_HEAD, 1));
        check(h, active(Items.DRAGON_HEAD) == 1, "setup");
        var server = h.getLevel().getServer();
        try {
            int cleared = server.getCommands().getDispatcher().execute(
                    "clear " + player.getGameProfile().getName() + " minecraft:dragon_head",
                    server.createCommandSourceStack().withSuppressedOutput());
            check(h, cleared == 1, "/clear should remove exactly one item, removed " + cleared);
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException e) {
            h.fail("/clear failed: " + e.getMessage());
        }
        check(h, active(Items.DRAGON_HEAD) == 0, "/clear must free the slot; active=" + active(Items.DRAGON_HEAD)
                + " stillHas=" + player.getInventory().contains(new ItemStack(Items.DRAGON_HEAD))
                + " inList=" + (server.getPlayerList().getPlayer(player.getUUID()) != null));
        dispose(h, player);
        h.succeed();
    }

    // ---------------------------------------------------------------- /itemlimit set reconciles at once

    @GameTest(template = EMPTY, batch = "itemlimiter_set_reconcile")
    public static void setCommandReconcilesPreExistingItems(GameTestHelper h) {
        Item item = Items.ENCHANTED_GOLDEN_APPLE;
        ResourceLocation key = TrackingIds.key(item);
        var server = h.getLevel().getServer();
        LimiterConfig.removeLimit(key);
        LimitManager.data().clearItem(key);

        // Four copies that existed before any limit: never stamped, not in the ledger.
        BlockPos chestPos = new BlockPos(1, 2, 1);
        h.setBlock(chestPos, Blocks.CHEST);
        ChestBlockEntity chest = (ChestBlockEntity) h.getBlockEntity(chestPos);
        chest.setItem(0, new ItemStack(item));
        chest.setItem(1, new ItemStack(item));
        h.spawnItem(item, 3, 2, 3);
        UUID offlineId = UUID.randomUUID();
        Path playerFile = server.getWorldPath(LevelResource.PLAYER_DATA_DIR).resolve(offlineId + ".dat");
        try {
            CompoundTag slot = (CompoundTag) new ItemStack(item).save(server.registryAccess(), new CompoundTag());
            slot.putByte("Slot", (byte) 0);
            ListTag inventory = new ListTag();
            inventory.add(slot);
            CompoundTag playerTag = new CompoundTag();
            playerTag.put("Inventory", inventory);
            Files.createDirectories(playerFile.getParent());
            NbtIo.writeCompressed(NbtUtils.addCurrentDataVersion(playerTag), playerFile);
            check(h, active(item) == 0, "setup: nothing tracked yet");

            List<Component> messages = new ArrayList<>();
            CommandSource collector = new CommandSource() {
                @Override public void sendSystemMessage(Component c) { messages.add(c); }
                @Override public boolean acceptsSuccess() { return true; }
                @Override public boolean acceptsFailure() { return true; }
                @Override public boolean shouldInformAdmins() { return false; }
            };
            server.getCommands().getDispatcher().execute("itemlimit set " + key + " 2",
                    server.createCommandSourceStack().withSource(collector));

            check(h, active(item) == 2, "set must register pre-existing copies up to the limit, active=" + active(item));
            Integer reported = messages.stream()
                    .filter(m -> m.getContents() instanceof TranslatableContents t && t.getKey().equals("itemlimiter.command.set"))
                    .map(m -> ((TranslatableContents) m.getContents()).getArgs()[2])
                    .map(a -> (Integer) a).findFirst().orElse(null);
            check(h, reported != null && reported == 2, "confirmation must report the post-audit count, got " + reported);

            int remaining = 0;
            for (int i = 0; i < chest.getContainerSize(); i++) {
                ItemStack s = chest.getItem(i);
                if (s.is(item)) {
                    remaining += s.getCount();
                    check(h, LimitManager.isRegistered(s), "kept chest copy must be stamped and registered");
                }
            }
            for (ItemEntity e : h.getEntities(EntityType.ITEM)) {
                if (!e.isRemoved() && e.getItem().is(item)) {
                    remaining += e.getItem().getCount();
                    check(h, LimitManager.isRegistered(e.getItem()), "kept dropped copy must be stamped and registered");
                }
            }
            ListTag saved = NbtIo.readCompressed(playerFile, NbtAccounter.unlimitedHeap()).getList("Inventory", Tag.TAG_COMPOUND);
            for (int i = 0; i < saved.size(); i++) {
                if (saved.getCompound(i).getString("id").equals(key.toString())) remaining++;
            }
            check(h, remaining == 2, "copies over the limit must be removed, " + remaining + " left");
        } catch (Exception e) {
            h.fail("/itemlimit set failed: " + e);
        } finally {
            try {
                Files.deleteIfExists(playerFile);
            } catch (java.io.IOException ignored) {
            }
        }
        h.succeed();
    }

    // ---------------------------------------------------------------- creative clone (middle-click) is removed

    @GameTest(template = EMPTY, batch = "itemlimiter_creative_clone")
    public static void creativeCloneIsRemoved(GameTestHelper h) {
        if (mockPlayersUnsupported(h)) return;
        reset(Items.SPYGLASS, 1);
        ServerPlayer player = h.makeMockServerPlayerInLevel();
        player.setGameMode(GameType.CREATIVE);
        ItemStack spyglass = stamped(Items.SPYGLASS, 1);
        player.inventoryMenu.getSlot(36).set(spyglass.copy());
        // Middle-click pick block / clone: the client writes an exact copy into another hotbar slot.
        player.connection.handleSetCreativeModeSlot(new ServerboundSetCreativeModeSlotPacket(37, spyglass.copy()));
        int copies = 0;
        for (ItemStack s : player.getInventory().items) if (s.is(Items.SPYGLASS)) copies += s.getCount();
        check(h, copies == 1 && active(Items.SPYGLASS) == 1, "the clone must be removed, copies=" + copies);
        check(h, player.inventoryMenu.getSlot(36).getItem().is(Items.SPYGLASS), "the original must stay");
        dispose(h, player);
        h.succeed();
    }

    // ---------------------------------------------------------------- creative clone within the limit is kept

    @GameTest(template = EMPTY, batch = "itemlimiter_creative_clone_room")
    public static void creativeCloneWithinLimitGetsFreshId(GameTestHelper h) {
        if (mockPlayersUnsupported(h)) return;
        reset(Items.GOAT_HORN, 2);
        ServerPlayer player = h.makeMockServerPlayerInLevel();
        player.setGameMode(GameType.CREATIVE);
        ItemStack horn = stamped(Items.GOAT_HORN, 1);
        UUID original = TrackingIds.get(horn);
        player.inventoryMenu.getSlot(36).set(horn.copy());
        check(h, active(Items.GOAT_HORN) == 1, "setup: 1 / 2");

        // Middle-click clone at 1 / 2: kept, under its own UUID.
        player.connection.handleSetCreativeModeSlot(new ServerboundSetCreativeModeSlotPacket(37, horn.copy()));
        ItemStack clone = player.inventoryMenu.getSlot(37).getItem();
        UUID cloneId = TrackingIds.get(clone);
        check(h, clone.is(Items.GOAT_HORN), "a clone within the limit must be kept");
        check(h, cloneId != null && !cloneId.equals(original) && LimitManager.isRegistered(clone),
                "the clone must get a fresh registered UUID, got " + cloneId);
        check(h, TrackingIds.get(player.inventoryMenu.getSlot(36).getItem()).equals(original), "the original keeps its UUID");
        check(h, active(Items.GOAT_HORN) == 2, "2 / 2 after cloning, active=" + active(Items.GOAT_HORN));

        // Another clone at 2 / 2: removed, the originals stay.
        player.connection.handleSetCreativeModeSlot(new ServerboundSetCreativeModeSlotPacket(38, horn.copy()));
        check(h, player.inventoryMenu.getSlot(38).getItem().isEmpty(), "a clone at the limit must be removed");
        check(h, player.inventoryMenu.getSlot(36).getItem().is(Items.GOAT_HORN)
                && player.inventoryMenu.getSlot(37).getItem().is(Items.GOAT_HORN), "existing copies must stay");
        check(h, active(Items.GOAT_HORN) == 2, "still 2 / 2, active=" + active(Items.GOAT_HORN));
        dispose(h, player);
        h.succeed();
    }

    // ---------------------------------------------------------------- /itemlimit remove, then set again

    @GameTest(template = EMPTY, batch = "itemlimiter_remove_readd")
    public static void reAddingLimitAfterRemoveIgnoresLeftoverIds(GameTestHelper h) {
        Item item = Items.DISC_FRAGMENT_5;
        ResourceLocation key = TrackingIds.key(item);
        var server = h.getLevel().getServer();
        var source = server.createCommandSourceStack().withSuppressedOutput();
        var dispatcher = server.getCommands().getDispatcher();
        LimiterConfig.removeLimit(key);
        LimitManager.data().clearItem(key);
        BlockPos chestPos = new BlockPos(1, 2, 1);
        h.setBlock(chestPos, Blocks.CHEST);
        ChestBlockEntity chest = (ChestBlockEntity) h.getBlockEntity(chestPos);
        chest.setItem(0, new ItemStack(item));
        try {
            dispatcher.execute("itemlimit set " + key + " 3", source);
            check(h, active(item) == 1 && LimitManager.isRegistered(chest.getItem(0)), "set: the existing copy is claimed");

            dispatcher.execute("itemlimit remove " + key, source);
            check(h, TrackingIds.get(chest.getItem(0)) == null, "remove must strip the tracking UUID from loaded copies");
            check(h, active(item) == 0, "remove clears the ledger");

            // Leftovers remove could not reach (e.g. an unloaded chunk): two stacks sharing one unregistered UUID.
            UUID stale = UUID.randomUUID();
            ItemStack a = new ItemStack(item);
            TrackingIds.set(a, stale);
            chest.setItem(1, a);
            chest.setItem(2, a.copy());

            dispatcher.execute("itemlimit set " + key + " 3", source);
            int kept = 0;
            java.util.Set<UUID> ids = new java.util.HashSet<>();
            for (int i = 0; i < 3; i++) {
                ItemStack s = chest.getItem(i);
                if (!s.is(item)) continue;
                kept += s.getCount();
                check(h, LimitManager.isRegistered(s), "slot " + i + " must be registered");
                ids.add(TrackingIds.get(s));
            }
            check(h, kept == 3, "no copy may be removed as a duplicate, " + kept + " left");
            check(h, ids.size() == 3, "each unindexed copy gets its own UUID, got " + ids.size());
            check(h, active(item) == 3, "3 / 3, active=" + active(item));
        } catch (Exception e) {
            h.fail("/itemlimit failed: " + e);
        } finally {
            LimiterConfig.removeLimit(key);
            LimitManager.data().clearItem(key);
        }
        h.succeed();
    }
}
