package org.bogomips.treasureInc.engine.item;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.bogomips.treasureInc.engine.item.ItemCatalog.Rarity;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * What the forge asks, in gold, to make an ordinary item an equipment: the rarer the item, the dearer
 * ({@code engine.forge.costs}).
 */
@ApplicationScoped
public class ForgeCosts {

    private final Map<Rarity, Integer> costs;

    @Inject
    ForgeCosts(@ConfigProperty(name = "engine.forge.costs.common", defaultValue = "20000") int common,
               @ConfigProperty(name = "engine.forge.costs.uncommon", defaultValue = "50000") int uncommon,
               @ConfigProperty(name = "engine.forge.costs.rare", defaultValue = "150000") int rare,
               @ConfigProperty(name = "engine.forge.costs.epic", defaultValue = "500000") int epic,
               @ConfigProperty(name = "engine.forge.costs.legendary", defaultValue = "2000000") int legendary) {
        this(Map.of(Rarity.COMMON, common, Rarity.UNCOMMON, uncommon, Rarity.RARE, rare, Rarity.EPIC, epic,
                Rarity.LEGENDARY, legendary));
    }

    /** @param costs the cost of each rarity, every one of them at least 1 */
    ForgeCosts(Map<Rarity, Integer> costs) {
        Map<Rarity, Integer> checked = new EnumMap<>(Rarity.class);
        for (Rarity rarity : Rarity.values()) {
            Integer cost = costs.get(rarity);
            if (cost == null || cost < 1) {
                throw new IllegalArgumentException("engine.forge.costs." + rarity.value()
                        + " must be at least 1, got " + cost);
            }
            checked.put(rarity, cost);
        }
        this.costs = checked;
    }

    public int of(Rarity rarity) {
        return costs.get(rarity);
    }

    /** The costs by rarity value ("common"... "legendary"), from the most common to the rarest. */
    public Map<String, Integer> byRarity() {
        Map<String, Integer> map = new LinkedHashMap<>();
        costs.forEach((rarity, cost) -> map.put(rarity.value(), cost));
        return map;
    }
}
