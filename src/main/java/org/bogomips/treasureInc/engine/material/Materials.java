package org.bogomips.treasureInc.engine.material;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * How many units of each material a player has: a counter per material, not an item per unit. The keys are known by
 * the client: never rename them. There are four families, each from the most common to the rarest:
 * <ul>
 *   <li>{@code ore_1}...{@code ore_7}: the ores the mine gives; {@value #REFINING} ores make one {@code ingot_N} of
 *       the same number in the forge;</li>
 *   <li>{@code plant_1}...{@code plant_14}: the plants the mine gives, two for each of the seven grades;
 *       {@value #REFINING} plants of grade N make one {@code cloth_N};</li>
 *   <li>{@code ingot_1}...{@code ingot_7} and {@code cloth_1}...{@code cloth_7}: what the forge makes of them, and
 *       what it asks to make equipments (see ForgeRecipes).</li>
 * </ul>
 * The first version only had {@code ore} and {@code plant}: they are read as {@code ore_1} and {@code plant_1}.
 */
public record Materials(@JsonProperty("counts") Map<String, Integer> counts) {

    /** Units of ore or plants that make one ingot or one piece of cloth. */
    public static final int REFINING = 10;
    /** How many grades there are: seven ores, seven ingots, seven cloths, and two plants for each grade. */
    public static final int GRADES = 7;
    public static final int PLANT_KINDS = 2 * GRADES;

    /** The first keys of the player of the first version: the first ore and the first plant of today. */
    public static final String LEGACY_ORE = "ore";
    public static final String LEGACY_PLANT = "plant";

    /** Every material, in the order they are sent: ores, plants, ingots, cloths. */
    public static final List<String> KINDS = kinds();

    public static final Materials NONE = new Materials(Map.of());

    public Materials {
        counts = normalized(counts);
    }

    public static String ore(int grade) {
        return "ore_" + grade;
    }

    public static String ingot(int grade) {
        return "ingot_" + grade;
    }

    public static String cloth(int grade) {
        return "cloth_" + grade;
    }

    /** The plants go from 1 to {@link #PLANT_KINDS}: the grade of a plant is its number halved, rounded up. */
    public static String plant(int number) {
        return "plant_" + number;
    }

    /** The grade, from 1 to 7, of a material ("plant_9" is of grade 5); 0 for a key that is none. */
    public static int grade(String kind) {
        int cut = kind == null ? -1 : kind.lastIndexOf('_');
        if (cut < 0 || !KINDS.contains(kind)) {
            return 0;
        }
        int number = Integer.parseInt(kind.substring(cut + 1));
        return kind.startsWith("plant_") ? (number + 1) / 2 : number;
    }

    /** What the forge makes of this material: {@code ingot_N} of an ore, {@code cloth_N} of a plant; null for the rest. */
    public static String refined(String kind) {
        if (kind == null || !KINDS.contains(kind)) {
            return null;
        }
        if (kind.startsWith("ore_")) {
            return ingot(grade(kind));
        }
        return kind.startsWith("plant_") ? cloth(grade(kind)) : null;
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

    /** Whether there are at least so many units of each material. */
    public boolean has(Map<String, Integer> needed) {
        return needed.entrySet().stream().allMatch(e -> of(e.getKey()) >= e.getValue());
    }

    /** What is missing to have these units: nothing (an empty map) when {@link #has} says yes. */
    public Map<String, Integer> missing(Map<String, Integer> needed) {
        Map<String, Integer> missing = new LinkedHashMap<>();
        needed.forEach((kind, units) -> {
            if (of(kind) < units) {
                missing.put(kind, units - of(kind));
            }
        });
        return missing;
    }

    /** A copy without these units. @throws IllegalArgumentException when there are not enough of one of them */
    public Materials minus(Map<String, Integer> taken) {
        if (taken.values().stream().anyMatch(units -> units < 0) || !has(taken)) {
            throw new IllegalArgumentException("not enough material: " + taken);
        }
        Map<String, Integer> all = new TreeMap<>(counts);
        taken.forEach((kind, units) -> all.merge(kind, -units, Integer::sum));
        all.values().removeIf(units -> units == 0);
        return new Materials(all);
    }

    /** {"ore_1": 12, "plant_3": 0...}: every material, the ones the player never had included. */
    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        KINDS.forEach(kind -> m.put(kind, of(kind)));
        return m;
    }

    private static List<String> kinds() {
        List<String> kinds = new ArrayList<>();
        for (int grade = 1; grade <= GRADES; grade++) {
            kinds.add(ore(grade));
        }
        for (int number = 1; number <= PLANT_KINDS; number++) {
            kinds.add(plant(number));
        }
        for (int grade = 1; grade <= GRADES; grade++) {
            kinds.add(ingot(grade));
        }
        for (int grade = 1; grade <= GRADES; grade++) {
            kinds.add(cloth(grade));
        }
        return List.copyOf(kinds);
    }

    /** The counters of the first version are those of the first ore and the first plant. */
    private static Map<String, Integer> normalized(Map<String, Integer> counts) {
        if (counts == null) {
            return Map.of();
        }
        if (!counts.containsKey(LEGACY_ORE) && !counts.containsKey(LEGACY_PLANT)) {
            return Map.copyOf(counts);
        }
        Map<String, Integer> all = new TreeMap<>(counts);
        Integer ore = all.remove(LEGACY_ORE);
        Integer plant = all.remove(LEGACY_PLANT);
        if (ore != null) {
            all.merge(ore(1), ore, Integer::sum);
        }
        if (plant != null) {
            all.merge(plant(1), plant, Integer::sum);
        }
        return Map.copyOf(all);
    }
}
