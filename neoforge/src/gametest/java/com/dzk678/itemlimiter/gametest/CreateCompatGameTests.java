package com.dzk678.itemlimiter.gametest;

import com.dzk678.itemlimiter.ItemLimiter;
import com.dzk678.itemlimiter.config.LimiterConfig;
import com.dzk678.itemlimiter.data.TrackedLocation;
import com.dzk678.itemlimiter.tracking.LimitManager;
import com.dzk678.itemlimiter.tracking.TrackingIds;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.UUID;

/**
 * Drives Create 6's real {@code RecipeGridHandler.tryToApplyRecipe} (the Mechanical Crafter's craft step) via
 * reflection. Passes trivially when Create is absent; run with {@code ./gradlew runGameTestServer -PwithCreate=true}.
 */
@GameTestHolder(ItemLimiter.MOD_ID)
@PrefixGameTestTemplate(false)
public final class CreateCompatGameTests {

    @SuppressWarnings("unchecked")
    private static ItemStack mechanicalCraftMace(Level level) throws Exception {
        Class<?> handler = Class.forName("com.simibubi.create.content.kinetics.crafter.RecipeGridHandler");
        Class<?> groupedClass = Class.forName("com.simibubi.create.content.kinetics.crafter.RecipeGridHandler$GroupedItems");
        Method apply = handler.getMethod("tryToApplyRecipe", Level.class, groupedClass);
        // Try both vertical orientations of the 1x2 " # / I " pattern.
        for (int dy : new int[]{1, -1}) {
            Object grouped = groupedClass.getDeclaredConstructor().newInstance();
            Field gridField = groupedClass.getDeclaredField("grid");
            gridField.setAccessible(true);
            Map<Object, ItemStack> grid = (Map<Object, ItemStack>) gridField.get(grouped);
            grid.put(org.apache.commons.lang3.tuple.Pair.of(0, 0), new ItemStack(Items.HEAVY_CORE));
            grid.put(org.apache.commons.lang3.tuple.Pair.of(0, dy), new ItemStack(Items.BREEZE_ROD));
            ItemStack result = (ItemStack) apply.invoke(null, level, grouped);
            if (result != null) return result;
        }
        return null;
    }

    @GameTest(template = "empty", batch = "itemlimiter_create")
    public static void mechanicalCrafterRespectsLimit(GameTestHelper h) throws Exception {
        if (!ModList.get().isLoaded("create")) {
            h.succeed();
            return;
        }
        // Loading the class applies BasinRecipeMixin; an invalid injection target would throw here.
        Class.forName("com.simibubi.create.content.processing.basin.BasinRecipe");
        LimiterConfig.setLimit(TrackingIds.key(Items.MACE), 1);
        LimitManager.data().clearItem(TrackingIds.key(Items.MACE));

        ItemStack first = mechanicalCraftMace(h.getLevel());
        if (first == null || !first.is(Items.MACE)) h.fail("Mechanical Crafter should craft a mace below the limit, got " + first);
        if (!LimitManager.isRegistered(first)) h.fail("Mechanical Crafter output must be stamped + registered");

        ItemStack second = mechanicalCraftMace(h.getLevel());
        if (second != null) h.fail("Mechanical Crafter must not craft at the limit, got " + second);

        LimitManager.data().register(TrackingIds.key(Items.MACE), UUID.randomUUID(), 0, TrackedLocation.UNKNOWN, 0);
        h.succeed();
    }
}
