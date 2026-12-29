package org.bogomips.treasureInc.engine.item;

import org.bogomips.treasureInc.engine.item.Equipment.Kind;
import org.bogomips.treasureInc.engine.item.ItemCatalog.Rarity;
import org.bogomips.treasureInc.engine.material.Materials;
import org.junit.jupiter.api.Test;

import java.util.EnumMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ForgeRecipesTest {

    private static ForgeRecipes recipes() {
        Map<Rarity, ForgeRecipes.Tier> tiers = new EnumMap<>(Rarity.class);
        tiers.put(Rarity.COMMON, new ForgeRecipes.Tier(1, 1, 2));
        tiers.put(Rarity.UNCOMMON, new ForgeRecipes.Tier(2, 2, 4));
        tiers.put(Rarity.RARE, new ForgeRecipes.Tier(4, 4, 6));
        tiers.put(Rarity.EPIC, new ForgeRecipes.Tier(5, 5, 8));
        tiers.put(Rarity.LEGENDARY, new ForgeRecipes.Tier(7, 7, 10));
        Map<Kind, int[]> shares = new EnumMap<>(Kind.class);
        for (Kind kind : Kind.values()) {
            shares.put(kind, new int[] {100, 0});
        }
        shares.put(Kind.BOOTS, new int[] {0, 100});
        shares.put(Kind.ARMOR, new int[] {100, 50});
        shares.put(Kind.RING, new int[] {50, 0});
        return new ForgeRecipes(tiers, shares, Rarity.EPIC, 50);
    }

    @Test
    void aKindAsksForItsMaterialAndTheRarerTheItemTheRarerAndMoreOfIt() {
        ForgeRecipes recipes = recipes();
        assertEquals(Map.of("ingot_1", 2), recipes.of(Kind.HELMET, Rarity.COMMON));
        assertEquals(Map.of("cloth_1", 2), recipes.of(Kind.BOOTS, Rarity.COMMON));
        assertEquals(Map.of("ingot_4", 6), recipes.of(Kind.HELMET, Rarity.RARE));
        assertEquals(Map.of("ingot_1", 2, "cloth_1", 1), recipes.of(Kind.ARMOR, Rarity.COMMON));
        assertEquals(Map.of("ingot_1", 1), recipes.of(Kind.RING, Rarity.COMMON));
    }

    @Test
    void anEpicItemAsksForBothIngotsAndCloth() {
        ForgeRecipes recipes = recipes();
        assertEquals(Map.of("ingot_5", 8, "cloth_5", 4), recipes.of(Kind.HELMET, Rarity.EPIC));
        assertEquals(Map.of("cloth_7", 10, "ingot_7", 5), recipes.of(Kind.BOOTS, Rarity.LEGENDARY));
    }

    @Test
    void everyRecipeAsksForSomethingKnownToTheStore() {
        ForgeRecipes recipes = recipes();
        for (Kind kind : Kind.values()) {
            for (Rarity rarity : Rarity.values()) {
                Map<String, Integer> recipe = recipes.of(kind, rarity);
                assertTrue(!recipe.isEmpty());
                recipe.forEach((material, count) -> {
                    assertTrue(Materials.KINDS.contains(material), material);
                    assertTrue(count >= 1);
                });
            }
        }
        assertEquals(Kind.values().length, recipes.byKind().size());
    }

    /** The reward of the mine in the journal pays exactly one forging of its shield, with the values of application.yml. */
    @Test
    void theJournalPaysTheFirstForging() throws Exception {
        io.smallrye.config.SmallRyeConfig config = new io.smallrye.config.SmallRyeConfigBuilder()
                .withMapping(ForgeRecipesConfig.class).withValidateUnknown(false)
                .withSources(new io.smallrye.config.source.yaml.YamlConfigSource(
                        ForgeRecipesTest.class.getResource("/application.yml"))).build();
        ItemInfo shield = new ItemCatalog(new java.util.Random(1), 325, 0)
                .ordinary(1, Rarity.COMMON, Kind.SHIELD, ItemService.ORDINARY_SHIELD_GRAPHICS);
        assertTrue(ItemCatalog.forgeable(shield));
        var step = org.bogomips.treasureInc.engine.journal.JournalCatalog.get("tutorial").step("mine");
        assertEquals(new ForgeRecipes(config.getConfigMapping(ForgeRecipesConfig.class)).of(shield),
                step.reward().materials());
        assertEquals(config.getValue("engine.forge.costs.common", Integer.class), step.reward().money());
    }

    @Test
    void aSpriteOfTheForgeHasARecipeAndAPotionHasNone() {
        ForgeRecipes recipes = recipes();
        ItemInfo ring = new ItemInfo(1, "a", "b", 2, 100, "common", "t", "t");
        assertEquals(Map.of("ingot_1", 1), recipes.of(ring));
        assertTrue(recipes.of(new ItemInfo(2, "a", "b", 60, 10, "common", "t", "t")).isEmpty());
        assertEquals(Equipment.forgeableSprites().size(), ForgeRecipes.kindsBySprite().size());
    }

    @Test
    void aRecipeNeedsGradesAndACount() {
        Map<Rarity, ForgeRecipes.Tier> tiers = new EnumMap<>(Rarity.class);
        for (Rarity rarity : Rarity.values()) {
            tiers.put(rarity, new ForgeRecipes.Tier(8, 1, 1));
        }
        assertThrows(IllegalArgumentException.class, () -> new ForgeRecipes(tiers, Map.of(), Rarity.EPIC, 50));
    }
}
