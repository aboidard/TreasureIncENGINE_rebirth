package org.bogomips.treasureInc.engine.boost;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;

/**
 * An experience bonus: it lasts until {@code endsAt}; {@code since} is when it was last given or made longer (the
 * client's bar is full then and empty at the end).
 */
public record XpBoost(@JsonProperty("endsAt") Instant endsAt, @JsonProperty("since") Instant since) {

    public boolean activeAt(Instant now) {
        return endsAt != null && endsAt.isAfter(now);
    }
}
