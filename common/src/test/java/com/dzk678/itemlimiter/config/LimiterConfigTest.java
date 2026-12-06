package com.dzk678.itemlimiter.config;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LimiterConfigTest {
    private static final ResourceLocation MACE = ResourceLocation.withDefaultNamespace("mace");
    private static final ResourceLocation ELYTRA = ResourceLocation.withDefaultNamespace("elytra");

    private static LimiterConfig.Settings parse(String json) {
        return LimiterConfig.parse(JsonParser.parseString(json).getAsJsonObject());
    }

    @Test
    void roundTripPreservesEverything() {
        Map<ResourceLocation, Integer> limits = new LinkedHashMap<>();
        limits.put(MACE, 1);
        limits.put(ResourceLocation.fromNamespaceAndPath("create", "wand_of_symmetry"), 3);
        JsonObject examples = new JsonObject();
        examples.addProperty("minecraft:trident", 1);
        LimiterConfig.Settings in = new LimiterConfig.Settings(false, true, false, limits, examples);

        LimiterConfig.Settings out = LimiterConfig.parse(LimiterConfig.toJson(in));

        assertEquals(in, out);
        assertEquals(List.copyOf(limits.keySet()), List.copyOf(out.limits().keySet()), "order is kept");
    }

    @Test
    void emptyDocumentTakesDefaults() {
        LimiterConfig.Settings s = parse("{}");
        assertTrue(s.enableAdvancement());
        assertFalse(s.allowCreativeBypass());
        assertTrue(s.broadcastCraftAlert());
        assertTrue(s.limits().isEmpty());
        assertNull(s.examples());
    }

    @Test
    void missingExamplesAreWrittenFromDefaults() {
        JsonObject json = LimiterConfig.toJson(new LimiterConfig.Settings(true, false, true, Map.of(), null));
        assertTrue(json.getAsJsonObject("_examples").has("minecraft:elytra"));
    }

    @Test
    void itemIdFiltering() {
        LimiterConfig.Settings s = parse("""
                { "limits": {
                    "minecraft:mace": 1,
                    "elytra": 2,
                    "_disabled": 5,
                    "Not A Valid:ID!": 1,
                    "minecraft:trident": "abc",
                    "minecraft:totem_of_undying": 2.5,
                    "minecraft:netherite_sword": {"max": 3},
                    "minecraft:bow": true
                } }""");
        assertEquals(Map.of(MACE, 1, ELYTRA, 2), s.limits(),
                "'_' keys, invalid ids and non-integer values are skipped; a bare path means minecraft:");
    }

    @Test
    void limitValues() {
        LimiterConfig.Settings s = parse("""
                { "limits": { "minecraft:mace": -4, "minecraft:elytra": "3", "minecraft:trident": 0 } }""");
        assertEquals(0, s.limits().get(MACE), "negative limits clamp to 0");
        assertEquals(3, s.limits().get(ELYTRA), "numeric strings are accepted");
        assertEquals(0, s.limits().get(ResourceLocation.withDefaultNamespace("trident")));
    }

    @Test
    void underscoreBlocksAreTemplatesOnly() {
        LimiterConfig.Settings s = parse("""
                { "_examples": { "minecraft:elytra": 2 }, "limits": {} }""");
        assertTrue(s.limits().isEmpty());
        assertNotNull(s.examples());
        assertEquals(2, s.examples().get("minecraft:elytra").getAsInt());
    }

    @Test
    void wrongBooleanTypesFallBackToDefaults() {
        LimiterConfig.Settings s = parse("""
                { "enableAdvancement": {}, "allowCreativeBypass": true, "limits": [] }""");
        assertTrue(s.enableAdvancement());
        assertTrue(s.allowCreativeBypass());
        assertTrue(s.limits().isEmpty(), "a non-object 'limits' is ignored");
    }
}
