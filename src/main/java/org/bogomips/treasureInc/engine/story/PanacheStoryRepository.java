package org.bogomips.treasureInc.engine.story;

import io.quarkus.hibernate.reactive.panache.Panache;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** The maps of the story in PostgreSQL (table user_story_maps). */
@ApplicationScoped
class PanacheStoryRepository implements StoryStore.Repository {

    @Override
    public Uni<Map<String, StoryMap.State>> load(int userId) {
        return Panache.withSession(() -> UserStoryMap.<UserStoryMap>list("userId", userId)).map(rows -> {
            Map<String, StoryMap.State> maps = new TreeMap<>();
            rows.forEach(row -> maps.put(row.region, state(row.state)));
            return maps;
        });
    }

    @Override
    public Uni<Void> save(int userId, Map<String, StoryMap.State> maps) {
        return Panache.withTransaction(() -> UserStoryMap.<UserStoryMap>list("userId", userId).flatMap(rows -> {
            LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
            Map<String, StoryMap.State> left = new TreeMap<>(maps);
            for (UserStoryMap row : rows) {
                StoryMap.State state = left.remove(row.region);
                if (state != null) {
                    row.state = json(state);
                    row.updatedAt = now;
                }
            }
            List<UserStoryMap> missing = new ArrayList<>();
            left.forEach((region, state) -> {
                UserStoryMap row = new UserStoryMap();
                row.userId = userId;
                row.region = region;
                row.state = json(state);
                row.updatedAt = now;
                missing.add(row);
            });
            return missing.isEmpty() ? Uni.createFrom().voidItem() : UserStoryMap.persist(missing);
        }));
    }

    static Map<String, Object> json(StoryMap.State state) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("revealed", List.copyOf(new java.util.TreeSet<>(state.revealed())));
        Map<String, Integer> passes = new TreeMap<>();
        state.passes().forEach((caseId, count) -> passes.put(String.valueOf(caseId), count));
        json.put("passes", passes);
        return json;
    }

    /** JSON object keys are strings, and a number read back from JSON is not always an Integer. */
    static StoryMap.State state(Map<String, Object> json) {
        Set<Integer> revealed = new HashSet<>();
        Map<Integer, Integer> passes = new TreeMap<>();
        if (json != null) {
            if (json.get("revealed") instanceof List<?> list) {
                list.forEach(n -> revealed.add(((Number) n).intValue()));
            }
            if (json.get("passes") instanceof Map<?, ?> map) {
                map.forEach((k, v) -> passes.put(Integer.valueOf(String.valueOf(k)), ((Number) v).intValue()));
            }
        }
        return new StoryMap.State(revealed, passes);
    }
}
