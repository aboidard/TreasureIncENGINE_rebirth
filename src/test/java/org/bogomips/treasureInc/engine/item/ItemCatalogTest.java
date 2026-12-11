package org.bogomips.treasureInc.engine.item;

import org.bogomips.treasureInc.engine.tutorial.Tutorial;
import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ItemCatalogTest {

    @Test
    void aKeyIsTheWordWithoutAccentsAndPunctuation() {
        assertEquals("noun.porte_bonheur", ItemCatalog.key("noun.", "porte-bonheur"));
        assertEquals("noun.chef_d_oeuvre", ItemCatalog.key("noun.", "chef-d'oeuvre"));
        assertEquals("adj.etincelant", ItemCatalog.key("adj.", "étincelant"));
        assertEquals("adj.d_exception", ItemCatalog.key("adj.", "d'exception"));
        assertEquals("noun.paire_de_bottes", ItemCatalog.key("noun.", "paire de bottes"));
    }

    @Test
    void aGeneratedItemHasOnlyKeys() {
        ItemCatalog catalog = new ItemCatalog(new Random(3), 200, 50);
        for (int id = 0; id < 2000; id++) {
            ItemInfo item = catalog.generate(id);
            assertTrue(item.name().matches("noun\\.[a-z0-9_]+"), item.name());
            assertTrue(item.adjective().matches("adj\\.[a-z0-9_]+(\\.f)?"), item.adjective());
            assertTrue(item.description().matches("item\\.desc\\.(common|uncommon|rare|epic|legendary)\\.\\d+"),
                    item.description());
            assertTrue(item.description().contains("." + item.rarity() + "."), "the description of its rarity");
        }
    }

    @Test
    void anAdjectiveAgreesWithAFeminineNounWhenItHasAFeminineForm() {
        ItemCatalog catalog = new ItemCatalog(new Random(5), 200, 0);
        boolean agreed = false;
        for (int id = 0; id < 2000; id++) {
            ItemInfo item = catalog.generate(id, ItemCatalog.Rarity.COMMON);
            boolean feminineNoun = item.name().matches("noun\\.(babiole|breloque|broutille|bricole|curiosite|etrangete|bizarrerie|decoration)");
            if (!feminineNoun) {
                assertTrue(!item.adjective().endsWith(".f"), item.name() + " " + item.adjective());
            } else if (item.adjective().endsWith(".f")) {
                agreed = true;
            }
        }
        assertTrue(agreed, "feminine forms are used");
    }

    @Test
    void anItemWithTextsInsteadOfKeysGetsKeysAndKeepsTheRest() {
        ItemCatalog catalog = new ItemCatalog(new Random(7), 200, 100);
        ItemInfo equipment = catalog.generate(0, ItemCatalog.Rarity.RARE);
        ItemInfo old = new ItemInfo(0, "n'importe quel texte", "Une description.", equipment.graphics(),
                equipment.price(), equipment.rarity(), "then", "then", equipment.stats());

        ItemInfo item = catalog.withKeys(old);

        assertTrue(item.name().matches("noun\\.[a-z0-9_]+"), item.name());
        assertTrue(item.adjective().startsWith("adj."), item.adjective());
        assertTrue(item.description().startsWith("item.desc.rare."), item.description());
        assertEquals(old.graphics(), item.graphics());
        assertEquals(old.price(), item.price());
        assertEquals(old.stats(), item.stats());
    }

    @Test
    void anItemWithKeysIsNotChanged() {
        ItemCatalog catalog = new ItemCatalog(new Random(9), 200, 50);
        ItemInfo item = catalog.generate(1);
        assertEquals(item, catalog.withKeys(item));
        Tutorial.chests("now").stream().flatMap(java.util.List::stream)
                .forEach(trinket -> assertEquals(trinket, catalog.withKeys(trinket)));
    }

    @Test
    void theDatabaseKeepsOnlyTheIndexOfADescription() {
        assertEquals("3", ItemCatalog.storedDescription("item.desc.common.3", "common"));
        assertEquals("3", ItemCatalog.storedDescription("item.desc.common.3", "Common"));
        assertEquals("item.desc.common.3", ItemCatalog.descriptionKey("3", "Common"));
        assertEquals("item.desc.legendary.10", ItemCatalog.descriptionKey("10", "legendary"));
        ItemCatalog catalog = new ItemCatalog(new Random(11), 200, 50);
        for (int id = 0; id < 2000; id++) {
            ItemInfo item = catalog.generate(id);
            String stored = ItemCatalog.storedDescription(item.description(), item.rarity());
            assertTrue(stored.matches("\\d+"), stored);
            assertEquals(item.description(), ItemCatalog.descriptionKey(stored, item.rarity()));
        }
    }

    @Test
    void aDescriptionThatTheIndexCannotGiveBackIsKeptWhole() {
        assertEquals("item.tutorial.map.desc", ItemCatalog.storedDescription("item.tutorial.map.desc", "common"));
        assertEquals("item.desc.rare.3", ItemCatalog.storedDescription("item.desc.rare.3", "common"));
        assertEquals("item.desc.common.3", ItemCatalog.storedDescription("item.desc.common.3", null));
        assertNull(ItemCatalog.storedDescription(null, "common"));
    }

    @Test
    void aWholeKeyStillInTheDatabaseIsReadAsItIs() {
        assertEquals("item.desc.common.3", ItemCatalog.descriptionKey("item.desc.common.3", "Common"));
        assertEquals("item.tutorial.map.desc", ItemCatalog.descriptionKey("item.tutorial.map.desc", "common"));
        assertNull(ItemCatalog.descriptionKey(null, "common"));
    }

    @Test
    void anIndexPastTheListOfTheRarityWrapsAround() {
        // 8 uncommon descriptions: a common item turned uncommon by hand
        assertEquals("item.desc.uncommon.3", ItemCatalog.descriptionKey("51", "uncommon"));
    }

    @Test
    void theItemsOfTheTutorialHaveTheirKeys() {
        Tutorial.chests("now").stream().flatMap(java.util.List::stream).forEach(item -> {
            assertTrue(item.name().matches("item\\.tutorial\\.\\w+\\.name"), item.name());
            assertTrue(item.description().matches("item\\.tutorial\\.\\w+\\.desc"), item.description());
            assertNull(item.adjective());
        });
    }
}
