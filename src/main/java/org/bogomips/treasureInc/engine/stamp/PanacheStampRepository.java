package org.bogomips.treasureInc.engine.stamp;

import io.quarkus.hibernate.reactive.panache.Panache;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

/** The stamps of the players in PostgreSQL (table user_stamps). */
@ApplicationScoped
class PanacheStampRepository implements StampStore.Repository {

    @Override
    public Uni<StampState> load(int userId) {
        return Panache.withSession(() -> UserStamps.<UserStamps>findById(userId))
                .map(row -> row == null ? null : state(row));
    }

    @Override
    public Uni<Void> save(int userId, StampState state) {
        return Panache.withTransaction(() -> UserStamps.<UserStamps>findById(userId).flatMap(found -> {
            UserStamps row = found == null ? new UserStamps() : found;
            row.userId = userId;
            fill(row, state);
            row.updatedAt = LocalDateTime.now(ZoneOffset.UTC);
            return found == null ? row.persist().replaceWithVoid() : Uni.createFrom().voidItem();
        }));
    }

    static StampState state(UserStamps row) {
        return new StampState(row.map, row.stamps, row.stampedOn == null ? null : row.stampedOn.toString(), row.won);
    }

    static void fill(UserStamps row, StampState state) {
        row.map = state.map();
        row.stamps = state.stamps();
        row.stampedOn = state.day() == null ? null : LocalDate.parse(state.day());
        row.won = state.won();
    }
}
