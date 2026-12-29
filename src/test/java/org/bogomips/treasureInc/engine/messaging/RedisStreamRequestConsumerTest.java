package org.bogomips.treasureInc.engine.messaging;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.redis.datasource.RedisDataSource;
import io.vertx.mutiny.redis.client.Redis;
import io.vertx.mutiny.redis.client.RedisAPI;
import io.vertx.mutiny.redis.client.RedisConnection;
import io.vertx.redis.client.ResponseType;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import jakarta.inject.Inject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The stream transport against a real Redis: one entry in, one reply out on its replyTo channel, acknowledged.
 * Needs a reachable Redis (quarkus.redis.hosts of the test profile), so it only runs with -Dengine.it.redis=true:
 * {@code ./mvnw test -Dengine.it.redis=true -Dquarkus.redis.hosts=redis://localhost:56380}.
 */
@EnabledIfSystemProperty(named = "engine.it.redis", matches = "true")
@QuarkusTest
@TestProfile(RedisStreamRequestConsumerTest.Streams.class)
class RedisStreamRequestConsumerTest {

    // a constant: the profile and the test may see this class from two class loaders
    static final String STREAM = "treasure_inc.test.requests";

    public static class Streams implements QuarkusTestProfile {
        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of("engine.transport.pubsub", "false", "engine.transport.streams", "true",
                    "engine.streams.requests", STREAM, "engine.streams.claim-interval", "1h");
        }
    }

    @Inject
    RedisDataSource redis;

    @Inject
    ObjectMapper mapper;

    @Inject
    Redis client;

    @AfterEach
    void cleanUp() {
        redis.key().del(STREAM);
    }

    @Test
    void requestOfTheStreamIsAnsweredOnItsReplyChannelAndAcknowledged() throws Exception {
        String replyTo = "message-log-res.test-" + UUID.randomUUID();
        List<String> replies = new CopyOnWriteArrayList<>();
        // own subscriber connection, as RedisRequestListener: the pub/sub helper of Quarkus fails on this Redis
        RedisConnection conn = client.connect().await().indefinitely();
        conn.handler(r -> {
            if (r != null && (r.type() == ResponseType.MULTI || r.type() == ResponseType.PUSH) && r.size() >= 3
                    && "message".equalsIgnoreCase(r.get(0).toString())) {
                replies.add(r.get(2).toString());
            }
        });
        RedisAPI.api(conn).subscribe(List.of(replyTo)).await().indefinitely();
        try {
            String replyId = "test-" + UUID.randomUUID();
            String body = "{\"replyId\":\"" + replyId + "\",\"replyTo\":\"" + replyTo + "\",\"expiresAt\":"
                    + (System.currentTimeMillis() + 10_000) + ",\"payload\":{\"type\":\"healthcheck\",\"params\":{}}}";
            redis.stream(String.class).xadd(STREAM, Map.of(RedisStreamRequestConsumer.BODY, body));

            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (replies.isEmpty() && System.nanoTime() < deadline) {
                Thread.sleep(50);
            }
            assertEquals(1, replies.size());
            JsonNode reply = mapper.readTree(replies.get(0));
            assertEquals(replyId, reply.get("replyId").asText());
            assertEquals("UP", reply.at("/payload/status").asText());

            // acknowledged: nothing left pending in the group
            deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            long pending = -1;
            while (System.nanoTime() < deadline) {
                pending = redis.stream(String.class).xpending(STREAM, "engine").getPendingCount();
                if (pending == 0) {
                    break;
                }
                Thread.sleep(50);
            }
            assertEquals(0, pending);
        } finally {
            conn.close().await().indefinitely();
        }
    }
}
