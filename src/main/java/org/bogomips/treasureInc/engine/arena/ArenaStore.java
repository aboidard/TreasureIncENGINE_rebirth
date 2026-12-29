package org.bogomips.treasureInc.engine.arena;

import io.smallrye.mutiny.Uni;
import org.bogomips.treasureInc.engine.arena.ArenaMatchmaker.Candidate;
import org.bogomips.treasureInc.engine.arena.ArenaMatchmaker.Opponent;
import org.bogomips.treasureInc.engine.arena.ArenaTeam.Level;
import org.bogomips.treasureInc.engine.gift.GiftService.Reward;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.function.Function;

/**
 * What the arena keeps, in the database only (like the gifts): an attack changes the score of a player who may not have
 * played for days. A week is named by its Monday. Each method that writes does all of it or nothing, whatever the other
 * engines do meanwhile.
 */
interface ArenaStore {

    /** @param week the week the player enrolled it itself; it is carried over to the next ones */
    record Entry(ArenaTeam team, LocalDate week) {
    }

    /** Null when the player never enrolled a team. */
    Uni<Entry> team(int userId);

    /**
     * Enrols a team for the week, unless the player already did or already attacked this week: false then. The opponents
     * drawn for the team before are forgotten.
     */
    Uni<Boolean> enrol(int userId, LocalDate week, ArenaTeam team, double power);

    /** Renews the copy of the stats. */
    Uni<Void> refresh(int userId, ArenaTeam team, double power);

    /** {@link ArenaScore#NONE} for a player who did nothing this week. */
    Uni<ArenaScore> score(int userId, LocalDate week);

    /** @param rank null for a player who is not ranked */
    record Place(Integer rank, int ranked) {
    }

    Uni<Place> place(int userId, LocalDate week, int minAttacks);

    /** @param hero the first character of its team, null when it has none any more */
    record Row(int rank, int userId, String nickname, Integer hero, int points) {
    }

    /** The first ranked players of a week. */
    Uni<List<Row>> ranking(LocalDate week, int minAttacks, int limit);

    /** Teams of other players with a power between these two, at random. */
    Uni<List<Candidate>> candidates(int userId, double minPower, double maxPower, int limit);

    /** The opponents proposed to a player: they stay until it attacks one of them, or until the end of the day. */
    record Draw(String id, LocalDate day, boolean used, List<Opponent> opponents) {
    }

    /** The last ones; null when there never were any. */
    Uni<Draw> draw(int userId);

    Uni<Void> saveDraw(int userId, Draw draw);

    /**
     * An attack that was fought.
     *
     * @param token  the one of the opponent: a token serves once
     * @param points what the attacker wins
     * @param seed   of the fight, which can be played again
     */
    record Fight(String token, int attackerId, Integer defenderId, LocalDate week, Instant at, Level level, boolean win,
                 int points, int defensePoints, ArenaTeam attackers, ArenaTeam defenders, long seed) {
    }

    enum Outcome {
        OK,
        /** The player has attacked as often as it may today. */
        NONE_LEFT,
        /** The opponents were replaced: another request attacked first. */
        STALE
    }

    /**
     * Counts an attack, uses the opponents up, gives their points to both players and writes the fight down.
     *
     * @param fight         its defensePoints are what a defense brings at most
     * @param drawId        the opponents it was chosen among
     * @param maxDefense    the most points a player wins by its defense in a day
     */
    Uni<Outcome> attack(Fight fight, String drawId, LocalDate day, int maxAttacks, int maxDefense);

    /** Null when no fight has this token. */
    Uni<Fight> fight(String token);

    /** @param nickname of the player who attacked */
    record Suffered(String nickname, Fight fight) {
    }

    /** The last attacks this player suffered, the latest first. */
    Uni<List<Suffered>> journal(int userId, int limit);

    /** How many of them it has not seen yet. */
    Uni<Integer> unseen(int userId);

    Uni<Void> markSeen(int userId);

    /** Marks a chest as opened if the points are there and it is not opened yet. */
    Uni<Boolean> openChest(int userId, LocalDate week, int chest, int points);

    /** The weeks before this one that are not closed yet, the oldest first. */
    Uni<List<LocalDate>> weeksToClose(LocalDate before);

    /** A player of a week that ends. @param rank null when it is not ranked */
    record Standing(int userId, Integer rank, ArenaScore score) {
    }

    record Parcel(int userId, String title, String titleEn, String titlePt, Reward reward) {
    }

    /**
     * Closes a week, once: puts in the gift boxes what {@code parcels} gives to its players, the ranked ones first, and
     * forgets the fights before {@code keepSince}. Emits how many gifts were sent; null when the week was closed already.
     */
    Uni<Integer> close(LocalDate week, Instant now, int minAttacks, Function<List<Standing>, List<Parcel>> parcels,
                       Instant keepSince);
}
