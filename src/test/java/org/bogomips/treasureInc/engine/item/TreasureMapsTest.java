package org.bogomips.treasureInc.engine.item;

import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class TreasureMapsTest {

    @Test
    void thereIsAMapOfEachRarityButCommonAfterTheSprites() {
        assertEquals(325, TreasureMaps.graphics("uncommon"));
        assertEquals(326, TreasureMaps.graphics("rare"));
        assertEquals(327, TreasureMaps.graphics("epic"));
        assertEquals(328, TreasureMaps.graphics("legendary"));
        assertFalse(TreasureMaps.isRarity("common"));
        assertThrows(IllegalArgumentException.class, () -> TreasureMaps.graphics("common"));
    }

    @Test
    void aMapIsNeitherEquipableNorForgeable() {
        for (String rarity : TreasureMaps.RARITIES) {
            ItemInfo map = TreasureMaps.of(rarity, "t");
            assertTrue(TreasureMaps.isMap(map));
            assertFalse(map.equipable());
            assertFalse(ItemCatalog.forgeable(map), rarity);
            assertNull(Equipment.forgeable(map.graphics()), rarity);
            assertFalse(Equipment.forgeable((int) map.graphics()), rarity);
            assertEquals(rarity, map.rarity());
            assertTrue(ItemCatalog.isKey(map.name()) && ItemCatalog.isKey(map.description()));
        }
        assertFalse(Equipment.forgeableSprites().contains(TreasureMaps.FIRST_GRAPHICS));
    }

    @Test
    void aRandomItemIsNeverAMap() {
        ItemCatalog catalog = new ItemCatalog(new Random(1), 325, 50);
        for (int i = 0; i < 5000; i++) {
            ItemInfo item = catalog.generate(i);
            assertFalse(TreasureMaps.isMap(item));
            assertTrue(item.graphics() < TreasureMaps.FIRST_GRAPHICS);
        }
    }

    @Test
    void anOrdinaryItemWithTheSpriteOfAMapIsNoMap() {
        assertFalse(TreasureMaps.isMap(new ItemInfo(1, "noun.babiole", "d", 325, 10, "rare", "t", "t")));
        assertFalse(TreasureMaps.isMap(null));
    }
}
