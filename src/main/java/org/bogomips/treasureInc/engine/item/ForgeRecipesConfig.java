package org.bogomips.treasureInc.engine.item;

import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;

import java.util.Map;

/** What the forge asks, in ingots and cloth, to make an equipment ("engine.forge.recipes" in application.yml). */
@ConfigMapping(prefix = "engine.forge.recipes")
public interface ForgeRecipesConfig {

    /** By rarity of the item ("common"... "legendary"): the grade of the ingots and the cloth, and how many of them. */
    Map<String, Rarity> rarities();

    /** By kind of equipment ("sword", "boots"...): the share of the count it asks of each material, in percent. */
    Map<String, Share> kinds();

    /**
     * The rarity from which an equipment asks for both materials: the one its kind does not ask for is added, at
     * {@link #secondaryPercent()} of the count.
     */
    @WithDefault("epic")
    String bothFrom();

    @WithDefault("50")
    int secondaryPercent();

    interface Rarity {
        /** The grade, from 1 to 7, of the ingots it asks for. */
        int ingotGrade();

        /** The grade, from 1 to 7, of the cloth it asks for. */
        int clothGrade();

        /** How many ingots or pieces of cloth a kind that asks for all of its material needs. */
        int count();
    }

    interface Share {
        int ingot();

        int cloth();
    }
}
