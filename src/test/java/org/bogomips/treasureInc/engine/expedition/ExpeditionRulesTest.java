package org.bogomips.treasureInc.engine.expedition;

import io.quarkus.runtime.configuration.DurationConverter;
import io.smallrye.config.SmallRyeConfigBuilder;
import io.smallrye.config.source.yaml.YamlConfigSource;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ExpeditionRulesTest {

    /** The values of application.yml, but for the obstacles: none stands in the way of the expeditions. */
    static ExpeditionConfig config() {
        return config(NO_OBSTACLE);
    }

    static final ExpeditionConfig.Obstacles NO_OBSTACLE = obstacles(2, 0, 0, 0);

    /** The obstacles of application.yml. */
    static final ExpeditionConfig.Obstacles OBSTACLES = obstacles(2, 15, 15, 20);

    static final int DIG_COST = 100;

    /** The timing of application.yml. */
    static final ExpeditionConfig.Timing TIMING = timing(15000, 3);

    static ExpeditionConfig.Timing timing(int walkMs, double maxBoost) {
        return new ExpeditionConfig.Timing() {
            public int walkMs() {
                return walkMs;
            }

            public double maxBoost() {
                return maxBoost;
            }

            public int floorEndMs() {
                return 1500;
            }

            public int encounterEndMs() {
                return 350;
            }

            public int deathMs() {
                return 2000;
            }

            public int toleranceMs() {
                return 1000;
            }
        };
    }

    static ExpeditionConfig.Obstacles obstacles(int spots, int barricade, int monster, int guardian) {
        return new ExpeditionConfig.Obstacles() {
            public int spots() {
                return spots;
            }

            public int barricadeChance() {
                return barricade;
            }

            public int monsterChance() {
                return monster;
            }

            public int guardianChance() {
                return guardian;
            }
        };
    }

    static ExpeditionConfig config(ExpeditionConfig.Obstacles obstacles) {
        return new ExpeditionConfig() {
            public Obstacles obstacles() {
                return obstacles;
            }

            public int gridSize() {
                return 24;
            }

            public int maxDifficulty() {
                return 10;
            }

            public int maxItems() {
                return 15;
            }

            public int costPerFloor() {
                return 100;
            }

            public int xpPerFloor() {
                return 10;
            }

            public Duration digTtl() {
                return Duration.ofHours(24);
            }

            public Duration ttl() {
                return Duration.ofDays(7);
            }

            public int digCost() {
                return DIG_COST;
            }

            public Timing timing() {
                return TIMING;
            }

            public Map<String, Location> locations() {
                return Map.of("mordak", location(1, 880, 110, 10, 0, 0),
                        "gardakan", location(2, 650, 200, 140, 9, 1),
                        "ondrakar", location(3, 450, 280, 220, 45, 5),
                        "vulkarak", location(4, 300, 310, 290, 88, 12));
            }
        };
    }

    static ExpeditionConfig.Location location(int level, Integer... loot) {
        return new ExpeditionConfig.Location() {
            public int level() {
                return level;
            }

            public List<Integer> loot() {
                return List.of(loot);
            }
        };
    }

    private final ExpeditionRules rules = new ExpeditionRules(config());

    private void assertItemCounts(String location, int difficulty, int... countByRarity) {
        for (int rarity = 0; rarity < countByRarity.length; rarity++) {
            assertEquals(countByRarity[rarity], rules.itemCount(location, difficulty, rarity),
                    location + " difficulty " + difficulty + " rarity " + rarity);
        }
    }

    @Test
    void itemCountTable() {
        assertItemCounts("mordak", 1, 1, 1, 1, 1, 2);
        assertItemCounts("ondrakar", 1, 1, 2, 2, 2, 3);
        assertItemCounts("mordak", 5, 4, 5, 6, 7, 8);
        assertItemCounts("gardakan", 5, 5, 6, 8, 9, 10);
        assertItemCounts("ondrakar", 5, 6, 8, 9, 11, 13);
        assertItemCounts("mordak", 10, 8, 9, 11, 13, 15);
        assertItemCounts("gardakan", 10, 10, 13, 15, 15, 15);
        assertItemCounts("ondrakar", 10, 13, 15, 15, 15, 15);
        assertItemCounts("vulkarak", 5, 8, 9, 11, 13, 15);
        assertItemCounts("vulkarak", 10, 15, 15, 15, 15, 15);
    }

    @Test
    void itemCountStaysBetweenOneAndTheMaximum() {
        for (String location : config().locations().keySet()) {
            for (int difficulty = 1; difficulty <= 10; difficulty++) {
                for (int rarity = 0; rarity <= 4; rarity++) {
                    int count = rules.itemCount(location, difficulty, rarity);
                    assertTrue(count >= 1 && count <= 15, location + " " + difficulty + " " + rarity + " : " + count);
                }
            }
        }
    }

    @Test
    void costDependsOnDifficultyAndLocation() {
        assertEquals(1000, rules.cost("gardakan", 5));
        assertEquals(3000, rules.cost("ondrakar", 10));
        assertEquals(4000, rules.cost("vulkarak", 10));
    }

    @Test
    void theFirstLevelIsFree() {
        assertEquals(0, rules.cost("mordak", 1));
        assertEquals(0, rules.cost("mordak", 10));
    }

    @Test
    void lootGetsBetterWithTheLevel() {
        assertEquals(List.of(880, 110, 10, 0, 0), rules.loot("mordak"));
        assertEquals(ExpeditionService.STANDARD_LOOT, rules.loot("gardakan"));
        assertEquals(List.of(450, 280, 220, 45, 5), rules.loot("ondrakar"));
        assertEquals(List.of(300, 310, 290, 88, 12), rules.loot("vulkarak"));
    }

    /** The file itself, not the copy of its values above: a chance forgotten there would only show in the game. */
    @Test
    void theLocationsOfApplicationYmlAreValid() throws Exception {
        ExpeditionConfig real = new SmallRyeConfigBuilder().withMapping(ExpeditionConfig.class).withValidateUnknown(false)
                .withConverter(Duration.class, 200, new DurationConverter())
                .withSources(new YamlConfigSource(ExpeditionRulesTest.class.getResource("/application.yml")))
                .build().getConfigMapping(ExpeditionConfig.class);
        ExpeditionRules realRules = new ExpeditionRules(real);
        assertEquals(config().locations().keySet(), real.locations().keySet());
        for (String location : real.locations().keySet()) {
            // loot() refuses chances that do not add up to 1000
            assertEquals(rules.loot(location), realRules.loot(location), location);
            assertEquals(rules.level(location), realRules.level(location), location);
        }
    }

    @Test
    void aBadLootTableIsRefused() {
        ExpeditionConfig bad = new ExpeditionConfig() {
            public Obstacles obstacles() { return NO_OBSTACLE; }
            public int gridSize() { return 24; }
            public int maxDifficulty() { return 10; }
            public int maxItems() { return 15; }
            public int costPerFloor() { return 100; }
            public int xpPerFloor() { return 10; }
            public Duration digTtl() { return Duration.ofHours(24); }
            public Duration ttl() { return Duration.ofDays(7); }
            public int digCost() { return DIG_COST; }
            public Timing timing() { return TIMING; }
            public Map<String, Location> locations() { return Map.of("mordak", location(1, 900, 50)); }
        };
        assertThrows(IllegalStateException.class, () -> new ExpeditionRules(bad).loot("mordak"));
    }

    @Test
    void experienceDependsOnDifficultyLocationAndRarity() {
        assertEquals(10, rules.xp("mordak", 1, 0));
        assertEquals(12, rules.xp("mordak", 1, 1));
        assertEquals(100, rules.xp("mordak", 10, 0));
        assertEquals(150, rules.xp("gardakan", 5, 2));
        assertEquals(600, rules.xp("ondrakar", 10, 4));
        assertEquals(800, rules.xp("vulkarak", 10, 4));
    }

    @Test
    void rarityTable() {
        assertEquals(0, ExpeditionRules.rarityFromRoll(1));
        assertEquals(0, ExpeditionRules.rarityFromRoll(650));
        assertEquals(1, ExpeditionRules.rarityFromRoll(651));
        assertEquals(1, ExpeditionRules.rarityFromRoll(850));
        assertEquals(2, ExpeditionRules.rarityFromRoll(851));
        assertEquals(2, ExpeditionRules.rarityFromRoll(990));
        assertEquals(3, ExpeditionRules.rarityFromRoll(991));
        assertEquals(3, ExpeditionRules.rarityFromRoll(999));
        assertEquals(4, ExpeditionRules.rarityFromRoll(1000));
    }

    @Test
    void locationNamesIgnoreCase() {
        assertEquals("mordak", rules.locationKey("Mordak"));
        assertEquals("ondrakar", rules.locationKey("ONDRAKAR"));
        assertNull(rules.locationKey("morgoth"));
        assertNull(rules.locationKey(null));
    }

    @Test
    void limits() {
        assertTrue(rules.isValidCase(0));
        assertTrue(rules.isValidCase(23));
        assertFalse(rules.isValidCase(-1));
        assertFalse(rules.isValidCase(24));
        assertTrue(rules.isValidDifficulty(1));
        assertTrue(rules.isValidDifficulty(10));
        assertFalse(rules.isValidDifficulty(0));
        assertFalse(rules.isValidDifficulty(11));
    }
}
