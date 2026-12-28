package org.bogomips.treasureInc.engine.arena;

import java.time.Instant;
import java.time.LocalDate;

/**
 * What a player did in a week of the arena.
 *
 * @param points       those of its attacks and of its defenses
 * @param pointsAt     when it reached them: the first one there is ahead of the others; null without points
 * @param attacks      how many this week
 * @param attackDay    the day {@code attacksToday} is about
 * @param defenseDay   the day {@code defenseToday}, points won by its defense, is about
 * @param chests       the chests it opened: bit 0 for the first one...
 */
public record ArenaScore(int points, Instant pointsAt, int attacks, LocalDate attackDay, int attacksToday,
                         LocalDate defenseDay, int defenseToday, int chests) {

    public static final ArenaScore NONE = new ArenaScore(0, null, 0, null, 0, null, 0, 0);

    public int attacksOn(LocalDate day) {
        return day.equals(attackDay) ? attacksToday : 0;
    }

    public ArenaScore withAttack(LocalDate day, int won, Instant at) {
        return new ArenaScore(points + won, won > 0 ? at : pointsAt, attacks + 1, day, attacksOn(day) + 1,
                defenseDay, defenseToday, chests);
    }

    /** What a successful defense brings that day. */
    public int defensePoints(LocalDate day, int won, int maxPerDay) {
        return Math.max(0, Math.min(won, maxPerDay - (day.equals(defenseDay) ? defenseToday : 0)));
    }

    /** @param won as {@link #defensePoints} says */
    public ArenaScore withDefense(LocalDate day, int won, Instant at) {
        return won == 0 ? this : new ArenaScore(points + won, at, attacks, attackDay, attacksToday, day,
                (day.equals(defenseDay) ? defenseToday : 0) + won, chests);
    }

    public boolean opened(int chest) {
        return (chests & 1 << chest) != 0;
    }

    public ArenaScore withChest(int chest) {
        return new ArenaScore(points, pointsAt, attacks, attackDay, attacksToday, defenseDay, defenseToday,
                chests | 1 << chest);
    }
}
