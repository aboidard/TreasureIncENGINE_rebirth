package org.bogomips.treasureInc.engine.material;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import org.bogomips.treasureInc.engine.user.UserService;

import java.util.Map;

/**
 * The materials of each player (ore, plants), served from Redis and read from the database on a miss. A change is
 * only written to Redis; {@link #sync} writes it to the database later (see CacheSyncService).
 */
@ApplicationScoped
public class MaterialStore {

    private final Repository repository;
    private final Cache cache;
    private final UserService users;
    private final UserService.Lock lock;

    public MaterialStore(Repository repository, Cache cache, UserService users, UserService.Lock lock) {
        this.repository = repository;
        this.cache = cache;
        this.users = users;
        this.lock = lock;
    }

    /** The materials of the player, for a caller that does not hold its lock. */
    public Uni<Materials> current(String publicKey, int userId) {
        return lock.withLock(publicKey, () -> getLocked(publicKey, userId));
    }

    /** The materials of the player, none when it never had any. Call it inside the user's lock. */
    public Uni<Materials> getLocked(String publicKey, int userId) {
        return cache.get(publicKey).flatMap(cached -> cached != null ? Uni.createFrom().item(cached.materials())
                : repository.load(userId).flatMap(materials ->
                        cache.put(publicKey, new Entry(materials, false)).replaceWith(materials)));
    }

    /**
     * Gives units of materials to a logged player; emits what it has then. Only Redis is written, the session is
     * flagged for the next synchronization. Call it inside the user's lock.
     */
    public Uni<Materials> addLocked(String publicKey, int userId, Map<String, Integer> added) {
        return getLocked(publicKey, userId).flatMap(before -> {
            Materials after = before.plus(added);
            return after.equals(before) ? Uni.createFrom().item(before)
                    : cache.persist(publicKey, new Entry(after, true)).flatMap(v -> users.markDirty(publicKey))
                            .replaceWith(after);
        });
    }

    /**
     * Exchanges materials of a logged player: takes some and gives others in one write (the forge makes ingots of ore).
     * Emits the materials then, or null, changing nothing, when there are not enough of what is taken. Call it inside
     * the user's lock.
     */
    public Uni<Materials> exchangeLocked(String publicKey, int userId, Map<String, Integer> taken,
                                         Map<String, Integer> given) {
        return getLocked(publicKey, userId).flatMap(before -> {
            if (!before.has(taken)) {
                return Uni.createFrom().nullItem();
            }
            Materials after = before.minus(taken).plus(given);
            return after.equals(before) ? Uni.createFrom().item(before)
                    : cache.persist(publicKey, new Entry(after, true)).flatMap(v -> users.markDirty(publicKey))
                            .replaceWith(after);
        });
    }

    /** Writes the materials to the database if they changed since the last call. */
    public Uni<Void> sync(String publicKey, int userId) {
        return cache.get(publicKey).flatMap(entry -> {
            if (entry == null || !entry.dirty()) {
                return Uni.createFrom().voidItem();
            }
            // the entry may expire again once the database holds it
            return repository.save(userId, entry.materials())
                    .flatMap(v -> cache.put(publicKey, new Entry(entry.materials(), false)));
        });
    }

    public Uni<Void> evict(String publicKey) {
        return cache.evict(publicKey);
    }

    /** The materials of a player as kept in Redis; dirty says whether the database is behind. */
    public record Entry(@JsonProperty("materials") Materials materials, @JsonProperty("dirty") boolean dirty) {
    }

    // ---- ports, implemented by the Panache and Redis adapters

    public interface Repository {
        /** {@link Materials#NONE} when the player never had any. */
        Uni<Materials> load(int userId);

        /** Writes the materials of the player over those before. */
        Uni<Void> save(int userId, Materials materials);
    }

    public interface Cache {
        /** Null when nothing is cached for this public key. */
        Uni<Entry> get(String publicKey);

        /** Stores the materials with an expiry: the database has them too. */
        Uni<Void> put(String publicKey, Entry entry);

        /** Stores the materials without expiry: used while Redis is the only place holding their last state. */
        Uni<Void> persist(String publicKey, Entry entry);

        Uni<Void> evict(String publicKey);
    }
}
