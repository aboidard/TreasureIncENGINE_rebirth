package org.bogomips.treasureInc.engine.tutorial;

import io.smallrye.mutiny.Uni;

import java.util.HashMap;
import java.util.Map;

/** The steps of the tutorial in memory, by user id: a user without a step has finished it, as in the database. */
public class InMemoryTutorials implements TutorialService.Repository {

    public final Map<Integer, Integer> steps = new HashMap<>();

    public TutorialService service() {
        return new TutorialService(this);
    }

    @Override
    public Uni<Integer> step(int userId) {
        return Uni.createFrom().item(steps.get(userId));
    }

    @Override
    public Uni<Boolean> advance(int userId, int step) {
        Integer current = steps.get(userId);
        boolean moved = current != null && current < step;
        if (moved) {
            steps.put(userId, step);
        }
        return Uni.createFrom().item(moved);
    }

    @Override
    public Uni<Boolean> rewind(int userId, int from, int to) {
        boolean moved = Integer.valueOf(from).equals(steps.get(userId));
        if (moved) {
            steps.put(userId, to);
        }
        return Uni.createFrom().item(moved);
    }
}
