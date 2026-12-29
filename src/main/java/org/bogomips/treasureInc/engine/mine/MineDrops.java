package org.bogomips.treasureInc.engine.mine;

import org.bogomips.treasureInc.engine.material.Materials;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.random.RandomGenerator;

/**
 * Which ore and which plants a game of the mine brings back (and the ore of the daily reward): the client only counts ore and plants, the server draws
 * the kind of each unit it hands over, the rarer kinds being less likely (the weights of {@code engine.mine.drops}).
 */
public class MineDrops {

    private final int[] oreWeights;
    private final int[] plantWeights;
    private final RandomGenerator random;

    /**
     * @param ore    one weight for each ore, from the most common to the rarest ({@link Materials#GRADES} of them)
     * @param plants one weight for each plant ({@link Materials#PLANT_KINDS} of them)
     */
    public MineDrops(List<Integer> ore, List<Integer> plants, RandomGenerator random) {
        this.oreWeights = checked("ore", ore, Materials.GRADES);
        this.plantWeights = checked("plants", plants, Materials.PLANT_KINDS);
        this.random = random;
    }

    /** The materials of this many units of ore and of plants, by key ("ore_1"...): only the kinds that came. */
    public Map<String, Integer> roll(int ore, int plants) {
        Map<String, Integer> drawn = new LinkedHashMap<>();
        draw(drawn, oreWeights, ore, Materials::ore);
        draw(drawn, plantWeights, plants, Materials::plant);
        return drawn;
    }

    private void draw(Map<String, Integer> into, int[] weights, int units, java.util.function.IntFunction<String> key) {
        int total = 0;
        for (int weight : weights) {
            total += weight;
        }
        int[] counts = new int[weights.length];
        for (int i = 0; i < units; i++) {
            int pick = random.nextInt(total);
            int kind = 0;
            while (pick >= weights[kind]) {
                pick -= weights[kind++];
            }
            counts[kind]++;
        }
        for (int kind = 0; kind < counts.length; kind++) {
            if (counts[kind] > 0) {
                into.put(key.apply(kind + 1), counts[kind]);
            }
        }
    }

    private static int[] checked(String name, List<Integer> weights, int size) {
        if (weights == null || weights.size() != size || weights.stream().anyMatch(w -> w < 0)
                || weights.stream().mapToLong(Integer::longValue).sum() < 1
                || weights.stream().mapToLong(Integer::longValue).sum() > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("engine.mine.drops." + name + ": " + size
                    + " weights, none negative, at least one above 0, the sum under 2 billion");
        }
        return weights.stream().mapToInt(Integer::intValue).toArray();
    }
}
