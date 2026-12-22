package org.bogomips.treasureInc.engine.material;

import io.quarkus.hibernate.reactive.panache.Panache;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;

/** The materials of the players in PostgreSQL (table user_materials). */
@ApplicationScoped
class PanacheMaterialRepository implements MaterialStore.Repository {

    @Override
    public Uni<Materials> load(int userId) {
        return Panache.withSession(() -> UserMaterials.<UserMaterials>findById(userId)).map(row -> {
            if (row == null || row.counts == null) {
                return Materials.NONE;
            }
            Map<String, Integer> counts = new HashMap<>();
            row.counts.forEach((kind, units) -> counts.put(kind, ((Number) units).intValue()));
            return new Materials(counts);
        });
    }

    @Override
    public Uni<Void> save(int userId, Materials materials) {
        Map<String, Object> counts = new HashMap<>(materials.counts());
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        return Panache.withTransaction(() -> UserMaterials.<UserMaterials>findById(userId).flatMap(row -> {
            if (row != null) {
                row.counts = counts;
                row.updatedAt = now;
                return Uni.createFrom().voidItem();
            }
            UserMaterials created = new UserMaterials();
            created.userId = userId;
            created.counts = counts;
            created.updatedAt = now;
            return created.persist().replaceWithVoid();
        }));
    }
}
