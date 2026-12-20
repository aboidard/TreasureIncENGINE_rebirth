package org.bogomips.treasureInc.engine.boost;

import io.quarkus.redis.datasource.ReactiveRedisDataSource;
import io.quarkus.redis.datasource.value.ReactiveValueCommands;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;

import java.time.Duration;
import java.time.Instant;

/**
 * One key per user, "treasure_inc.xp_boost.&lt;publicKey&gt;": "&lt;endsAt&gt;|&lt;since&gt;" (ISO-8601), which
 * expires at the end of the bonus.
 */
@ApplicationScoped
class RedisXpBoostStore implements XpBoostService.Store {

    static final String KEY_PREFIX = "treasure_inc.xp_boost.";

    private final ReactiveValueCommands<String, String> values;

    RedisXpBoostStore(ReactiveRedisDataSource redis) {
        this.values = redis.value(String.class, String.class);
    }

    @Override
    public Uni<XpBoost> get(String publicKey) {
        return values.get(KEY_PREFIX + publicKey).map(RedisXpBoostStore::read);
    }

    @Override
    public Uni<Void> put(String publicKey, XpBoost boost, Duration ttl) {
        long seconds = Math.max(1, ttl.toSeconds() + 1);
        return values.setex(KEY_PREFIX + publicKey, seconds, boost.endsAt() + "|" + boost.since());
    }

    static XpBoost read(String value) {
        if (value == null) {
            return null;
        }
        String[] parts = value.split("\\|");
        try {
            Instant endsAt = Instant.parse(parts[0]);
            return new XpBoost(endsAt, parts.length > 1 ? Instant.parse(parts[1]) : endsAt);
        } catch (RuntimeException e) {
            return null;
        }
    }
}
