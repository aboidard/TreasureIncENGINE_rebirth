package org.bogomips.treasureInc.engine.news;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.redis.datasource.ReactiveRedisDataSource;
import io.quarkus.redis.datasource.value.ReactiveValueCommands;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;

import java.util.ArrayList;
import java.util.List;

/** The published articles as a JSON list in the Redis key {@value #KEY}, with no expiry ({@link NewsArticle#toMap}). */
@ApplicationScoped
class RedisNewsStore implements NewsService.Mirror {

    static final String KEY = "treasure_inc.news";

    private final ReactiveValueCommands<String, String> values;
    private final ObjectMapper mapper;

    RedisNewsStore(ReactiveRedisDataSource redis, ObjectMapper mapper) {
        this.values = redis.value(String.class, String.class);
        this.mapper = mapper;
    }

    @Override
    public Uni<List<NewsArticle>> read() {
        return values.get(KEY).map(json -> {
            if (json == null) {
                return null;
            }
            try {
                JsonNode list = mapper.readTree(json);
                if (!list.isArray()) {
                    return null;
                }
                List<NewsArticle> news = new ArrayList<>();
                list.forEach(node -> {
                    NewsArticle a = NewsArticle.fromJson(node);
                    if (a != null) {
                        news.add(a);
                    }
                });
                return news;
            } catch (JsonProcessingException e) {
                // rewritten from the database
                return null;
            }
        });
    }

    @Override
    public Uni<Void> write(List<NewsArticle> published) {
        try {
            return values.set(KEY, mapper.writeValueAsString(published.stream().map(NewsArticle::toMap).toList()));
        } catch (JsonProcessingException e) {
            return Uni.createFrom().failure(e);
        }
    }
}
