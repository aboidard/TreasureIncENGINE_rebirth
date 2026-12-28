package org.bogomips.treasureInc.engine.journal;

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
import java.util.TreeSet;

/** The journals of the players in PostgreSQL (table user_journals). */
@ApplicationScoped
class PanacheJournalRepository implements JournalStore.Repository {

    @Override
    public Uni<Map<String, JournalState>> load(int userId) {
        return Panache.withSession(() -> UserJournal.<UserJournal>list("userId", userId)).map(rows -> {
            Map<String, JournalState> states = new TreeMap<>();
            rows.forEach(row -> states.put(row.journal, state(row.state)));
            return states;
        });
    }

    @Override
    public Uni<Void> save(int userId, Map<String, JournalState> states) {
        return Panache.withTransaction(() -> UserJournal.<UserJournal>list("userId", userId).flatMap(rows -> {
            LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
            Map<String, JournalState> left = new TreeMap<>(states);
            for (UserJournal row : rows) {
                JournalState state = left.remove(row.journal);
                if (state != null) {
                    row.state = json(state);
                    row.updatedAt = now;
                }
            }
            List<UserJournal> missing = new ArrayList<>();
            left.forEach((journal, state) -> {
                UserJournal row = new UserJournal();
                row.userId = userId;
                row.journal = journal;
                row.state = json(state);
                row.updatedAt = now;
                missing.add(row);
            });
            return missing.isEmpty() ? Uni.createFrom().voidItem() : UserJournal.persist(missing);
        }));
    }

    static Map<String, Object> json(JournalState state) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("progress", new TreeMap<>(state.progress()));
        json.put("claimed", List.copyOf(new TreeSet<>(state.claimed())));
        json.put("presented", state.presented());
        return json;
    }

    /** A number read back from JSON is not always an Integer. */
    static JournalState state(Map<String, Object> json) {
        Map<String, Integer> progress = new TreeMap<>();
        Set<String> claimed = new HashSet<>();
        if (json == null) {
            return JournalState.EMPTY;
        }
        if (json.get("progress") instanceof Map<?, ?> map) {
            map.forEach((step, count) -> progress.put(String.valueOf(step), ((Number) count).intValue()));
        }
        if (json.get("claimed") instanceof List<?> list) {
            list.forEach(step -> claimed.add(String.valueOf(step)));
        }
        return new JournalState(progress, claimed, Boolean.TRUE.equals(json.get("presented")));
    }
}
