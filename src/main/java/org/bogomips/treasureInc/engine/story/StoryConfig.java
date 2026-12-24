package org.bogomips.treasureInc.engine.story;

import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The maps of the story mode ("engine.story" in application.yml): the regions, their grid and their village, and
 * what a case gives when it is explored again (see {@link StoryRules}).
 */
@ConfigMapping(prefix = "engine.story")
public interface StoryConfig {

    /** By lowercase region key. */
    Map<String, Region> regions();

    /** The region of a location of the story that no region lists. */
    String defaultRegion();

    /** How much less the base items of a case are, in percent, for each expedition already done to its end there. */
    @WithDefault("20")
    int lootStepPercent();

    /** The least share of the base items a case keeps, in percent, however often it was done. */
    @WithDefault("20")
    int minLootPercent();

    /**
     * The chances, in per mille, that an expedition of the story done to its end brings back a treasure map, of each
     * rarity of map from uncommon to legendary: four numbers adding up to at most 1000.
     */
    List<Integer> treasureMapChances();

    /**
     * How many cases of the region before must be finished (their base items down to min-loot-percent, see
     * StoryRules#isFinished) for a region that has one (Region#unlockAfter) to unlock.
     */
    @WithDefault("24")
    int unlockCompleted();

    /** How long the maps read from the database stay in Redis; no expiry while a change waits for the sync. */
    @WithDefault("300")
    long cacheTtlSeconds();

    interface Region {
        /**
         * The region before this one: this one stays locked (its map can be read, but nothing can be scouted nor sent
         * there: 403 "location_closed") until the player finished unlock-completed cases of it. Empty: open from the
         * start.
         */
        Optional<String> unlockAfter();

        /** Width of the grid, in cases. */
        int columns();

        /** Height of the grid, in cases. */
        int rows();

        /** Column of the village, from 0 on the left: the case revealed from the start. */
        int villageColumn();

        /** Row of the village, from 0 at the top. */
        int villageRow();

        /** The locations of the story (lowercase keys of engine.expeditions.locations) whose map is this one. */
        List<String> locations();
    }
}
