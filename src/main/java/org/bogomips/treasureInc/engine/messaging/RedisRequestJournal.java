package org.bogomips.treasureInc.engine.messaging;

import io.quarkus.redis.datasource.ReactiveRedisDataSource;
import io.smallrye.mutiny.Uni;
import io.vertx.redis.client.Command;
import jakarta.enterprise.context.ApplicationScoped;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.time.Duration;

/**
 * The idempotency journal in Redis: {@code treasure_inc.requests.done.<replyId>}, "pending" while the request runs
 * ({@code SET NX EX}), then its reply envelope, kept {@code engine.streams.journal-ttl}.
 */
@ApplicationScoped
class RedisRequestJournal implements StreamRequestProcessor.Journal {

    static final String KEY_PREFIX = "treasure_inc.requests.done.";

    private final ReactiveRedisDataSource redis;
    private final String ttlSeconds;

    RedisRequestJournal(ReactiveRedisDataSource redis,
                        @ConfigProperty(name = "engine.streams.journal-ttl", defaultValue = "10m") Duration ttl) {
        this.redis = redis;
        this.ttlSeconds = String.valueOf(Math.max(1, ttl.toSeconds()));
    }

    @Override
    public Uni<String> begin(String replyId) {
        String key = KEY_PREFIX + replyId;
        return redis.execute(Command.SET, key, PENDING, "NX", "EX", ttlSeconds).flatMap(set -> set != null
                ? Uni.createFrom().nullItem()
                // known: its state; if it expired in between, it cannot be told apart from a lost execution
                : redis.execute(Command.GET, key).map(value -> value == null ? PENDING : value.toString()));
    }

    @Override
    public Uni<Void> complete(String replyId, String reply) {
        return redis.execute(Command.SET, KEY_PREFIX + replyId, reply, "EX", ttlSeconds).replaceWithVoid();
    }
}
