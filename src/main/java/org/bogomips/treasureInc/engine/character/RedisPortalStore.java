package org.bogomips.treasureInc.engine.character;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.redis.datasource.ReactiveRedisDataSource;
import io.quarkus.redis.datasource.value.ReactiveValueCommands;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;

import java.util.ArrayList;
import java.util.List;

/** The portals as a JSON list in the Redis key {@value #KEY}, with no expiry ({@link Portal#toMap}). */
@ApplicationScoped
class RedisPortalStore implements PortalService.Mirror {

    static final String KEY = "treasure_inc.portals";

    private final ReactiveValueCommands<String, String> values;
    private final ObjectMapper mapper;

    RedisPortalStore(ReactiveRedisDataSource redis, ObjectMapper mapper) {
        this.values = redis.value(String.class, String.class);
        this.mapper = mapper;
    }

    @Override
    public Uni<List<Portal>> read() {
        return values.get(KEY).map(json -> {
            if (json == null) {
                return null;
            }
            try {
                JsonNode list = mapper.readTree(json);
                if (!list.isArray()) {
                    return null;
                }
                List<Portal> portals = new ArrayList<>();
                list.forEach(node -> {
                    Portal p = Portal.fromJson(node);
                    if (p != null) {
                        portals.add(p);
                    }
                });
                return portals;
            } catch (JsonProcessingException e) {
                // rewritten from the database
                return null;
            }
        });
    }

    @Override
    public Uni<Void> write(List<Portal> portals) {
        try {
            return values.set(KEY, mapper.writeValueAsString(portals.stream().map(Portal::toMap).toList()));
        } catch (JsonProcessingException e) {
            return Uni.createFrom().failure(e);
        }
    }
}
