package org.bogomips.treasureInc.engine.shop;

import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;
import org.bogomips.treasureInc.engine.user.UserService.Currency;

import java.util.List;
import java.util.Map;

/**
 * What the shop sells ("engine.shop" in application.yml): a shelf of mystery chests, the equipments of the day and the
 * treasure maps. The prices of a shelf are by rarity ("common"... "legendary"), in the currency of the shelf; a
 * rarity without a price is not sold.
 */
@ConfigMapping(prefix = "engine.shop")
public interface ShopConfig {

    Mystery mystery();

    Daily daily();

    Maps maps();

    Potion potion();

    /** How long a shop read from the database stays in Redis; no expiry while a change waits for the sync. */
    @WithDefault("300")
    long cacheTtlSeconds();

    interface Mystery {
        @WithDefault("money")
        Currency currency();

        Map<String, Integer> prices();
    }

    interface Daily {
        @WithDefault("money")
        Currency currency();

        /** How many equipments are drawn for a player each day. */
        @WithDefault("6")
        int count();

        /** The chances of each rarity in per mille, from common to legendary, adding up to 1000. */
        List<Integer> weights();

        /** At least one of the equipments of the day is of this rarity or better. */
        @WithDefault("rare")
        String guaranteed();

        Map<String, Integer> prices();
    }

    /** The potion of experience (XpPotion): as many as wanted. */
    interface Potion {
        @WithDefault("money")
        Currency currency();

        @WithDefault("50000")
        int price();
    }

    interface Maps {
        @WithDefault("money")
        Currency currency();

        /** How many maps of each rarity a player can buy a day. */
        @WithDefault("1")
        int maxPerDay();

        Map<String, Integer> prices();
    }
}
