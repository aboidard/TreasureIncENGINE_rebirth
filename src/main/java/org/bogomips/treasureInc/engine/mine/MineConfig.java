package org.bogomips.treasureInc.engine.mine;

import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** The mine, the match 3 of the client ("engine.mine" in application.yml): see the README, « La mine ». */
@ConfigMapping(prefix = "engine.mine")
public interface MineConfig {

    /**
     * The locations of engine.expeditions.locations whose chances of rarity the chests have, by depth: the first one
     * for the chests of the first depth-seconds of the game, and so on; the last one for all those after.
     */
    List<String> locations();

    /** How long the game stays at each depth, in seconds: the minute of the client (Match3Panel.levelSeconds). */
    @WithDefault("60")
    int depthSeconds();

    /** How long a game not brought back is kept, and the outcome of the last one (to answer a client that asks again). */
    @WithDefault("24h")
    Duration ttl();

    Bill bill();

    /** Which ore and which plants the mine brings back. */
    Drops drops();

    Limits limits();

    /**
     * The chances of each kind of material, as weights (not percent): the first ore and the first plant are the most
     * common, each one after is rarer.
     */
    interface Drops {
        /** One weight for each of the 7 ores. */
        List<Integer> ore();

        /** One weight for each of the 14 plants, two for each grade of cloth. */
        List<Integer> plants();
    }

    /** The boat that brings the loot home. */
    interface Bill {
        /** The gold asked for an item of each rarity ("common"... "legendary"), before the rate of the boat. */
        Map<String, Integer> items();

        /** The gold asked for a unit of material, before the rate of the boat. */
        int material();

        /** The room an item takes in the boat; a unit of material takes 1. */
        int itemLoad();

        /** From the smallest to the biggest. */
        List<Boat> boats();
    }

    /** A boat: the name is known by the client (its texts). */
    interface Boat {
        String name();

        /** The biggest load it carries; the last boat has none: it carries everything. */
        Optional<Integer> maxLoad();

        /** What it costs, in percent of the plain prices. */
        int rate();
    }

    /** What a player cannot go beyond in the time the engine measured: wide, an honest player never gets there. */
    interface Limits {
        /** Added to the time measured, in seconds. */
        int marginSeconds();

        /** Units of ore and plants together. */
        int materialsPerSecond();

        int materialsMargin();

        /** The shortest time between two meetings (a monster or a chest), in seconds. */
        int encounterSeconds();

        int encountersMargin();
    }
}
