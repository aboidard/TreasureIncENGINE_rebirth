package org.bogomips.treasureInc.engine.stamp;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.LocalDate;

/**
 * Where a player is on its path of stamps, as it was left by its last stamp: {@link #on} says what it is today.
 *
 * @param map    how many paths were finished before this one: it only grows, the maps come in turn
 * @param stamps the stamps of this path, 0 to {@link #PATH}
 * @param day    the day of the last stamp (ISO-8601), in the zone of the quests; null when there is none
 * @param won    the part of the wheel (from 0) won last; null when the wheel was never turned
 */
public record StampState(
        @JsonProperty("map") int map,
        @JsonProperty("stamps") int stamps,
        @JsonProperty("day") String day,
        @JsonProperty("won") Integer won) {

    /** How many stamps a path has; the last one turns the wheel. */
    public static final int PATH = 7;

    public static final StampState EMPTY = new StampState(0, 0, null, null);

    /** The state on this day: a finished path stays until midnight, then the next one starts. Days missed cost nothing. */
    StampState on(LocalDate today) {
        return stamps >= PATH && !isStamped(today) ? new StampState(map + 1, 0, day, won) : this;
    }

    /** Whether the stamp of this day is taken (a day before the last stamp too: a clock set back gives nothing). */
    boolean isStamped(LocalDate today) {
        return day != null && !LocalDate.parse(day).isBefore(today);
    }

    /** @param part the part of the wheel won with this stamp, null when it does not turn it */
    StampState stamped(LocalDate today, Integer part) {
        return new StampState(map, stamps + 1, today.toString(), part == null ? won : part);
    }
}
