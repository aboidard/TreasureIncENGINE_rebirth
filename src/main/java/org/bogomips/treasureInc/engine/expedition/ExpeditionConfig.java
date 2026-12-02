package org.bogomips.treasureInc.engine.expedition;

import io.smallrye.config.ConfigMapping;

import java.time.Duration;
import java.util.List;
import java.util.Map;

/** Expedition settings ("engine.expeditions" in application.yml). A new location only needs a new line there. */
@ConfigMapping(prefix = "engine.expeditions")
public interface ExpeditionConfig {

    /** Number of cases of a location's grid; case ids are in [0, gridSize). */
    int gridSize();

    /** Highest difficulty (number of floors) an expedition can have; the lowest is 1. */
    int maxDifficulty();

    /** Most items a chest can hold. */
    int maxItems();

    /** Cost of one floor for a location of level 1. */
    int costPerFloor();

    /** Experience points of one floor for a location of level 1, before the bonus of the rarity. */
    int xpPerFloor();

    /** What digging a case costs: decided here, whatever the client says. */
    int digCost();

    /** How long the dug cases of a location are remembered when no expedition is sent. */
    Duration digTtl();

    /** How long a user's unopened expeditions are kept after the last one was sent. */
    Duration ttl();

    Obstacles obstacles();

    Timing timing();

    /**
     * How long an expedition takes in the client (see {@link ExpeditionTiming}): its chest cannot be opened before.
     * The obstacles and the fights last what the server decided; the walk to the chest of each floor lasts
     * {@link #walkMs}, less when the player touches the screen, down to {@code walkMs / maxBoost}.
     */
    interface Timing {
        /** The walk from the start of a floor to its chest, without touching the screen, in ms. */
        int walkMs();

        /** How many times faster the character walks at most when the player touches the screen. */
        double maxBoost();

        /** The pause of the client once the chest of a floor is reached, in ms. */
        int floorEndMs();

        /** The pause of the client after an obstacle is destroyed or a monster killed, in ms. */
        int encounterEndMs();

        /** The pause of the client once the character fell, before the expedition comes back, in ms. */
        int deathMs();

        /** How much earlier than the fastest player a chest can be opened, in ms: the jitter of the frames. */
        int toleranceMs();
    }

    /** By lowercase location name. */
    Map<String, Location> locations();

    interface Location {
        /** The difficulty of the location, from 1: what is met there grows with it. A location of level 1 is free. */
        int level();

        /**
         * The chances of each item rarity in the chests brought back from there, in per mille, from common to
         * legendary: five numbers adding up to 1000.
         */
        List<Integer> loot();
    }

    /** What may stand in the way of a character on each floor (see ExpeditionRun). The chances are in percent. */
    interface Obstacles {
        /** How many spots of a floor may hold an obstacle. */
        int spots();

        /** Chance that a spot holds a barricade. */
        int barricadeChance();

        /** Chance that a spot holds a monster; with the chance of a barricade, 100 at most. */
        int monsterChance();

        /** Chance that the chest of a floor is kept by a monster. */
        int guardianChance();
    }
}
