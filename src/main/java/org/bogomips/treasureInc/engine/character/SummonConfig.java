package org.bogomips.treasureInc.engine.character;

import io.smallrye.config.ConfigMapping;

import java.util.Map;

/** The tokens of the summons ("engine.summons" in application.yml); how many a draw brings is set on each portal. */
@ConfigMapping(prefix = "engine.summons")
public interface SummonConfig {

    /** The price of a character in tokens, by rank ("A"... "SSS"); a rank without a price is not exchanged. */
    Map<String, Integer> prices();
}
