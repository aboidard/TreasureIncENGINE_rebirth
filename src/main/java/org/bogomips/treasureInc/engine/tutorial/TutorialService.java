package org.bogomips.treasureInc.engine.tutorial;

import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;

/**
 * The step of the tutorial each player reached. It is written to the database at once, not through the Redis session
 * of the player: it changes a handful of times in the life of a player, and a step that only goes forward must not
 * be lost. The changes are conditional updates, so two requests cannot both move the same step.
 */
@ApplicationScoped
public class TutorialService {

    private final Repository repository;

    public TutorialService(Repository repository) {
        this.repository = repository;
    }

    /** The step the player reached; {@link Tutorial#DONE} for a player without a step (an older account). */
    public Uni<Integer> step(int userId) {
        return repository.step(userId).map(step -> step == null ? Tutorial.DONE : step);
    }

    /**
     * Moves the player to this step if it is further than the one it reached; true when it moved, false when the
     * player was already there or further (or has no step).
     */
    public Uni<Boolean> advance(int userId, int step) {
        return repository.advance(userId, step);
    }

    /** Takes the player back from a step the engine set to the one before, when what it was set for failed. */
    public Uni<Boolean> rewind(int userId, int from, int to) {
        return repository.rewind(userId, from, to);
    }

    // ---- port, implemented by the Panache adapter

    public interface Repository {
        /** The step of the player; null when it has none. */
        Uni<Integer> step(int userId);

        /** Sets the step where the player's is lower; true when a row changed. */
        Uni<Boolean> advance(int userId, int step);

        /** Sets the step to {@code to} where the player's is {@code from}; true when a row changed. */
        Uni<Boolean> rewind(int userId, int from, int to);
    }
}
