package org.bogomips.treasureInc.engine.character;

import io.quarkus.hibernate.reactive.panache.Panache;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import org.bogomips.treasureInc.engine.user.User;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

@ApplicationScoped
class PanacheCharacterRepository implements CrewStore.Repository {

    @Override
    public Uni<CrewStore.Roster> load(String publicKey, int count) {
        return Panache.withTransaction(() -> User.<User>find("publicKey", publicKey).firstResult().flatMap(user -> {
            if (user == null) {
                return Uni.createFrom().nullItem();
            }
            return ofUser(user.id).flatMap(existing -> {
                Map<Integer, Map<Integer, Integer>> crew = new TreeMap<>();
                Map<Integer, Integer> copies = new TreeMap<>();
                Map<Integer, Integer> xp = new TreeMap<>();
                existing.forEach(c -> {
                    crew.put(c.num, slots(c.equipment));
                    copies.put(c.num, c.copies == null ? 1 : c.copies);
                    xp.put(c.num, c.xp == null ? 0 : c.xp);
                });
                List<GameCharacter> missing = new ArrayList<>();
                for (int num = 1; num <= count; num++) {
                    if (crew.putIfAbsent(num, Map.of()) == null) {
                        copies.put(num, 1);
                        missing.add(newCharacter(user.id, num, Map.of(), 1, 0));
                    }
                }
                Uni<Void> created = missing.isEmpty() ? Uni.createFrom().voidItem() : GameCharacter.persist(missing);
                // one after the other: a reactive session does not run two queries at once
                return created.flatMap(v -> UserSummons.<UserSummons>findById(user.id))
                        .map(row -> new CrewStore.Roster(crew, copies, xp, summons(row)));
            });
        }));
    }

    @Override
    public Uni<CrewStore.Summons> loadSummons(String publicKey) {
        return Panache.withSession(() -> User.<User>find("publicKey", publicKey).firstResult().flatMap(user ->
                user == null ? Uni.createFrom().<CrewStore.Summons>nullItem()
                        : UserSummons.<UserSummons>findById(user.id).map(PanacheCharacterRepository::summons)));
    }

    @Override
    public Uni<Void> save(int userId, CrewStore.Roster roster) {
        return Panache.withTransaction(() -> ofUser(userId).flatMap(existing -> {
            LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
            Map<Integer, Map<Integer, Integer>> left = new TreeMap<>(roster.equipment());
            for (GameCharacter c : existing) {
                Map<Integer, Integer> worn = left.remove(c.num);
                if (worn != null) {
                    c.equipment = json(worn);
                    c.copies = roster.copies().getOrDefault(c.num, 1);
                    c.xp = roster.xp().getOrDefault(c.num, 0);
                    c.updatedAt = now;
                }
            }
            // the characters recruited since the last synchronization
            List<GameCharacter> missing = left.entrySet().stream()
                    .map(e -> newCharacter(userId, e.getKey(), e.getValue(),
                            roster.copies().getOrDefault(e.getKey(), 1), roster.xp().getOrDefault(e.getKey(), 0)))
                    .toList();
            Uni<Void> created = missing.isEmpty() ? Uni.createFrom().voidItem() : GameCharacter.persist(missing);
            return created.flatMap(v -> saveSummons(userId, roster.summons(), now));
        }));
    }

    /** In the transaction of the characters. Nothing is written when the summons are not known, or still empty. */
    private static Uni<Void> saveSummons(int userId, CrewStore.Summons summons, LocalDateTime now) {
        if (summons == null) {
            return Uni.createFrom().voidItem();
        }
        return UserSummons.<UserSummons>findById(userId).flatMap(found -> {
            if (found == null && summons.empty()) {
                return Uni.createFrom().voidItem();
            }
            UserSummons row = found == null ? new UserSummons() : found;
            row.userId = userId;
            row.tokens = summons.tokens();
            row.pity = new TreeMap<>(summons.pity());
            row.discounts = new TreeMap<>(summons.discounts());
            if (summons.converted() != null) {
                row.duplicatesConverted = summons.converted();
                row.convertedTokens = summons.convertedTokens();
            } else if (found == null) {
                row.duplicatesConverted = false;
                row.convertedTokens = 0;
            }
            row.updatedAt = now;
            return found == null ? row.persist().replaceWithVoid() : Uni.createFrom().voidItem();
        });
    }

    private static CrewStore.Summons summons(UserSummons row) {
        if (row == null) {
            return CrewStore.Summons.NONE;
        }
        Map<String, Integer> pity = new TreeMap<>();
        if (row.pity != null) {
            // a number read back from JSON is not always an Integer
            ((Map<String, ?>) row.pity).forEach((portal, draws) -> pity.put(portal, ((Number) draws).intValue()));
        }
        return new CrewStore.Summons(row.tokens == null ? 0 : row.tokens, pity,
                row.discounts == null ? Map.of() : new TreeMap<>(row.discounts),
                Boolean.TRUE.equals(row.duplicatesConverted), row.convertedTokens == null ? 0 : row.convertedTokens);
    }

    private static Uni<List<GameCharacter>> ofUser(int userId) {
        return GameCharacter.list("userId = ?1 order by num", userId);
    }

    private static GameCharacter newCharacter(int userId, int num, Map<Integer, Integer> equipment, int copies,
                                              int xp) {
        GameCharacter c = new GameCharacter();
        c.userId = userId;
        c.num = num;
        c.equipment = json(equipment);
        c.copies = copies;
        c.xp = xp;
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        c.createdAt = now;
        c.updatedAt = now;
        return c;
    }

    /** JSON object keys are strings, and a number read back from JSON is not always an Integer. */
    private static Map<Integer, Integer> slots(Map<String, ?> json) {
        Map<Integer, Integer> slots = new TreeMap<>();
        if (json != null) {
            json.forEach((slot, id) -> slots.put(Integer.valueOf(slot), ((Number) id).intValue()));
        }
        return slots;
    }

    private static Map<String, Integer> json(Map<Integer, Integer> slots) {
        Map<String, Integer> json = new TreeMap<>();
        slots.forEach((slot, id) -> json.put(String.valueOf(slot), id));
        return json;
    }
}
