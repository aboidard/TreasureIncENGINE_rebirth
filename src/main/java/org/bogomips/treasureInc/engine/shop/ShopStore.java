package org.bogomips.treasureInc.engine.shop;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;

/**
 * The shop of the day of each player, served from Redis and read from the database on a miss. A change is only written
 * to Redis; {@link #sync} writes it to the database later (see CacheSyncService). Read-modify-write sequences must run
 * inside the user's lock, and the caller marks the session dirty.
 */
@ApplicationScoped
public class ShopStore {

    private final Repository repository;
    private final Cache cache;

    public ShopStore(Repository repository, Cache cache) {
        this.repository = repository;
        this.cache = cache;
    }

    /** The last shop drawn for the player, maybe for a day that is over; null when it never had one. */
    public Uni<ShopState> get(String publicKey, int userId) {
        return cache.get(publicKey).flatMap(cached -> {
            if (cached != null) {
                return Uni.createFrom().item(cached.state());
            }
            return repository.load(userId).flatMap(state -> state == null ? Uni.createFrom().nullItem()
                    : cache.put(publicKey, new Entry(state, false)).replaceWith(state));
        });
    }

    /** Stores the shop in Redis only, flagged for the next synchronization. */
    public Uni<Void> save(String publicKey, ShopState state) {
        return cache.persist(publicKey, new Entry(state, true));
    }

    /** Writes the shop to the database if it changed since the last call. */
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

    /** The shop of a player as kept in Redis; dirty says whether the database is behind. */
    public record Entry(@JsonProperty("state") ShopState state, @JsonProperty("dirty") boolean dirty) {
    }

    // ---- ports, implemented by the Panache and Redis adapters

    public interface Repository {
        /** Null when the player never opened the shop. */
        Uni<ShopState> load(int userId);

        /** Writes the shop of the player over the one before. */
        Uni<Void> save(int userId, ShopState state);
    }

    public interface Cache {
        /** Null when nothing is cached for this public key. */
        Uni<Entry> get(String publicKey);

        /** Stores the shop with an expiry: the database has it too. */
        Uni<Void> put(String publicKey, Entry entry);

        /** Stores the shop without expiry: used while Redis is the only place holding its last state. */
        Uni<Void> persist(String publicKey, Entry entry);

        Uni<Void> evict(String publicKey);
    }
}
