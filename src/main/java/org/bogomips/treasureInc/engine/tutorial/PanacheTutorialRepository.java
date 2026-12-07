package org.bogomips.treasureInc.engine.tutorial;

import io.quarkus.hibernate.reactive.panache.Panache;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;

import java.time.LocalDateTime;
import java.time.ZoneOffset;

/** The steps of the tutorial in PostgreSQL (table user_tutorials). */
@ApplicationScoped
class PanacheTutorialRepository implements TutorialService.Repository {

    @Override
    public Uni<Integer> step(int userId) {
        return Panache.withSession(() -> UserTutorial.<UserTutorial>findById(userId))
                .map(row -> row == null ? null : row.step);
    }

    @Override
    public Uni<Boolean> advance(int userId, int step) {
        return Panache.withTransaction(() -> UserTutorial.update(
                "step = ?1, updatedAt = ?2 where userId = ?3 and step < ?1",
                step, LocalDateTime.now(ZoneOffset.UTC), userId)).map(changed -> changed > 0);
    }

    @Override
    public Uni<Boolean> rewind(int userId, int from, int to) {
        return Panache.withTransaction(() -> UserTutorial.update(
                "step = ?1, updatedAt = ?2 where userId = ?3 and step = ?4",
                to, LocalDateTime.now(ZoneOffset.UTC), userId, from)).map(changed -> changed > 0);
    }
}
