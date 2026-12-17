package org.bogomips.treasureInc.engine.story;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * The map of a region of the story: a grid of cases under a fog of war. A case is numbered
 * {@code row * columns + column}, from 0 at the top left. At first only the village is revealed; a case done to its
 * end (every floor, the character still standing) reveals its four neighbours: above, below, left and right.
 */
public final class StoryMap {

    private StoryMap() {
    }

    /** The grid of a region: its size and its village. */
    public record Layout(String region, int columns, int rows, int village) {

        public Layout {
            if (columns < 1 || rows < 1 || village < 0 || village >= columns * rows) {
                throw new IllegalArgumentException("the region " + region + " needs a grid of at least one case and "
                        + "its village in it: " + columns + "x" + rows + ", village " + village);
            }
        }

        public int size() {
            return columns * rows;
        }

        public boolean isValid(int caseId) {
            return caseId >= 0 && caseId < size();
        }

        /** The cases above, below, left and right of this one that are on the grid, in this order. */
        public List<Integer> neighbours(int caseId) {
            int column = caseId % columns;
            int row = caseId / columns;
            List<Integer> around = new ArrayList<>();
            if (row > 0) around.add(caseId - columns);
            if (row < rows - 1) around.add(caseId + columns);
            if (column > 0) around.add(caseId - 1);
            if (column < columns - 1) around.add(caseId + 1);
            return around;
        }

        /** The map of a player who never went there: only the village is revealed. */
        public State start() {
            return new State(Set.of(village), Map.of());
        }
    }

    /**
     * What a player discovered of a region: the revealed cases, and how many expeditions were done to their end on
     * each case (absent: none). A case done at least once is completed.
     */
    public record State(
            @JsonProperty("revealed") Set<Integer> revealed,
            @JsonProperty("passes") Map<Integer, Integer> passes) {

        public State {
            revealed = revealed == null ? Set.of() : Set.copyOf(new TreeSet<>(revealed));
            passes = passes == null ? Map.of() : Map.copyOf(passes);
        }

        public boolean isRevealed(int caseId) {
            return revealed.contains(caseId);
        }

        /** How many expeditions were done to their end on this case. */
        public int passes(int caseId) {
            return Math.max(0, passes.getOrDefault(caseId, 0));
        }

        public boolean isCompleted(int caseId) {
            return passes(caseId) > 0;
        }

        /** How many cases were done to their end at least once. */
        public int completedCount() {
            return (int) passes.values().stream().filter(p -> p != null && p > 0).count();
        }

        /**
         * The map once an expedition was done to its end on this case: one more pass, and its neighbours revealed.
         * revealed lists the cases this reveals, which were hidden until now.
         */
        public Completion complete(Layout layout, int caseId) {
            Set<Integer> all = new TreeSet<>(revealed);
            all.add(caseId);
            List<Integer> uncovered = new ArrayList<>();
            for (int next : layout.neighbours(caseId)) {
                if (all.add(next)) {
                    uncovered.add(next);
                }
            }
            Map<Integer, Integer> done = new TreeMap<>(passes);
            done.put(caseId, passes(caseId) + 1);
            return new Completion(new State(all, done), List.copyOf(uncovered));
        }
    }

    /** A map after an expedition done to its end, and the cases it revealed. */
    public record Completion(State state, List<Integer> revealed) {
    }
}
