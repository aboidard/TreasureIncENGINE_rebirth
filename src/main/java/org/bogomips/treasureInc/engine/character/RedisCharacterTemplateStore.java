package org.bogomips.treasureInc.engine.character;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.redis.datasource.ReactiveRedisDataSource;
import io.quarkus.redis.datasource.value.ReactiveValueCommands;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import org.bogomips.treasureInc.engine.character.CharacterCatalog.Info;

import java.util.ArrayList;
import java.util.List;

/**
 * The characters of the game as a JSON list in the Redis key {@value #KEY}, with no expiry ({@link Info#toMap}).
 * Not to be mixed up with the keys treasure_inc.characters.&lt;publicKey&gt;, the characters of each user.
 */
@ApplicationScoped
class RedisCharacterTemplateStore implements CharacterTemplateService.Mirror {

    static final String KEY = "treasure_inc.game_characters";

    private final ReactiveValueCommands<String, String> values;
    private final ObjectMapper mapper;

    RedisCharacterTemplateStore(ReactiveRedisDataSource redis, ObjectMapper mapper) {
        this.values = redis.value(String.class, String.class);
        this.mapper = mapper;
    }

    @Override
    public Uni<List<Info>> read() {
        return values.get(KEY).map(json -> {
            if (json == null) {
                return null;
            }
            try {
                JsonNode list = mapper.readTree(json);
                if (!list.isArray() || list.isEmpty()) {
                    return null;
                }
                List<Info> characters = new ArrayList<>();
                list.forEach(node -> {
                    Info info = CharacterCatalog.fromJson(node);
                    if (info != null) {
                        characters.add(info);
                    }
                });
                return characters;
            } catch (JsonProcessingException e) {
                // rewritten from the database
                return null;
            }
        });
    }

    @Override
    public Uni<Void> write(List<Info> characters) {
        try {
            return values.set(KEY, mapper.writeValueAsString(characters.stream().map(Info::toMap).toList()));
        } catch (JsonProcessingException e) {
            return Uni.createFrom().failure(e);
        }
    }
}
