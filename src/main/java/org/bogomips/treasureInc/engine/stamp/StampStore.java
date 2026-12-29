package org.bogomips.treasureInc.engine.stamp;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import org.bogomips.treasureInc.engine.user.UserService;

/**
 * The stamps of each player, served from Redis and read from the database on a miss. A change is only written to
 * Redis; {@link #sync} writes it to the database later (see CacheSyncService). Everything runs inside the user's lock.
 */
@ApplicationScoped
public class StampStore {

    private final Repository repository;
    private final Cache cache;
    private final UserService users;

    public StampStore(Repository repository, Cache cache, UserService users) {
        this.repository = repository;
        this.cache = cache;
        this.users = users;
    }

    /** {@link StampState#EMPTY} for a player who never stamped. */
    Uni<StampState> getLocked(String publicKey, int userId) {
        return cache.get(publicKey).flatMap(cached -> cached != null ? Uni.createFrom().item(cached.state())
                : repository.load(userId).map(state -> state == null ? StampState.EMPTY : state)
                        .flatMap(state -> cache.put(publicKey, new Entry(state, false)).replaceWith(state)));
    }

    Uni<Void> saveLocked(String publicKey, StampState state) {
        return cache.persist(publicKey, new Entry(state, true)).flatMap(v -> users.markDirty(publicKey));
    }

    /** Writes the stamps to the database if they changed since the last call. */
    public Uni<Void> sync(String publicKey, int userId) {
        return cache.get(publicKey).flatMap(entry -> {
            if (entry == null || !entry.dirty()) {
                return Uni.createFrom().voidItem();
            }
            // the entry may expire again once the database holds it
            return repository.save(userId, entry.state())
                    .flatMap(v -> cache.put(publicKey, new Entry(entry.state(), false)));
        });
    }

    public Uni<Void> evict(String publicKey) {
        return cache.evict(publicKey);
    }

    /** The stamps of a player as kept in Redis; dirty says whether the database is behind. */
    public record Entry(@JsonProperty("state") StampState state, @JsonProperty("dirty") boolean dirty) {
    }

    // ---- ports, implemented by the Panache and Redis adapters

    public interface Repository {
        /** Null when the player never stamped. */
        Uni<StampState> load(int userId);

        /** Writes the stamps of the player, creating its row if the database does not have it yet. */
        Uni<Void> save(int userId, StampState state);
    }

    public interface Cache {
        /** Null when nothing is cached for this public key. */
        Uni<Entry> get(String publicKey);

        /** Stores the stamps with an expiry: the database has them too. */
        Uni<Void> put(String publicKey, Entry entry);

        /** Stores the stamps without expiry: used while Redis is the only place holding their last state. */
        Uni<Void> persist(String publicKey, Entry entry);

        Uni<Void> evict(String publicKey);
    }
}
