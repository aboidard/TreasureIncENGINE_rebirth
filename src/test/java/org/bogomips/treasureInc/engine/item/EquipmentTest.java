package org.bogomips.treasureInc.engine.item;

import org.bogomips.treasureInc.engine.item.Equipment.Kind;
import org.bogomips.treasureInc.engine.item.Equipment.Skill;
import org.bogomips.treasureInc.engine.item.Equipment.Skill.Family;
import org.bogomips.treasureInc.engine.item.Equipment.Slot;
import org.bogomips.treasureInc.engine.item.ItemCatalog.Rarity;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

class EquipmentTest {

    /** Number of item sprites of the Unity client (engine.items.graphics-count). */
    private static final int GRAPHICS_COUNT = 325;
    private static final Set<String> SKILL_IDS =
            Arrays.stream(Skill.values()).map(Skill::id).collect(Collectors.toSet());

    @Test
    void noItemIsEquipableWhenTheChanceIsZero() {
        ItemCatalog catalog = new ItemCatalog(new Random(1), GRAPHICS_COUNT, 0);
        for (int id = 0; id < 500; id++) {
            ItemInfo item = catalog.generate(id);
            assertTrue(item.graphics() < Equipment.SHEET_SPRITES, "a skin of equipment on an ordinary item");
            assertNull(item.stats());
            assertFalse(item.equipable());
            assertNull(item.toMap().get("stats"));
        }
    }

    @Test
    void anEquipmentHasTheSlotTheStatAndASpriteOfItsKind() {
        ItemCatalog catalog = new ItemCatalog(new Random(2), GRAPHICS_COUNT, 100);
        Set<Slot> seen = EnumSet.noneOf(Slot.class);
        Set<String> skills = new HashSet<>();
        for (int id = 0; id < 3000; id++) {
            ItemInfo item = catalog.generate(id);
            assertTrue(item.equipable());
            Map<String, Object> stats = item.stats();
            int slot = Equipment.slot(stats);
            Kind kind = kindOf(slot);
            seen.add(kind.slot);
            assertTrue(kind.graphics.contains(item.graphics()), item.graphics() + " is not a sprite of " + kind);
            assertTrue(kind.nouns.stream().anyMatch(n -> item.name().equals(ItemCatalog.key("noun.", n.split(",")[0]))), item.name());

            int value = (Integer) stats.get(kind.stat);
            int[] range = range(Rarity.fromValue(item.rarity()));
            assertTrue(value >= range[0] && value <= range[1], item.rarity() + " " + kind.stat + " " + value);
            for (Map.Entry<String, Object> stat : stats.entrySet()) {
                switch (stat.getKey()) {
                    case "slot", "for", "con", "agi", "luk" -> assertTrue((Integer) stat.getValue() >= 1);
                    case "spe1", "spe2" -> {
                        Skill skill = Skill.fromId(stat.getValue());
                        assertNotNull(skill, "unknown skill " + stat.getValue());
                        assertTrue(skill.fits(kind), kind + " cannot carry " + skill);
                        skills.add((String) stat.getValue());
                    }
                    default -> fail("unexpected stat " + stat.getKey());
                }
            }
            if (stats.containsKey("spe2")) {
                assertNotEquals(stats.get("spe1"), stats.get("spe2"), "the same skill twice");
            }
            assertSame(stats, item.toMap().get("stats"));
        }
        assertEquals(EnumSet.allOf(Slot.class), seen, "every slot has its equipment");
        Set<String> onItems = new java.util.HashSet<>(SKILL_IDS);
        onItems.remove(Skill.HEALING_AURA_1.id()); // the skill of some characters only
        assertEquals(onItems, skills, "every skill but those of the characters can be found on an item");
    }

    /** Icons of the sprite sheet that show no equipment: ores, potions, ingots, keys, tools, herbs, books... */
    private static final List<Integer> NOT_EQUIPMENT = List.of(38, 46, 47, 48, 49, 50, 51, 52, 58, 59, 64, 65, 71,
            72, 77, 78, 80, 81, 82, 83, 84, 85, 141, 142, 153, 155, 160, 161, 162, 168, 175, 180);

    @Test
    void aForgedItemIsAnEquipmentOfItsRarityThatKeepsWhatItWas() {
        ItemCatalog catalog = new ItemCatalog(new Random(6), GRAPHICS_COUNT, 0);
        for (Rarity rarity : Rarity.values()) {
            Set<Slot> seen = EnumSet.noneOf(Slot.class);
            for (int sprite : Equipment.forgeableSprites()) {
                Equipment.Forgeable forgeable = Equipment.forgeable(Integer.valueOf(sprite));
                ItemInfo ordinary = new ItemInfo(sprite, "noun.babiole", "adj.terne", "item.desc.common.4", sprite, 1500,
                        rarity.value(), "2026-01-01T00:00:00Z", "2026-01-01T00:00:00Z", null);
                ItemInfo forged = catalog.forge(ordinary);

                assertTrue(forged.equipable());
                assertEquals(sprite, forged.id());
                assertEquals(sprite, forged.graphics(), "it keeps its sprite");
                assertEquals(rarity.value(), forged.rarity());
                assertEquals(1500, forged.price());
                assertEquals("item.desc.common.4", forged.description());
                assertEquals("2026-01-01T00:00:00Z", forged.createdAt());

                Kind kind = kindOf(Equipment.slot(forged.stats()));
                assertEquals(forgeable.kind(), kind, "the kind its icon shows");
                seen.add(kind.slot);
                if (kind.graphics.contains(sprite)) {
                    assertTrue(forgeable.nouns().stream()
                                    .anyMatch(n -> forged.name().equals(ItemCatalog.key("noun.", n.split(",")[0]))),
                            forged.name());
                } else {
                    assertEquals(ordinary.name(), forged.name(), "a lookalike keeps its name");
                    assertEquals(ordinary.adjective(), forged.adjective());
                }
                int value = (Integer) forged.stats().get(kind.stat);
                int[] range = range(rarity);
                assertTrue(value >= range[0] && value <= range[1], rarity + " " + kind.stat + " " + value);
                for (Map.Entry<String, Object> stat : forged.stats().entrySet()) {
                    if (stat.getKey().startsWith("spe")) {
                        assertTrue(Skill.fromId(stat.getValue()).fits(kind), kind + " cannot carry " + stat.getValue());
                    }
                }
            }
            assertEquals(EnumSet.allOf(Slot.class), seen, "every slot has icons the forge accepts");
        }
        // the rarer, the more often a skill: always one on a legendary item
        assertTrue(catalog.forge(new ItemInfo(1, "n", "d", 1, 1, "legendary", "t", "t")).stats().containsKey("spe1"));
    }

    @Test
    void aForgedItemHasTheKindOfItsSprite() {
        ItemCatalog catalog = new ItemCatalog(new Random(7), GRAPHICS_COUNT, 0);
        for (Kind kind : Kind.values()) {
            for (int sprite : kind.graphics) {
                if (sprite >= Equipment.SHEET_SPRITES) {
                    continue;
                }
                ItemInfo forged = catalog.forge(new ItemInfo(1, "noun.babiole", "adj.terne", "d", sprite, 1, "epic", "t", "t", null));
                assertEquals(kind.slot.number(), Equipment.slot(forged.stats()), "sprite " + sprite);
                assertTrue(kind.nouns.stream().anyMatch(n -> forged.name().equals(ItemCatalog.key("noun.", n.split(",")[0]))),
                        "named after its kind: " + forged.name());
            }
            for (int sprite : kind.lookalikes) {
                ItemInfo forged = catalog.forge(new ItemInfo(1, "noun.bijou", "adj.prodigieux", "d", sprite, 1, "epic", "t", "t", null));
                assertEquals(kind.slot.number(), Equipment.slot(forged.stats()), "sprite " + sprite);
                assertEquals("noun.bijou", forged.name(), "a lookalike keeps its name");
            }
        }
        // the crowns are helmets, the axes weapons
        assertEquals(Slot.HEAD.number(), Equipment.slot(
                catalog.forge(new ItemInfo(1, "bijou prodigieux", "d", 35, 1, "epic", "t", "t")).stats()));
        assertEquals(Slot.WEAPON.number(), Equipment.slot(
                catalog.forge(new ItemInfo(1, "bricole étrange", "d", 112, 1, "epic", "t", "t")).stats()));
        // a sprite that looks like no equipment (a potion) cannot be forged
        assertFalse(Equipment.forgeable(60));
        assertThrows(IllegalArgumentException.class,
                () -> catalog.forge(new ItemInfo(1, "curiosité fade", "d", 60, 1, "rare", "t", "t")));
    }

    @Test
    void theForgeAcceptsTheSpritesOfTheKindsAndTheirLookalikesOnly() {
        List<Integer> sprites = Equipment.forgeableSprites();
        Set<Integer> expected = new HashSet<>();
        for (Kind kind : Kind.values()) {
            expected.addAll(kind.graphics);
            expected.addAll(kind.lookalikes);
        }
        assertEquals(expected, new HashSet<>(sprites));
        assertEquals(sprites.stream().sorted().toList(), sprites, "in increasing order");
        for (int sprite = 0; sprite < GRAPHICS_COUNT; sprite++) {
            assertEquals(expected.contains(sprite), Equipment.forgeable(sprite), "sprite " + sprite);
        }
        // potions, gems... are not forgeable; crowns and axes are
        assertFalse(sprites.contains(60));
        assertTrue(sprites.containsAll(List.of(35, 112)));
        assertNull(Equipment.forgeable(null));
        assertNull(Equipment.forgeable(Integer.valueOf(-1)));
    }

    @Test
    void theForgeRefusesAnIconThatShowsNoEquipmentOrIsAlreadyEquipment() {
        ItemCatalog catalog = new ItemCatalog(new Random(7), GRAPHICS_COUNT, 0);
        for (int sprite : NOT_EQUIPMENT) {
            ItemInfo potion = new ItemInfo(1, "potion fade", "d", sprite, 10, "rare", "t", "t");
            assertFalse(ItemCatalog.forgeable(potion));
            assertThrows(IllegalArgumentException.class, () -> catalog.forge(potion));
        }
        ItemInfo ring = new ItemInfo(1, "anneau terne", "d", 0, 10, "rare", "t", "t");
        assertTrue(ItemCatalog.forgeable(ring));
        assertFalse(ItemCatalog.forgeable(catalog.forge(ring)), "an equipment is not forged twice");
    }

    @Test
    void aSpriteBelongsToOneKindAndTheHelmetsAreNotArmors() {
        Set<Integer> seen = new HashSet<>();
        for (Kind kind : Kind.values()) {
            for (int sprite : kind.graphics) {
                assertTrue(seen.add(sprite), "sprite " + sprite + " is in two kinds");
            }
        }
        for (Kind kind : Kind.values()) {
            for (int sprite : kind.lookalikes) {
                assertTrue(sprite < Equipment.SHEET_SPRITES, "lookalike " + sprite + " is not in the sheet");
                assertTrue(seen.add(sprite), "sprite " + sprite + " is in two kinds");
            }
        }
        assertEquals(List.of(126, 131), Kind.ARMOR.graphics.stream().filter(s -> s < Equipment.SHEET_SPRITES).toList());
        assertTrue(Kind.HELMET.graphics.containsAll(List.of(130, 133, 134)));
        assertTrue(Kind.BOOTS.graphics.contains(132));
    }

    @Test
    void everyKindHasItsSkinsAfterTheSpritesOfTheSheet() {
        Set<Integer> skins = new HashSet<>();
        for (Kind kind : Kind.values()) {
            List<Integer> drawn = kind.graphics.stream().filter(s -> s >= Equipment.SHEET_SPRITES).toList();
            assertEquals(Equipment.SKINS_PER_KIND, drawn.size(), kind + " skins");
            assertEquals(Equipment.SHEET_SPRITES + kind.ordinal() * Equipment.SKINS_PER_KIND, drawn.get(0));
            assertTrue(kind.graphics.size() >= 15, kind + " has few sprites");
            skins.addAll(drawn);
        }
        // the skins follow each other up to the number of sprites of the client
        assertEquals(GRAPHICS_COUNT - Equipment.SHEET_SPRITES, skins.size());
        assertTrue(skins.stream().allMatch(s -> s < GRAPHICS_COUNT));
        // a client that only has the sheet gets none of them
        assertTrue(Equipment.sprites(Equipment.SHEET_SPRITES).values().stream()
                .allMatch(sprites -> sprites.stream().allMatch(s -> s < Equipment.SHEET_SPRITES)));
    }

    @Test
    void aSkillOnlyComesOnTheItemsThatSuitIt() {
        assertEquals(List.of(Family.FINISH_HIM, Family.BERSERK, Family.RIPOSTE, Family.DOUBLE_STRIKE, Family.AMBUSH,
                Family.POISON, Family.DRAIN, Family.SHARP), Kind.SWORD.skills());
        assertEquals(List.of(Family.SWIFT, Family.DODGE), Kind.BOOTS.skills());
        assertTrue(Kind.SHIELD.skills().contains(Family.ENGAGEMENT));
        assertFalse(Kind.SWORD.skills().contains(Family.LUCK_CHARM));
        assertFalse(Kind.RING.skills().contains(Family.POISON));
        for (Kind kind : Kind.values()) {
            assertTrue(kind.skills().size() >= 2, kind + " has few skills");
        }
    }

    @Test
    void aRarerEquipmentHasASkillMoreOften() {
        int before = 0;
        for (Rarity rarity : Rarity.values()) {
            assertTrue(Equipment.skillChance(rarity) > before);
            before = Equipment.skillChance(rarity);
        }
        assertEquals(100, Equipment.skillChance(Rarity.LEGENDARY));
        Random random = new Random(5);
        for (int i = 0; i < 100; i++) {
            assertTrue(Equipment.randomStats(Kind.SWORD, Rarity.LEGENDARY, random).containsKey("spe1"));
        }
    }

    @Test
    void aboutOneItemOutOfTwentyIsEquipable() {
        ItemCatalog catalog = new ItemCatalog(new Random(3), GRAPHICS_COUNT, 5);
        int equipable = 0;
        for (int id = 0; id < 20000; id++) {
            if (catalog.generate(id).equipable()) {
                equipable++;
            }
        }
        assertTrue(equipable > 800 && equipable < 1200, equipable + " equipable items out of 20000");
    }

    @Test
    void onlyTheSpritesTheClientHasAreUsed() {
        // the rings 0..6 are the only equipment sprites below 7
        ItemCatalog catalog = new ItemCatalog(new Random(4), 7, 100);
        for (int id = 0; id < 200; id++) {
            ItemInfo item = catalog.generate(id);
            assertEquals(Slot.RING.number(), Equipment.slot(item.stats()));
            assertTrue(item.graphics() < 7);
        }
        assertEquals(List.of(Kind.RING), List.copyOf(Equipment.sprites(7).keySet()));
        assertTrue(Equipment.sprites(GRAPHICS_COUNT).keySet().containsAll(EnumSet.allOf(Kind.class)));
    }

    @Test
    void theSlotNumbersAndSkillIdsAreStoredSoTheyNeverChange() {
        assertEquals(1, Slot.HEAD.number());
        assertEquals(2, Slot.ARMOR.number());
        assertEquals(3, Slot.WEAPON.number());
        assertEquals(4, Slot.SHIELD.number());
        assertEquals(5, Slot.BOOTS.number());
        assertEquals(6, Slot.GLOVES.number());
        assertEquals(7, Slot.RING.number());
        assertEquals(8, Slot.AMULET.number());
        assertEquals(9, Slot.TALISMAN.number());
        assertFalse(Slot.isValid(0));
        assertTrue(Slot.isValid(1));
        assertTrue(Slot.isValid(9));
        assertFalse(Slot.isValid(10));
        assertEquals("luck_charm_1", Skill.LUCK_CHARM_1.id());
        assertEquals("luck_charm", Family.LUCK_CHARM.id());
        assertEquals("for", Equipment.STRENGTH);
        assertEquals("con", Equipment.CONSTITUTION);
        assertEquals("agi", Equipment.AGILITY);
        assertEquals("luk", Equipment.LUCK);
    }

    @Test
    void swordsGiveStrengthShieldsAndArmorsConstitutionBootsAgility() {
        assertEquals("agi", Kind.BOOTS.stat);
        assertEquals(Slot.BOOTS, Kind.BOOTS.slot);
        assertEquals("for", Kind.SWORD.stat);
        assertEquals(Slot.WEAPON, Kind.SWORD.slot);
        assertEquals("con", Kind.SHIELD.stat);
        assertEquals(Slot.SHIELD, Kind.SHIELD.slot);
        assertEquals("con", Kind.ARMOR.stat);
        assertEquals(Slot.ARMOR, Kind.ARMOR.slot);
    }

    @Test
    void readsTheStats() {
        assertNull(Equipment.slot(null));
        assertNull(Equipment.slot(Map.of("for", 3)));
        assertEquals(3, Equipment.slot(Map.of("slot", 3, "for", 3)));
        assertFalse(Equipment.hasSkill(null, Family.LUCK_CHARM));
        // "breakable" no longer exists: an item that still says so has no skill, and the engine does not fail
        assertFalse(Equipment.hasSkill(Map.of("slot", 7, "spe1", "breakable"), Family.LUCK_CHARM));
        assertTrue(Equipment.hasSkill(Map.of("slot", 7, "spe1", "breakable", "spe2", "luck_charm_1"), Family.LUCK_CHARM));
        // the ids stored before the levels have none: the first level
        assertTrue(Equipment.hasSkill(Map.of("slot", 7, "spe1", "luck_charm"), Family.LUCK_CHARM));
        assertSame(Skill.LUCK_CHARM_1, Equipment.skill(Map.of("slot", 7, "spe2", "luck_charm"), Family.LUCK_CHARM));
        assertNull(Equipment.skill(Map.of("slot", 7), Family.LUCK_CHARM));
        assertEquals(Set.of(), Equipment.skills(Map.of("slot", 7, "spe1", "breakable")));
        // only the "spe" keys are skills
        assertFalse(Equipment.hasSkill(Map.of("slot", 7, "note", "luck_charm_1"), Family.LUCK_CHARM));

        assertEquals(0, Equipment.stat(null, "agi"));
        assertEquals(0, Equipment.stat(Map.of("for", 3), "agi"));
        assertEquals(4, Equipment.stat(Map.of("slot", 5, "agi", 4), "agi"));
        assertEquals(Set.of(), Equipment.skills(null));
        assertEquals(Set.of(Skill.SWIFT_1, Skill.DODGE_1),
                Equipment.skills(Map.of("slot", 5, "spe1", "swift", "spe2", "dodge", "spe3", "unknown", "note", "ambush")));
    }

    private static Kind kindOf(int slot) {
        for (Kind kind : Kind.values()) {
            if (kind.slot.number() == slot) {
                return kind;
            }
        }
        throw new AssertionError("no kind for slot " + slot);
    }

    private static int[] range(Rarity rarity) {
        return switch (rarity) {
            case COMMON -> new int[]{1, 5};
            case UNCOMMON -> new int[]{4, 10};
            case RARE -> new int[]{8, 18};
            case EPIC -> new int[]{15, 30};
            case LEGENDARY -> new int[]{30, 50};
        };
    }
}
