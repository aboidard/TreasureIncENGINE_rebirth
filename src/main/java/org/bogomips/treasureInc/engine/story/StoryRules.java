package org.bogomips.treasureInc.engine.story;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.random.RandomGenerator;
import java.util.stream.IntStream;

/**
 * The rules of the story mode: the map of each location, what a case gives when it is done again, and the treasure
 * maps found in the chests.
 */
@ApplicationScoped
public class StoryRules {

    /** The rarities of the treasure maps, in the order of {@link StoryConfig#treasureMapChances()}. */
    public static final List<String> MAP_RARITIES = List.of("uncommon", "rare", "epic", "legendary");

    private final Map<String, StoryMap.Layout> layouts = new HashMap<>();
    private final Map<String, String> regionOfLocation = new HashMap<>();
    private final String defaultRegion;
    private final Map<String, String> unlockAfter = new HashMap<>();
    private final int unlockCompleted;
    private final int lootStepPercent;
    private final int minLootPercent;
    private final List<Integer> mapChances;

    @Inject
    public StoryRules(StoryConfig config) {
        config.regions().forEach((key, region) -> {
            String name = key.toLowerCase(Locale.ROOT);
            layouts.put(name, new StoryMap.Layout(name, region.columns(), region.rows(),
                    region.villageRow() * region.columns() + region.villageColumn()));
            if (region.villageColumn() < 0 || region.villageColumn() >= region.columns()) {
                throw new IllegalArgumentException("engine.story.regions." + key + ": the village is off the grid");
            }
            region.locations().forEach(location -> regionOfLocation.put(location.toLowerCase(Locale.ROOT), name));
            region.unlockAfter().ifPresent(before -> unlockAfter.put(name, before.toLowerCase(Locale.ROOT)));
        });
        unlockAfter.forEach((region, before) -> {
            if (!layouts.containsKey(before)) {
                throw new IllegalArgumentException("engine.story.regions." + region + ".unlock-after: no region " + before);
            }
        });
        this.unlockCompleted = config.unlockCompleted();
        if (unlockCompleted < 0) {
            throw new IllegalArgumentException("engine.story.unlock-completed must be positive");
        }
        this.defaultRegion = config.defaultRegion().toLowerCase(Locale.ROOT);
        if (!layouts.containsKey(defaultRegion)) {
            throw new IllegalArgumentException("engine.story.default-region: no region " + defaultRegion);
        }
        this.lootStepPercent = config.lootStepPercent();
        this.minLootPercent = config.minLootPercent();
        if (lootStepPercent < 0 || minLootPercent < 0 || minLootPercent > 100) {
            throw new IllegalArgumentException("engine.story: loot-step-percent and min-loot-percent must be "
                    + "positive, min-loot-percent at most 100");
        }
        this.mapChances = List.copyOf(config.treasureMapChances());
        if (mapChances.size() != MAP_RARITIES.size() || mapChances.stream().anyMatch(c -> c < 0)
                || mapChances.stream().mapToInt(Integer::intValue).sum() > 1000) {
            throw new IllegalArgumentException("engine.story.treasure-map-chances: 4 chances in per mille, "
                    + "adding up to at most 1000: " + mapChances);
        }
    }

    /** The region whose cases unlock this one (lowercase key); null when it is open from the start. */
    public String unlockAfter(String region) {
        return region == null ? null : unlockAfter.get(region.toLowerCase(Locale.ROOT));
    }

    /** How many cases of the region before must be finished ({@link #isFinished}) to unlock a region. */
    public int unlockCompleted() {
        return unlockCompleted;
    }

    /**
     * Whether a region is unlocked for a player with these maps: open from the start, or unlock-completed cases of
     * the region before finished ({@link #isFinished}).
     */
    public boolean isUnlocked(String region, StoryStore.Atlas atlas) {
        return unlockProgress(region, atlas) >= unlockCompleted || unlockAfter(region) == null;
    }

    /** How many cases of the region before this one the player finished (0 when none comes before). */
    public int unlockProgress(String region, StoryStore.Atlas atlas) {
        String before = unlockAfter(region);
        return before == null ? 0 : (int) atlas.map(layouts.get(before)).passes().values().stream()
                .filter(passes -> passes != null && isFinished(passes)).count();
    }

    /** Below so many cases never done, doing any case again counts as a new one (see {@link #countsAsNew}). */
    static final int FEW_CASES = 3;

    /**
     * Whether a case done to its end now counts as a new one (what a journal asks for): it was never done, or fewer
     * than {@link #FEW_CASES} cases never done are left in the regions open to the player, who could otherwise
     * wait for new ones forever.
     *
     * @param atlas the maps of the player before the case is counted
     */
    public boolean countsAsNew(String region, int caseId, StoryStore.Atlas atlas) {
        return !atlas.map(layout(region)).isCompleted(caseId) || casesNeverDone(atlas) < FEW_CASES;
    }

    /** How many cases of the regions open to the player were never done to their end. */
    private int casesNeverDone(StoryStore.Atlas atlas) {
        return layouts.entrySet().stream().filter(e -> isUnlocked(e.getKey(), atlas)).mapToInt(e -> {
            StoryMap.State state = atlas.map(e.getValue());
            return (int) IntStream.range(0, e.getValue().size()).filter(c -> !state.isCompleted(c)).count();
        }).sum();
    }

    /**
     * Whether a case done this many times is finished: done to its end, and its base items down to
     * {@code minLootPercent}. The game shows a green check on it.
     */
    public boolean isFinished(int passes) {
        return passes > 0 && lootPercent(passes) <= minLootPercent;
    }

    /** The region whose map a location of the story is on (lowercase key). */
    public String regionOf(String location) {
        return location == null ? defaultRegion
                : regionOfLocation.getOrDefault(location.toLowerCase(Locale.ROOT), defaultRegion);
    }

    /** The grid of a region; null when there is none of this key. */
    public StoryMap.Layout layout(String region) {
        return region == null ? null : layouts.get(region.toLowerCase(Locale.ROOT));
    }

    /**
     * The share, in percent, of the base items of a case done this many times already: 100, then
     * {@code lootStepPercent} less for each pass, never below {@code minLootPercent}. It never comes back up.
     */
    public int lootPercent(int passes) {
        return Math.max(minLootPercent, 100 - lootStepPercent * Math.max(0, passes));
    }

    /**
     * The base items of an expedition to a case done this many times: {@link #lootPercent} of them, rounded to the
     * nearest; at least one when there was any.
     */
    public int baseItems(int items, int passes) {
        if (items <= 0) {
            return 0;
        }
        return Math.max(1, (items * lootPercent(passes) + 50) / 100);
    }

    /**
     * The rarity of the treasure map an expedition of the story done to its end brings back ("uncommon"...
     * "legendary"); null, most of the time, when it brings none.
     */
    public String treasureMapDrop(RandomGenerator random) {
        int roll = random.nextInt(1000) + 1;
        int threshold = 0;
        for (int i = 0; i < mapChances.size(); i++) {
            threshold += mapChances.get(i);
            if (roll <= threshold) {
                return MAP_RARITIES.get(i);
            }
        }
        return null;
    }
}
