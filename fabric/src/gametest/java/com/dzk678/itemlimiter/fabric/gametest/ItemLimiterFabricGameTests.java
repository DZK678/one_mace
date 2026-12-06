package com.dzk678.itemlimiter.fabric.gametest;

import com.dzk678.itemlimiter.config.LimiterConfig;
import com.dzk678.itemlimiter.data.ItemLimitSavedData;
import com.dzk678.itemlimiter.data.TrackedLocation;
import com.dzk678.itemlimiter.tracking.LimitManager;
import com.dzk678.itemlimiter.tracking.TrackingIds;
import net.fabricmc.fabric.api.gametest.v1.FabricGameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ServerboundSetCreativeModeSlotPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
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

import java.util.List;
import java.util.UUID;

/**
 * Fabric runtime checks: {@code ./gradlew :fabric:runGametest}. They exercise every common mixin and the Fabric event
 * wiring (entity load/unload, server lifecycle) on a real Fabric server. Each test has its own batch and, where
 * possible, its own limited item, because the ledger is world-global.
 */
public final class ItemLimiterFabricGameTests implements FabricGameTest {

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

    private static void dispose(GameTestHelper h, ServerPlayer player) {
        player.getInventory().clearContent();
        player.containerMenu.setCarried(ItemStack.EMPTY);
        h.getLevel().getServer().getPlayerList().remove(player);
    }

    private static CrafterBlockEntity placeMaceCrafter(GameTestHelper h, BlockPos pos) {
        h.setBlock(pos, Blocks.CRAFTER);
        CrafterBlockEntity crafter = (CrafterBlockEntity) h.getBlockEntity(pos);
        crafter.setItem(1, new ItemStack(Items.HEAVY_CORE));
        crafter.setItem(4, new ItemStack(Items.BREEZE_ROD));
        return crafter;
    }

    // ---------------------------------------------------------------- crafting

    @GameTest(template = EMPTY_STRUCTURE, batch = "il_crafter_zero_of_one")
    public void crafterZeroOfOneDispensesAndRegistersOnce(GameTestHelper h) {
        ItemLimitSavedData data = reset(Items.MACE, 1);
        BlockPos pos = new BlockPos(2, 1, 2);
        CrafterBlockEntity crafter = placeMaceCrafter(h, pos);
        h.setBlock(pos.east(), Blocks.REDSTONE_BLOCK);
        h.succeedWhen(() -> {
            h.assertItemEntityPresent(Items.MACE);
            ItemEntity dropped = h.getEntities(EntityType.ITEM).stream()
                    .filter(e -> e.getItem().is(Items.MACE)).findFirst().orElseThrow();
            UUID id = TrackingIds.get(dropped.getItem());
            check(h, id != null && data.get(id) != null, "dispensed mace must carry the registered UUID");
            check(h, active(Items.MACE) == 1, "exactly 1/1 expected, active=" + active(Items.MACE));
            check(h, crafter.getItem(1).isEmpty() && crafter.getItem(4).isEmpty(), "ingredients must be consumed");
        });
    }

    @GameTest(template = EMPTY_STRUCTURE, batch = "il_crafter_block")
    public void crafterBlockedAtLimit(GameTestHelper h) {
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

    @GameTest(template = EMPTY_STRUCTURE, batch = "il_assemble")
    public void assembleBlockedAtLimit(GameTestHelper h) {
        reset(Items.MACE, 1);
        CraftingRecipe recipe = (CraftingRecipe) h.getLevel().getRecipeManager()
                .byKey(ResourceLocation.withDefaultNamespace("mace")).orElseThrow().value();
        var regs = h.getLevel().registryAccess();
        check(h, !recipe.assemble(CraftingInput.EMPTY, regs).isEmpty(), "recipe should assemble below the limit");
        registerFake(Items.MACE, 1);
        check(h, recipe.assemble(CraftingInput.EMPTY, regs).isEmpty(), "recipe must assemble to EMPTY at the limit");
        h.succeed();
    }

    @GameTest(template = EMPTY_STRUCTURE, batch = "il_table")
    public void craftingTableShiftClickRegistersThenBlocks(GameTestHelper h) {
        reset(Items.MACE, 1);
        ServerPlayer player = h.makeMockServerPlayerInLevel();
        player.setGameMode(GameType.SURVIVAL);
        CraftingMenu menu = new CraftingMenu(1, player.getInventory(),
                ContainerLevelAccess.create(h.getLevel(), h.absolutePos(BlockPos.ZERO)));
        player.containerMenu = menu;
        menu.getSlot(2).set(new ItemStack(Items.HEAVY_CORE));
        menu.getSlot(5).set(new ItemStack(Items.BREEZE_ROD));
        check(h, menu.getSlot(0).getItem().is(Items.MACE), "expected a mace preview");
        check(h, active(Items.MACE) == 0, "preview alone must not count");
        menu.clicked(0, 0, ClickType.QUICK_MOVE, player);
        check(h, active(Items.MACE) == 1, "taking the result should register it");
        menu.getSlot(2).set(new ItemStack(Items.HEAVY_CORE));
        menu.getSlot(5).set(new ItemStack(Items.BREEZE_ROD));
        check(h, menu.getSlot(0).getItem().isEmpty(), "at the limit the result slot must stay empty");
        dispose(h, player);
        h.succeed();
    }

    // ---------------------------------------------------------------- creative inventory

    @GameTest(template = EMPTY_STRUCTURE, batch = "il_creative")
    public void creativeSlotDeleteFreesNestedAndDirect(GameTestHelper h) {
        reset(Items.ECHO_SHARD, 2);
        ServerPlayer player = h.makeMockServerPlayerInLevel();
        player.setGameMode(GameType.CREATIVE);
        ItemStack shulker = new ItemStack(Items.SHULKER_BOX);
        shulker.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(stamped(Items.ECHO_SHARD, 1))));
        player.inventoryMenu.getSlot(36).set(stamped(Items.ECHO_SHARD, 1));
        player.inventoryMenu.getSlot(37).set(shulker);
        check(h, active(Items.ECHO_SHARD) == 2, "setup");
        player.connection.handleSetCreativeModeSlot(new ServerboundSetCreativeModeSlotPacket(36, ItemStack.EMPTY));
        check(h, active(Items.ECHO_SHARD) == 1, "deleting the item in creative must free it");
        player.connection.handleSetCreativeModeSlot(new ServerboundSetCreativeModeSlotPacket(37, ItemStack.EMPTY));
        check(h, active(Items.ECHO_SHARD) == 0, "deleting the shulker must free the nested item");
        dispose(h, player);
        h.succeed();
    }

    // ---------------------------------------------------------------- failsafe guard (Fabric ENTITY_LOAD)

    @GameTest(template = EMPTY_STRUCTURE, batch = "il_void_unstamped")
    public void unstampedDropVoidedAtLimit(GameTestHelper h) {
        reset(Items.TOTEM_OF_UNDYING, 1);
        h.spawnItem(Items.TOTEM_OF_UNDYING, 2, 2, 2);
        check(h, active(Items.TOTEM_OF_UNDYING) == 1, "first drop should be claimed");
        h.spawnItem(Items.TOTEM_OF_UNDYING, 2, 2, 2);
        h.runAfterDelay(2, () -> {
            check(h, active(Items.TOTEM_OF_UNDYING) == 1, "limit must hold");
            long n = h.getEntities(EntityType.ITEM).stream().filter(e -> e.getItem().is(Items.TOTEM_OF_UNDYING)).count();
            check(h, n == 1, "the extra drop must be voided, found " + n);
            h.succeed();
        });
    }

    // ---------------------------------------------------------------- destruction

    @GameTest(template = EMPTY_STRUCTURE, batch = "il_lava")
    public void damageFreesSlot(GameTestHelper h) {
        reset(Items.TRIDENT, 1);
        ItemEntity item = h.spawnItem(Items.TRIDENT, 2, 2, 2);
        check(h, active(Items.TRIDENT) == 1, "drop should be claimed on spawn");
        item.hurt(h.getLevel().damageSources().lava(), 100);
        check(h, item.isRemoved() && active(Items.TRIDENT) == 0, "burnt item must free its slot");
        h.succeed();
    }

    @GameTest(template = EMPTY_STRUCTURE, batch = "il_kill_shulker")
    public void killedShulkerFreesNestedItem(GameTestHelper h) {
        reset(Items.RECOVERY_COMPASS, 1);
        ItemStack shulker = new ItemStack(Items.SHULKER_BOX);
        shulker.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(new ItemStack(Items.RECOVERY_COMPASS))));
        BlockPos at = h.absolutePos(new BlockPos(2, 2, 2));
        ItemEntity entity = new ItemEntity(h.getLevel(), at.getX() + 0.5, at.getY(), at.getZ() + 0.5, shulker);
        h.getLevel().addFreshEntity(entity);
        check(h, active(Items.RECOVERY_COMPASS) == 1, "nested item should be claimed");
        entity.kill();
        check(h, active(Items.RECOVERY_COMPASS) == 0, "/kill on the shulker must free the nested item");
        h.succeed();
    }

    @GameTest(template = EMPTY_STRUCTURE, batch = "il_void")
    public void fallingIntoVoidFreesSlot(GameTestHelper h) {
        reset(Items.BEACON, 1);
        ItemEntity item = h.spawnItem(Items.BEACON, 2, 2, 2);
        check(h, active(Items.BEACON) == 1, "drop should be claimed");
        item.setPos(item.getX(), h.getLevel().getMinBuildHeight() - 100, item.getZ());
        h.succeedWhen(() -> check(h, item.isRemoved() && active(Items.BEACON) == 0, "void must free the slot"));
    }

    @GameTest(template = EMPTY_STRUCTURE, batch = "il_despawn")
    public void despawnFreesSlot(GameTestHelper h) {
        reset(Items.CONDUIT, 1);
        ItemEntity item = h.spawnItem(Items.CONDUIT, 2, 2, 2);
        check(h, active(Items.CONDUIT) == 1, "drop should be claimed");
        CompoundTag tag = new CompoundTag();
        item.saveWithoutId(tag);
        tag.putShort("Age", (short) 5998);
        item.load(tag);
        h.succeedWhen(() -> check(h, item.isRemoved() && active(Items.CONDUIT) == 0, "despawn must free the slot"));
    }

    @GameTest(template = EMPTY_STRUCTURE, batch = "il_break")
    public void breakageFreesSlot(GameTestHelper h) {
        reset(Items.SHEARS, 1);
        ItemStack shears = stamped(Items.SHEARS, 1);
        shears.setDamageValue(shears.getMaxDamage() - 1);
        shears.hurtAndBreak(1, h.getLevel(), (ServerPlayer) null, item -> {});
        check(h, shears.isEmpty() && active(Items.SHEARS) == 0, "broken item must free its slot");
        h.succeed();
    }

    @GameTest(template = EMPTY_STRUCTURE, batch = "il_clear")
    public void clearCommandFreesSlot(GameTestHelper h) {
        reset(Items.DRAGON_HEAD, 1);
        ServerPlayer player = h.makeMockServerPlayerInLevel();
        player.getInventory().add(stamped(Items.DRAGON_HEAD, 1));
        var server = h.getLevel().getServer();
        try {
            server.getCommands().getDispatcher().execute("clear " + player.getGameProfile().getName() + " minecraft:dragon_head",
                    server.createCommandSourceStack().withSuppressedOutput());
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException e) {
            h.fail("/clear failed: " + e.getMessage());
        }
        check(h, active(Items.DRAGON_HEAD) == 0, "/clear must free the slot");
        dispose(h, player);
        h.succeed();
    }
}
