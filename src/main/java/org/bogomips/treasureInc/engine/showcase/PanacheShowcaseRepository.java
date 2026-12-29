package org.bogomips.treasureInc.engine.showcase;

import io.quarkus.hibernate.reactive.panache.Panache;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import org.bogomips.treasureInc.engine.user.User;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.TreeMap;

/** The showcases of the players in PostgreSQL (table user_showcases). */
@ApplicationScoped
class PanacheShowcaseRepository implements ShowcaseStore.Repository {

    @Override
    public Uni<Map<Integer, Integer>> load(String publicKey) {
        return Panache.withSession(() -> User.<User>find("publicKey", publicKey).firstResult().flatMap(user ->
                user == null ? Uni.createFrom().item(Map.<Integer, Integer>of())
                        : UserShowcase.<UserShowcase>findById(user.id)
                                .map(row -> row == null ? Map.<Integer, Integer>of() : places(row.places))));
    }

    @Override
    public Uni<Void> save(int userId, Map<Integer, Integer> places) {
        return Panache.withTransaction(() -> UserShowcase.<UserShowcase>findById(userId).flatMap(found -> {
            UserShowcase row = found == null ? new UserShowcase() : found;
            row.userId = userId;
            row.places = json(places);
            row.updatedAt = LocalDateTime.now(ZoneOffset.UTC);
            return found == null ? row.persist().replaceWithVoid() : Uni.createFrom().voidItem();
        }));
    }

    /** JSON object keys are strings, and a number read back from JSON is not always an Integer. */
    static Map<Integer, Integer> places(Map<String, Object> json) {
        Map<Integer, Integer> places = new TreeMap<>();
        if (json != null) {
            json.forEach((place, id) -> places.put(Integer.valueOf(place), ((Number) id).intValue()));
        }
        return places;
    }

    static Map<String, Object> json(Map<Integer, Integer> places) {
        Map<String, Object> json = new TreeMap<>();
        places.forEach((place, id) -> json.put(String.valueOf(place), id));
        return json;
    }
}
