package org.bogomips.treasureInc.engine.story;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.redis.datasource.ReactiveRedisDataSource;
import io.quarkus.redis.datasource.keys.ReactiveKeyCommands;
import io.quarkus.redis.datasource.value.ReactiveValueCommands;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import org.bogomips.treasureInc.engine.story.StoryStore.Atlas;

/**
 * One key per user, "treasure_inc.story.&lt;publicKey&gt;":
 * {"maps":{"mordak":{"revealed":[7,8,13,14],"passes":{"8":1}}},"dirty":true}
 */
@ApplicationScoped
class RedisStoryCache implements StoryStore.Cache {

    static final String KEY_PREFIX = "treasure_inc.story.";

    private final ReactiveValueCommands<String, String> values;
    private final ReactiveKeyCommands<String> keys;
    private final ObjectMapper mapper;
    private final long ttlSeconds;

    RedisStoryCache(ReactiveRedisDataSource redis, ObjectMapper mapper, StoryConfig config) {
        this.values = redis.value(String.class, String.class);
        this.keys = redis.key(String.class);
        this.mapper = mapper;
        this.ttlSeconds = config.cacheTtlSeconds();
    }

    @Override
    public Uni<Atlas> get(String publicKey) {
        return values.get(key(publicKey)).map(json -> json == null ? null : read(publicKey, json));
    }

    @Override
    public Uni<Void> put(String publicKey, Atlas atlas) {
        return write(atlas).flatMap(json -> values.setex(key(publicKey), ttlSeconds, json));
    }

    @Override
    public Uni<Void> persist(String publicKey, Atlas atlas) {
        return write(atlas).flatMap(json -> values.set(key(publicKey), json));
    }

    @Override
    public Uni<Void> evict(String publicKey) {
        return keys.del(key(publicKey)).replaceWithVoid();
    }

    private static String key(String publicKey) {
        return KEY_PREFIX + publicKey;
    }

    private Atlas read(String publicKey, String json) {
        try {
            return mapper.readValue(json, Atlas.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Corrupted story cache entry for " + publicKey, e);
        }
    }

    private Uni<String> write(Atlas atlas) {
        try {
            return Uni.createFrom().item(mapper.writeValueAsString(atlas));
        } catch (JsonProcessingException e) {
            return Uni.createFrom().failure(e);
        }
    }
}
