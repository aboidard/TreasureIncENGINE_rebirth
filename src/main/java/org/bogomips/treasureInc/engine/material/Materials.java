package org.bogomips.treasureInc.engine.material;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * How many units of each material a player has: a counter per material, not an item per unit. The keys are known by
 * the client: never rename them. Adding a material (the ingots, say) takes one more key in {@link #KINDS}.
 */
public record Materials(@JsonProperty("counts") Map<String, Integer> counts) {

    public static final String ORE = "ore";
    public static final String PLANT = "plant";
    /** Every material, in the order they are sent. */
    public static final List<String> KINDS = List.of(ORE, PLANT);

    public static final Materials NONE = new Materials(Map.of());

    public Materials {
        counts = counts == null ? Map.of() : Map.copyOf(counts);
    }

    public int of(String kind) {
        return counts.getOrDefault(kind, 0);
    }

    /** A copy with these units added; a counter stops at the highest integer instead of overflowing. */
    public Materials plus(Map<String, Integer> added) {
        Map<String, Integer> all = new TreeMap<>(counts);
        added.forEach((kind, units) -> {
            if (!KINDS.contains(kind) || units < 0) {
                throw new IllegalArgumentException("wrong material: " + kind + " " + units);
            }
            if (units > 0) {
                all.merge(kind, units, (a, b) -> (int) Math.min(Integer.MAX_VALUE, (long) a + b));
            }
        });
        return new Materials(all);
    }

    /** {"ore": 12, "plant": 0}: every material, the ones the player never had included. */
    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        KINDS.forEach(kind -> m.put(kind, of(kind)));
        return m;
    }
}
