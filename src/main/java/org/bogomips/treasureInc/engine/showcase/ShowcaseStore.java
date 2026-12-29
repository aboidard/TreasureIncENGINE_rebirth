package org.bogomips.treasureInc.engine.showcase;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import org.bogomips.treasureInc.engine.item.ItemService;

import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * The items each player shows in the showcase of its hideout, served from Redis and read from the database on a miss.
 * Only their ids are kept: the item itself stays in the list of the player (see {@link ItemService}), so showing one
 * can neither lose nor copy it. A change is only written to Redis; {@link #sync} writes it to the database later (see
 * CacheSyncService). Read-modify-write sequences must run inside the user's lock.
 */
@ApplicationScoped
public class ShowcaseStore implements ItemService.Shown {

    private final Repository repository;
    private final Cache cache;

    public ShowcaseStore(Repository repository, Cache cache) {
        this.repository = repository;
        this.cache = cache;
    }

    /** The id of the item in each place that holds one; empty for an unknown public key. */
    public Uni<Map<Integer, Integer>> get(String publicKey) {
        return cache.get(publicKey).flatMap(cached -> cached != null ? Uni.createFrom().item(cached.places())
                : repository.load(publicKey).flatMap(places -> cache.put(publicKey, new Entry(places, false))
                        .replaceWith(places)));
    }

    @Override
    public Uni<Set<Integer>> shownIds(String publicKey) {
        return get(publicKey).map(places -> Set.copyOf(places.values()));
    }

    /** Stores a changed showcase in Redis only, flagged for the next synchronization. */
    Uni<Void> save(String publicKey, Map<Integer, Integer> places) {
        return cache.persist(publicKey, new Entry(places, true));
    }

    /** Writes the showcase to the database if it changed since the last call. */
    public Uni<Void> sync(String publicKey, int userId) {
        return cache.get(publicKey).flatMap(entry -> {
            if (entry == null || !entry.dirty()) {
                return Uni.createFrom().voidItem();
            }
            // the entry may expire again once the database holds it
            return repository.save(userId, entry.places())
                    .flatMap(v -> cache.put(publicKey, new Entry(entry.places(), false)));
        });
    }

    public Uni<Void> evict(String publicKey) {
        return cache.evict(publicKey);
    }

    /** The showcase of a player as kept in Redis: item id by place; dirty says whether the database is behind. */
    public record Entry(@JsonProperty("places") Map<Integer, Integer> places, @JsonProperty("dirty") boolean dirty) {

        public Entry {
            places = places == null ? Map.of() : new TreeMap<>(places);
        }
    }

    // ---- ports, implemented by the Panache and Redis adapters

    public interface Repository {
        /** The item id by place; empty when the player shows nothing, or when the public key is unknown. */
        Uni<Map<Integer, Integer>> load(String publicKey);

        /** Writes the showcase of the player, creating its row if the database does not have it yet. */
        Uni<Void> save(int userId, Map<Integer, Integer> places);
    }

    public interface Cache {
        /** Null when nothing is cached for this public key. */
        Uni<Entry> get(String publicKey);

        /** Stores the showcase with an expiry: the database has it too. */
        Uni<Void> put(String publicKey, Entry entry);

        /** Stores the showcase without expiry: used while Redis is the only place holding its last state. */
        Uni<Void> persist(String publicKey, Entry entry);

        Uni<Void> evict(String publicKey);
    }
}
