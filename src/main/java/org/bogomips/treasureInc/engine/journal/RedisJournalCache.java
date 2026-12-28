package org.bogomips.treasureInc.engine.journal;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.redis.datasource.ReactiveRedisDataSource;
import io.quarkus.redis.datasource.keys.ReactiveKeyCommands;
import io.quarkus.redis.datasource.value.ReactiveValueCommands;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.bogomips.treasureInc.engine.journal.JournalStore.Entry;

/** One key per user, "treasure_inc.journals.&lt;publicKey&gt;": {"states":{"tutorial":{...}},"dirty":true} */
@ApplicationScoped
class RedisJournalCache implements JournalStore.Cache {

    static final String KEY_PREFIX = "treasure_inc.journals.";

    private final ReactiveValueCommands<String, String> values;
    private final ReactiveKeyCommands<String> keys;
    private final ObjectMapper mapper;
    private final long ttlSeconds;

    RedisJournalCache(ReactiveRedisDataSource redis, ObjectMapper mapper,
                       @ConfigProperty(name = "engine.journals.cache-ttl-seconds", defaultValue = "300") long ttlSeconds) {
        this.values = redis.value(String.class, String.class);
        this.keys = redis.key(String.class);
        this.mapper = mapper;
        this.ttlSeconds = ttlSeconds;
    }

    @Override
    public Uni<Entry> get(String publicKey) {
        return values.get(KEY_PREFIX + publicKey).map(json -> json == null ? null : read(publicKey, json));
    }

    @Override
    public Uni<Void> put(String publicKey, Entry entry) {
        return write(entry).flatMap(json -> values.setex(KEY_PREFIX + publicKey, ttlSeconds, json));
    }

    @Override
    public Uni<Void> persist(String publicKey, Entry entry) {
        return write(entry).flatMap(json -> values.set(KEY_PREFIX + publicKey, json));
    }

    @Override
    public Uni<Void> evict(String publicKey) {
        return keys.del(KEY_PREFIX + publicKey).replaceWithVoid();
    }

    private Entry read(String publicKey, String json) {
        try {
            return mapper.readValue(json, Entry.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Corrupted journals cache entry for " + publicKey, e);
        }
    }

    private Uni<String> write(Entry entry) {
        try {
            return Uni.createFrom().item(mapper.writeValueAsString(entry));
        } catch (JsonProcessingException e) {
            return Uni.createFrom().failure(e);
        }
    }
}
