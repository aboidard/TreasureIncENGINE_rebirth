package org.bogomips.treasureInc.engine.arena;

import io.quarkus.redis.datasource.ReactiveRedisDataSource;
import io.quarkus.redis.datasource.keys.ReactiveKeyCommands;
import io.quarkus.redis.datasource.value.ReactiveValueCommands;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;

import java.time.Duration;

/** "treasure_inc.arena_training.&lt;publicKey&gt;.&lt;minute&gt;", which expires two minutes later. */
@ApplicationScoped
class RedisTrainingLimit implements ArenaService.TrainingLimit {

    private static final String PREFIX = "treasure_inc.arena_training.";

    private final ReactiveValueCommands<String, Long> counters;
    private final ReactiveKeyCommands<String> keys;

    RedisTrainingLimit(ReactiveRedisDataSource redis) {
        this.counters = redis.value(String.class, Long.class);
        this.keys = redis.key(String.class);
    }

    @Override
    public Uni<Integer> count(String publicKey) {
        String key = PREFIX + publicKey + "." + System.currentTimeMillis() / 60_000;
        return counters.incr(key).flatMap(n -> keys.expire(key, Duration.ofMinutes(2)).replaceWith(n.intValue()));
    }
}
