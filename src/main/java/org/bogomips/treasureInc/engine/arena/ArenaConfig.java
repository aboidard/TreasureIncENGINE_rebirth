package org.bogomips.treasureInc.engine.arena;

import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;

import java.time.Duration;
import java.util.List;
import java.util.Map;

/** The rules of the arena ("engine.arena" in application.yml), all of them to be tuned there. */
@ConfigMapping(prefix = "engine.arena")
public interface ArenaConfig {

    /** false: the arena is closed, the client hides it. */
    @WithDefault("true")
    boolean enabled();

    @WithDefault("5")
    int attacksPerDay();

    Combat combat();

    /** The three opponents, by {@link ArenaTeam.Level}: "easy", "balanced" and "hard". */
    Map<String, Level> levels();

    Matching matching();

    Defense defense();

    /** The chests of the week, from the first one. */
    List<Chest> chests();

    Ranking ranking();

    Training training();

    /** How many fights the log of a player shows. */
    @WithDefault("30")
    int journalLimit();

    /** How long the fights are kept, once their week is closed. */
    @WithDefault("14d")
    Duration keepFights();

    /** How often each engine looks for a week to close (read by {@link ArenaService#closeWeeks}). */
    @WithDefault("1m")
    Duration closeEvery();

    interface Combat {
        /** The life of everyone, in percent of that of an expedition. */
        @WithDefault("200")
        int lifePercent();

        @WithDefault("45s")
        Duration maxDuration();
    }

    interface Level {
        /** What a victory brings. */
        int points();

        /** The chance to win aimed at, in percent. */
        int winPercent();
    }

    interface Matching {
        /** The players looked at have a power this close to that of the player, in percent. */
        @WithDefault("12")
        int powerPercent();

        /** How many of them at most. */
        @WithDefault("20")
        int candidates();

        /** How many fights are played in secret against each of them. */
        @WithDefault("60")
        int fights();

        /** An opponent fits a level when its chance is this close to the one aimed at, in points of percent. */
        @WithDefault("12")
        int tolerance();
    }

    interface Defense {
        @WithDefault("2")
        int points();

        @WithDefault("10")
        int maxPerDay();
    }

    interface Chest {
        int points();

        String rarity();
    }

    interface Ranking {
        /** How many attacks in the week it takes to be ranked. */
        @WithDefault("10")
        int minAttacks();

        /** How many players the ranking shows. */
        @WithDefault("50")
        int shown();

        /** How many ranked players it takes to give the prize of the first one. */
        @WithDefault("10")
        int minRankedForFirst();

        Prize first();

        /** What the first one gets when there are not enough ranked players. */
        Prize firstOfFew();

        /** From the best one: each player gets the first one that it reaches. */
        List<Top> tops();

        /** How long after Monday midnight a week is closed. */
        @WithDefault("2m")
        Duration closeAfter();
    }

    interface Prize {
        String rarity();

        int items();

        int gems();
    }

    interface Top extends Prize {
        /** The best ones, in percent of the ranked players, rounded up. */
        int percent();
    }

    interface Training {
        /** How strong the dummies are, in percent of the characters who try them, by level. */
        Map<String, Integer> powerPercent();

        @WithDefault("20")
        int maxPerMinute();
    }
}
