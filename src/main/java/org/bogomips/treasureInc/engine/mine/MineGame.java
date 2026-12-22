package org.bogomips.treasureInc.engine.mine;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.Map;

/**
 * The last game of the mine of a player: it only lives in Redis.
 *
 * @param startedAt when the engine answered the start (ISO-8601)
 * @param outcome   what the client was answered when the game was brought back; null while it is played
 */
record MineGame(
        @JsonProperty("id") String id,
        @JsonProperty("character") int character,
        @JsonProperty("startedAt") String startedAt,
        @JsonProperty("outcome") Map<String, Object> outcome) {

    MineGame withOutcome(Map<String, Object> outcome) {
        return new MineGame(id, character, startedAt, outcome);
    }
}
