package com.dzk678.itemlimiter.config;

import com.dzk678.itemlimiter.ItemLimiter;
import com.dzk678.itemlimiter.platform.Services;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * {@code config/itemlimiter.json}. Limits are the source of truth for which items are tracked;
 * the per-world ledger of live item UUIDs lives in {@link com.dzk678.itemlimiter.data.ItemLimitSavedData}.
 * <p>
 * Keys starting with {@code _} are ignored by the loader, so {@code _examples} works as a template block.
 */
public final class LimiterConfig {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final String FILE_NAME = "itemlimiter.json";

    private static volatile boolean enableAdvancement = true;
    private static volatile boolean allowCreativeBypass = false;
    private static volatile boolean broadcastCraftAlert = true;
    private static final Map<ResourceLocation, Integer> LIMITS = new LinkedHashMap<>();
    private static JsonObject examples = defaultExamples();

    /** Resolved view used by hot paths. Replaced atomically on every change. */
    private static volatile Map<Item, Integer> itemLimits = Map.of();
    private static volatile Set<String> limitedIds = Set.of();

    private LimiterConfig() {}

    public static Path path() {
        return Services.PLATFORM.configDir().resolve(FILE_NAME);
    }

    // ---------------------------------------------------------------- accessors

    public static boolean enableAdvancement() {
        return enableAdvancement;
    }

    public static boolean allowCreativeBypass() {
        return allowCreativeBypass;
    }

    public static boolean broadcastCraftAlert() {
        return broadcastCraftAlert;
    }

    /** @return the limit for this item, or {@code -1} if it is not limited. */
    public static int limitOf(Item item) {
        Integer limit = itemLimits.get(item);
        return limit == null ? -1 : limit;
    }

    public static boolean isLimited(Item item) {
        return itemLimits.containsKey(item);
    }

    public static boolean hasAnyLimits() {
        return !itemLimits.isEmpty();
    }

    /** Item id strings (e.g. {@code "minecraft:mace"}), used for cheap raw-NBT pre-checks. */
    public static Set<String> limitedIds() {
        return limitedIds;
    }

    public static synchronized Map<ResourceLocation, Integer> limits() {
        return Collections.unmodifiableMap(new LinkedHashMap<>(LIMITS));
    }

    // ---------------------------------------------------------------- mutators (commands)

    public static synchronized void setLimit(ResourceLocation id, int max) {
        LIMITS.put(id, max);
        resolve();
        save();
    }

    public static synchronized boolean removeLimit(ResourceLocation id) {
        boolean removed = LIMITS.remove(id) != null;
        if (removed) {
            resolve();
            save();
        }
        return removed;
    }

    public static synchronized void setEnableAdvancement(boolean value) {
        enableAdvancement = value;
        save();
    }

    // ---------------------------------------------------------------- IO

    public static synchronized void load() {
        Path file = path();
        if (!Files.exists(file)) {
            LIMITS.clear();
            LIMITS.put(BuiltInRegistries.ITEM.getKey(Items.MACE), 1);
            save();
            resolve();
            return;
        }
        try {
            Settings parsed = parse(JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject());
            enableAdvancement = parsed.enableAdvancement();
            allowCreativeBypass = parsed.allowCreativeBypass();
            broadcastCraftAlert = parsed.broadcastCraftAlert();
            LIMITS.clear();
            LIMITS.putAll(parsed.limits());
            if (parsed.examples() != null) examples = parsed.examples();
        } catch (Exception ex) {
            // Never overwrite a file the admin is editing: keep the previous in-memory values.
            ItemLimiter.LOGGER.error("[itemlimiter] Failed to read {} - keeping previous settings", file, ex);
        }
        resolve();
    }

    public static synchronized void save() {
        JsonObject root = toJson(new Settings(enableAdvancement, allowCreativeBypass, broadcastCraftAlert, LIMITS, examples));
        Path file = path();
        try {
            Files.createDirectories(file.getParent());
            Path tmp = file.resolveSibling(FILE_NAME + ".tmp");
            Files.writeString(tmp, GSON.toJson(root), StandardCharsets.UTF_8);
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException ex) {
            ItemLimiter.LOGGER.error("[itemlimiter] Failed to write {}", file, ex);
        }
    }

    // ---------------------------------------------------------------- (de)serialization, no IO or registries

    /** The contents of the config file. {@code examples} is null when the file has no {@code _examples} block. */
    public record Settings(boolean enableAdvancement, boolean allowCreativeBypass, boolean broadcastCraftAlert,
                           Map<ResourceLocation, Integer> limits, @Nullable JsonObject examples) {}

    /**
     * Reads a config document. Keys starting with {@code _}, invalid item ids and non-numeric values are skipped;
     * negative limits are clamped to 0. Missing booleans take their defaults.
     */
    public static Settings parse(JsonObject root) {
        Map<ResourceLocation, Integer> limits = new LinkedHashMap<>();
        if (root.has("limits") && root.get("limits").isJsonObject()) {
            for (Map.Entry<String, JsonElement> e : root.getAsJsonObject("limits").entrySet()) {
                if (e.getKey().startsWith("_")) continue;
                ResourceLocation id = ResourceLocation.tryParse(e.getKey());
                Integer max = intOrNull(e.getValue());
                if (id == null || max == null) {
                    ItemLimiter.LOGGER.warn("[itemlimiter] Ignoring invalid limit entry '{}'", e.getKey());
                    continue;
                }
                limits.put(id, Math.max(0, max));
            }
        }
        JsonObject examples = root.has("_examples") && root.get("_examples").isJsonObject()
                ? root.getAsJsonObject("_examples") : null;
        return new Settings(bool(root, "enableAdvancement", true), bool(root, "allowCreativeBypass", false),
                bool(root, "broadcastCraftAlert", true), limits, examples);
    }

    /** Writes a config document; {@link #parse} of the result yields the same settings. */
    public static JsonObject toJson(Settings settings) {
        JsonObject root = new JsonObject();
        root.addProperty("_comment", "Global Item Limiter. 'limits' maps an item id to the maximum number of that item allowed "
                + "to exist in the whole world at once. Change limits in-game with /itemlimit set|remove, or edit this file "
                + "and restart. Keys starting with '_' are ignored.");
        root.addProperty("enableAdvancement", settings.enableAdvancement());
        root.addProperty("allowCreativeBypass", settings.allowCreativeBypass());
        root.addProperty("broadcastCraftAlert", settings.broadcastCraftAlert());
        JsonObject limits = new JsonObject();
        settings.limits().forEach((id, max) -> limits.addProperty(id.toString(), max));
        root.add("limits", limits);
        root.add("_examples", settings.examples() != null ? settings.examples() : defaultExamples());
        return root;
    }

    /**
     * Maps configured ids to registered items. Call again once registries are complete
     * (server start), because modded items do not exist yet while the config is first loaded.
     */
    public static synchronized void resolve() {
        Map<Item, Integer> resolved = new IdentityHashMap<>();
        Set<String> ids = new java.util.HashSet<>();
        LIMITS.forEach((id, max) -> {
            ids.add(id.toString());
            BuiltInRegistries.ITEM.getOptional(id).ifPresentOrElse(
                    item -> resolved.put(item, max),
                    () -> ItemLimiter.LOGGER.debug("[itemlimiter] Item '{}' is not registered (yet); limit inactive", id));
        });
        itemLimits = Collections.unmodifiableMap(resolved);
        limitedIds = Set.copyOf(ids);
    }

    @Nullable
    private static Integer intOrNull(JsonElement e) {
        if (!e.isJsonPrimitive() || e.getAsJsonPrimitive().isBoolean()) return null;
        try {
            return new java.math.BigDecimal(e.getAsString().trim()).intValueExact(); // 3 and "3"; not 2.5 or "abc"
        } catch (ArithmeticException | NumberFormatException ex) {
            return null;
        }
    }

    private static boolean bool(JsonObject o, String key, boolean def) {
        return o.has(key) && o.get(key).isJsonPrimitive() ? o.get(key).getAsBoolean() : def;
    }

    private static JsonObject defaultExamples() {
        JsonObject ex = new JsonObject();
        ex.addProperty("_comment", "Templates only - these are NOT active. Copy an entry into 'limits' (or use "
                + "/itemlimit set <item> <max>) to enable it. Any registered item id works, including modded ones.");
        ex.addProperty("minecraft:elytra", 2);
        ex.addProperty("minecraft:totem_of_undying", 5);
        ex.addProperty("minecraft:enchanted_golden_apple", 16);
        ex.addProperty("minecraft:netherite_sword", 3);
        ex.addProperty("minecraft:trident", 1);
        ex.addProperty("create:wand_of_symmetry", 1);
        ex.addProperty("sophisticatedbackpacks:netherite_backpack", 4);
        return ex;
    }
}
