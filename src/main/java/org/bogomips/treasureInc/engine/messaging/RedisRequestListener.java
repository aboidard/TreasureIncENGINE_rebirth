package org.bogomips.treasureInc.engine.messaging;

import io.micrometer.core.instrument.MeterRegistry;
import io.quarkus.redis.datasource.ReactiveRedisDataSource;
import io.quarkus.redis.datasource.pubsub.ReactivePubSubCommands;
import io.quarkus.runtime.ShutdownEvent;
import io.quarkus.runtime.StartupEvent;
import io.quarkus.vertx.core.runtime.context.VertxContextSafetyToggle;
import io.smallrye.common.vertx.VertxContext;
import io.vertx.mutiny.core.Vertx;
import io.vertx.mutiny.redis.client.Redis;
import io.vertx.mutiny.redis.client.RedisAPI;
import io.vertx.mutiny.redis.client.RedisConnection;
import io.vertx.mutiny.redis.client.Response;
import io.vertx.redis.client.ResponseType;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

import java.util.List;

/**
 * Redis pub/sub adapter (enabled by {@code engine.transport.pubsub}, the default): feeds incoming messages to the
 * {@link RequestDispatcher} and publishes the replies, on the channel the request asked for ({@link ReplyRouting}).
 * Every engine instance receives every message: with several instances, use the stream transport
 * ({@link RedisStreamRequestConsumer}, docs/redis-streams.md).
 */
@ApplicationScoped
class RedisRequestListener {

    private static final Logger LOG = Logger.getLogger(RedisRequestListener.class);
    private static final long RESUBSCRIBE_DELAY_MS = 2000;

    private final Vertx vertx;
    private final Redis redis;
    private final ReactivePubSubCommands<String> publisher;
    private final RequestDispatcher dispatcher;
    private final RedisRequestStats stats;
    private final String requestChannel;
    private final ReplyRouting routing;
    private final MeterRegistry metrics;
    private final boolean enabled;

    private volatile boolean stopped;
    private volatile RedisConnection subscriberConnection;

    RedisRequestListener(Vertx vertx,
                                Redis redis,
                                ReactiveRedisDataSource dataSource,
                                RequestDispatcher dispatcher,
                                RedisRequestStats stats,
                                @ConfigProperty(name = "engine.channels.requests") String requestChannel,
                                ReplyRouting routing,
                                MeterRegistry metrics,
                                @ConfigProperty(name = "engine.transport.pubsub", defaultValue = "true") boolean enabled) {
        this.vertx = vertx;
        this.redis = redis;
        this.publisher = dataSource.pubsub(String.class);
        this.dispatcher = dispatcher;
        this.stats = stats;
        this.requestChannel = requestChannel;
        this.routing = routing;
        this.metrics = metrics;
        this.enabled = enabled;
    }

    void onStart(@Observes StartupEvent ev) {
        if (enabled) {
            subscribe();
        } else {
            LOG.infof("event=pubsub_disabled channel=%s", requestChannel);
        }
    }

    void onStop(@Observes ShutdownEvent ev) {
        stopped = true;
        RedisConnection conn = subscriberConnection;
        if (conn != null) {
            conn.close().subscribe().with(v -> { }, e -> LOG.debug("Error closing subscriber connection", e));
        }
    }

    // Own subscriber connection: ignores non-array frames instead of crashing the event loop.
    private void subscribe() {
        redis.connect()
                .flatMap(conn -> {
                    if (stopped) {
                        return conn.close().replaceWith(conn);
                    }
                    subscriberConnection = conn;
                    conn.handler(this::handleFrame);
                    conn.exceptionHandler(t -> LOG.error("Redis subscriber error", t));
                    conn.endHandler(this::resubscribeLater);
                    return RedisAPI.api(conn).subscribe(List.of(requestChannel)).replaceWith(conn);
                })
                .subscribe().with(
                        c -> LOG.infof("Subscribed to %s", requestChannel),
                        e -> {
                            if (!stopped) {
                                LOG.error("Redis subscription failed", e);
                            }
                            resubscribeLater();
                        });
    }

    private void resubscribeLater() {
        if (!stopped) {
            vertx.setTimer(RESUBSCRIBE_DELAY_MS, id -> subscribe());
        }
    }

    void handleFrame(Response r) {
        if (r == null || (r.type() != ResponseType.MULTI && r.type() != ResponseType.PUSH)) {
            if (r != null && r.type() == ResponseType.ERROR) {
                LOG.warnf("Redis error frame on subscriber connection: %s", r);
            } else {
                LOG.debugf("Ignoring non-array redis frame: %s", r == null ? null : r.type());
            }
            return;
        }
        if (r.size() >= 3 && "message".equalsIgnoreCase(r.get(0).toString())) {
            String channel = r.get(1).toString();
            String message = r.get(2).toString();
            LOG.debugf("event=message_received channel=%s bytes=%d thread=%s", channel, message.length(),
                    Thread.currentThread().getName());
            // Hibernate Reactive needs a safe duplicated Vert.x context
            io.vertx.core.Context ctx = VertxContext.getOrCreateDuplicatedContext(vertx.getOrCreateContext().getDelegate());
            VertxContextSafetyToggle.setContextSafe(ctx, true);
            ctx.runOnContext(v -> onMessage(message));
        }
    }

    void onMessage(String message) {
        stats.record();
        dispatcher.dispatch(message)
                .onItem().ifNotNull().transformToUni(reply -> publisher.publish(routing.channelFor(reply.replyTo()), reply.json())
                        .invoke(() -> LOG.debugf("event=reply_published replyId=%s channel=%s bytes=%d",
                                reply.replyId(), routing.channelFor(reply.replyTo()), reply.json().length())))
                .subscribe().with(
                        n -> metrics.counter("engine.requests", "transport", "pubsub", "outcome", "processed").increment(),
                        e -> LOG.errorf(e, "event=message_failed reason=%s", e.toString()));
    }
}
