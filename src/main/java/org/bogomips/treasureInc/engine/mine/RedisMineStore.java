package org.bogomips.treasureInc.engine.mine;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.redis.datasource.ReactiveRedisDataSource;
import io.quarkus.redis.datasource.value.ReactiveValueCommands;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;

/** One key per user, "treasure_inc.mine.&lt;publicKey&gt;": its last game (JSON), which expires (engine.mine.ttl). */
@ApplicationScoped
class RedisMineStore implements MineService.Store {

    static final String KEY_PREFIX = "treasure_inc.mine.";

    private final ReactiveValueCommands<String, String> values;
    private final ObjectMapper mapper;
    private final long ttlSeconds;

    RedisMineStore(ReactiveRedisDataSource redis, ObjectMapper mapper, MineConfig config) {
        this.values = redis.value(String.class, String.class);
        this.mapper = mapper;
        this.ttlSeconds = config.ttl().toSeconds();
    }

    @Override
    public Uni<MineGame> get(String publicKey) {
        return values.get(KEY_PREFIX + publicKey).map(json -> {
            try {
                return json == null ? null : mapper.readValue(json, MineGame.class);
            } catch (JsonProcessingException e) {
                throw new IllegalStateException("Corrupted game of the mine of " + publicKey, e);
            }
        });
    }

    @Override
    public Uni<Void> put(String publicKey, MineGame game) {
        try {
            return values.setex(KEY_PREFIX + publicKey, ttlSeconds, mapper.writeValueAsString(game));
        } catch (JsonProcessingException e) {
            return Uni.createFrom().failure(e);
        }
    }
}
