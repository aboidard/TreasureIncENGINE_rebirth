package org.bogomips.treasureInc.engine.item;

import org.bogomips.treasureInc.engine.item.Equipment.Kind;
import org.bogomips.treasureInc.engine.item.ItemCatalog.Rarity;
import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ItemLevelTest {

    @Test
    void generatedItemsAreOfLevelOneAndTheLevelIsNotSent() {
        ItemCatalog catalog = new ItemCatalog(new Random(1), 325, 100);
        ItemInfo item = catalog.generateEquipment(1, Rarity.RARE);
        assertEquals(1, item.level());
        assertFalse(item.toMap().containsKey("level"));
        assertEquals(3, catalog.generateEquipment(1, Rarity.RARE, 3).level());
        assertEquals(3, catalog.generate(1, Rarity.COMMON, 3).level());
    }

    @Test
    void anItemWithoutLevelIsOfLevelOne() {
        assertEquals(1, new ItemInfo(1, "n", null, "d", 1, 1, "common", "t", "t", null, 0).level());
    }

    @Test
    void theTableGivesTheStatsOfTheLevelOrOfTheHighestBelowIt() {
        for (Kind kind : Kind.values()) {
            for (Rarity rarity : Rarity.values()) {
                assertEquals(ItemStatsTable.of(kind, rarity, 1), ItemStatsTable.of(kind, rarity, 7));
            }
        }
        assertEquals(1, ItemStatsTable.of(Kind.SWORD, Rarity.COMMON, 1).min());
        assertEquals(50, ItemStatsTable.of(Kind.SWORD, Rarity.LEGENDARY, 1).max());
        assertTrue(ItemStatsTable.of(Kind.RING, Rarity.EPIC, 1).luckChance() == 0);
    }
}
