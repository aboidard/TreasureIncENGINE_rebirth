package org.bogomips.treasureInc.engine.stamp;

import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;

import java.util.List;
import java.util.Optional;

/**
 * The daily reward ("engine.stamps" in application.yml): a path of {@link StampState#PATH} stamps, one a day, the last
 * one being a draw of the big wheel.
 */
@ConfigMapping(prefix = "engine.stamps")
public interface StampConfig {

    /** The maps the paths are drawn on, one after the other, then again from the first. The client knows their names. */
    List<String> maps();

    /** What each stamp gives, but the last one: the wheel. */
    List<Lot> lots();

    /** The parts of the wheel, clockwise from the top one. */
    List<Part> wheel();

    /** How long the stamps read from the database stay in Redis; no expiry while a change waits for the sync. */
    @WithDefault("300")
    long cacheTtlSeconds();

    /** The lowercase name is the "kind" sent to the client. ORE: units whose kinds are drawn like in the mine. */
    enum Kind { MONEY, GEMS, ORE, XP_POTION, TREASURE_MAP, EQUIPMENT }

    interface Lot {
        Kind kind();

        @WithDefault("1")
        int amount();

        /** The exact rarity, for a treasure map or an equipment only. */
        Optional<String> rarity();
    }

    interface Part extends Lot {
        /** In percent; those of the wheel add up to 100. */
        int chance();
    }
}
