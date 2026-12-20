package org.bogomips.treasureInc.engine.boost;

import io.smallrye.mutiny.Uni;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

/** The experience bonuses of the tests: kept in a map, never dropped (the service ignores those that are over). */
public class InMemoryXpBoosts implements XpBoostService.Store {

    public final Map<String, XpBoost> boosts = new HashMap<>();
    public final Map<String, Duration> ttls = new HashMap<>();

    @Override
    public Uni<XpBoost> get(String publicKey) {
        return Uni.createFrom().item(boosts.get(publicKey));
    }

    @Override
    public Uni<Void> put(String publicKey, XpBoost boost, Duration ttl) {
        boosts.put(publicKey, boost);
        ttls.put(publicKey, ttl);
        return Uni.createFrom().voidItem();
    }
}
