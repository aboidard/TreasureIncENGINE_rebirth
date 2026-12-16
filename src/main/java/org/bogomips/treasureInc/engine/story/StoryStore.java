package org.bogomips.treasureInc.engine.story;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;

import java.util.Map;
import java.util.TreeMap;

/**
 * The maps of the story of each player, by region, served from Redis and read from the database on a miss.
 * A change is only written to Redis; {@link #sync} writes it to the database later (see CacheSyncService).
 * Read-modify-write sequences must run inside the user's lock, and the caller marks the session dirty.
 */
@ApplicationScoped
public class StoryStore {

    private final Repository repository;
    private final Cache cache;

    public StoryStore(Repository repository, Cache cache) {
        this.repository = repository;
        this.cache = cache;
    }

    /** Every map of the player that went somewhere, by region; a region it never went to is absent. */
    public Uni<Atlas> get(String publicKey, int userId) {
        return cache.get(publicKey).flatMap(cached -> {
            if (cached != null) {
                return Uni.createFrom().item(cached);
            }
            return repository.load(userId).flatMap(maps -> {
                Atlas atlas = new Atlas(maps, false);
                return cache.put(publicKey, atlas).replaceWith(atlas);
            });
        });
    }

    /** The map of a region of the player: that of a newcomer (the village only) when it never went there. */
    public Uni<StoryMap.State> map(String publicKey, int userId, StoryMap.Layout layout) {
        return get(publicKey, userId).map(atlas -> atlas.map(layout));
    }

    /** Stores the map of a region in Redis only, flagged for the next synchronization. */
    public Uni<Void> save(String publicKey, int userId, String region, StoryMap.State state) {
        return get(publicKey, userId).flatMap(atlas -> cache.persist(publicKey, atlas.with(region, state)));
    }

    /** Writes the maps to the database if they changed since the last call. */
    public Uni<Void> sync(String publicKey, int userId) {
        return cache.get(publicKey).flatMap(atlas -> {
            if (atlas == null || !atlas.dirty()) {
                return Uni.createFrom().voidItem();
            }
            // the entry may expire again once the database holds it
            return repository.save(userId, atlas.maps()).flatMap(v -> cache.put(publicKey,
                    new Atlas(atlas.maps(), false)));
        });
    }

    public Uni<Void> evict(String publicKey) {
        return cache.evict(publicKey);
    }

    // ---- values

    /** The maps of a player by region, as kept in Redis; dirty says whether the database is behind. */
    public record Atlas(
            @JsonProperty("maps") Map<String, StoryMap.State> maps,
            @JsonProperty("dirty") boolean dirty) {

        public Atlas {
            maps = maps == null ? Map.of() : Map.copyOf(maps);
        }

        /** The map of a region: the start one when the player never went there. */
        public StoryMap.State map(StoryMap.Layout layout) {
            StoryMap.State state = maps.get(layout.region());
            return state == null ? layout.start() : state;
        }

        /** A dirty copy where this region has this map. */
        public Atlas with(String region, StoryMap.State state) {
            Map<String, StoryMap.State> all = new TreeMap<>(maps);
            all.put(region, state);
            return new Atlas(all, true);
        }
    }

    // ---- ports, implemented by the Panache and Redis adapters

    public interface Repository {
        /** The maps of the player by region; empty when it never went anywhere. */
        Uni<Map<String, StoryMap.State>> load(int userId);

        /** Writes the maps of the player, creating the rows of the regions the database does not have yet. */
        Uni<Void> save(int userId, Map<String, StoryMap.State> maps);
    }

    public interface Cache {
        /** Null when nothing is cached for this public key. */
        Uni<Atlas> get(String publicKey);

        /** Stores the maps with an expiry: the database has them too. */
        Uni<Void> put(String publicKey, Atlas atlas);

        /** Stores the maps without expiry: used while Redis is the only place holding their last state. */
        Uni<Void> persist(String publicKey, Atlas atlas);

        Uni<Void> evict(String publicKey);
    }
}
