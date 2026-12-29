package org.bogomips.treasureInc.engine.messaging;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import io.quarkus.redis.datasource.ReactiveRedisDataSource;
import io.quarkus.redis.datasource.pubsub.ReactivePubSubCommands;
import io.quarkus.redis.datasource.stream.ReactiveStreamCommands;
import io.quarkus.redis.datasource.stream.StreamMessage;
import io.quarkus.redis.datasource.stream.XGroupCreateArgs;
import io.quarkus.redis.datasource.stream.XReadGroupArgs;
import io.quarkus.runtime.ShutdownEvent;
import io.quarkus.runtime.StartupEvent;
import io.quarkus.vertx.core.runtime.context.VertxContextSafetyToggle;
import io.smallrye.common.vertx.VertxContext;
import io.smallrye.mutiny.Uni;
import io.vertx.mutiny.core.Vertx;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Redis Streams adapter (enabled by {@code engine.transport.streams}): reads the request stream as a member of a
 * consumer group, so each request reaches one engine instance only, feeds it to the {@link StreamRequestProcessor}
 * and acknowledges it (XACK); takes over the entries left unacknowledged by a dead instance (XAUTOCLAIM).
 * See docs/redis-streams.md.
 */
@ApplicationScoped
class RedisStreamRequestConsumer {

    private static final Logger LOG = Logger.getLogger(RedisStreamRequestConsumer.class);
    static final String BODY = "body";
    private static final long RETRY_DELAY_MS = 2000;
    private static final long FULL_DELAY_MS = 20;

    private final Vertx vertx;
    private final ReactiveStreamCommands<String, String, String> streams;
    private final StreamRequestProcessor processor;
    private final RedisRequestStats stats;
    private final MeterRegistry metrics;
    private final boolean enabled;
    private final String stream;
    private final String group;
    private final String consumer;
    private final int maxInFlight;
    private final Duration block;
    private final Duration claimInterval;
    private final Duration claimMinIdle;
    private final AtomicInteger inFlight = new AtomicInteger();

    private volatile boolean stopped;
    private volatile long claimTimer = -1;

    RedisStreamRequestConsumer(Vertx vertx, ReactiveRedisDataSource redis, ObjectMapper mapper,
                               RequestDispatcher dispatcher, RedisRequestJournal journal, ReplyRouting routing,
                               RedisRequestStats stats, MeterRegistry metrics,
                               @ConfigProperty(name = "engine.transport.streams", defaultValue = "false") boolean enabled,
                               @ConfigProperty(name = "engine.streams.requests", defaultValue = "treasure_inc.requests") String stream,
                               @ConfigProperty(name = "engine.streams.group", defaultValue = "engine") String group,
                               @ConfigProperty(name = "engine.streams.consumer", defaultValue = "engine") String consumerPrefix,
                               @ConfigProperty(name = "engine.streams.max-in-flight", defaultValue = "64") int maxInFlight,
                               @ConfigProperty(name = "engine.streams.block", defaultValue = "2s") Duration block,
                               @ConfigProperty(name = "engine.streams.claim-interval", defaultValue = "10s") Duration claimInterval,
                               @ConfigProperty(name = "engine.streams.claim-min-idle", defaultValue = "15s") Duration claimMinIdle,
                               @ConfigProperty(name = "engine.streams.max-age", defaultValue = "30s") Duration maxAge) {
        this.vertx = vertx;
        this.streams = redis.stream(String.class, String.class, String.class);
        ReactivePubSubCommands<String> publisher = redis.pubsub(String.class);
        this.processor = new StreamRequestProcessor(mapper, dispatcher::dispatch, journal,
                (channel, json) -> publisher.publish(channel, json), routing, maxAge, System::currentTimeMillis);
        this.stats = stats;
        this.metrics = metrics;
        this.enabled = enabled;
        this.stream = stream;
        this.group = group;
        // a new name at each start: a restarted instance never mixes with the entries of its previous life, which
        // are taken over by XAUTOCLAIM like those of any dead instance
        this.consumer = consumerPrefix + "-" + UUID.randomUUID().toString().substring(0, 8);
        this.maxInFlight = maxInFlight;
        this.block = block;
        this.claimInterval = claimInterval;
        this.claimMinIdle = claimMinIdle;
        metrics.gauge("engine.stream.in.flight", inFlight);
    }

    void onStart(@Observes StartupEvent ev) {
        if (!enabled) {
            return;
        }
        createGroup().subscribe().with(v -> {
            LOG.infof("event=stream_consumer_started stream=%s group=%s consumer=%s", stream, group, consumer);
            read();
            claimTimer = vertx.setPeriodic(claimInterval.toMillis(), id -> claim());
        }, e -> LOG.errorf(e, "event=stream_group_failed stream=%s group=%s", stream, group));
    }

    void onStop(@Observes ShutdownEvent ev) {
        stopped = true;
        if (claimTimer >= 0) {
            vertx.cancelTimer(claimTimer);
        }
    }

    /** XGROUP CREATE ... $ MKSTREAM: new entries only for a new group; the group already exists after a restart. */
    private Uni<Void> createGroup() {
        return streams.xgroupCreate(stream, group, "$", new XGroupCreateArgs().mkstream())
                .onFailure(e -> String.valueOf(e.getMessage()).contains("BUSYGROUP"))
                .recoverWithNull();
    }

    private void read() {
        if (stopped) {
            return;
        }
        int room = maxInFlight - inFlight.get();
        if (room <= 0) {
            vertx.setTimer(FULL_DELAY_MS, id -> read());
            return;
        }
        streams.xreadgroup(group, consumer, stream, ">", new XReadGroupArgs().count(room).block(block))
                .subscribe().with(messages -> {
                    handleAll(messages);
                    read();
                }, e -> {
                    if (!stopped) {
                        LOG.errorf("event=stream_read_failed stream=%s reason=%s", stream, e.toString());
                        vertx.setTimer(RETRY_DELAY_MS, id -> read());
                    }
                });
    }

    /** Takes over the entries another consumer received and did not acknowledge within claim-min-idle. */
    private void claim() {
        if (stopped) {
            return;
        }
        streams.xautoclaim(stream, group, consumer, claimMinIdle, "0-0", maxInFlight)
                .subscribe().with(claimed -> {
                    List<StreamMessage<String, String, String>> messages = claimed.getMessages();
                    if (!messages.isEmpty()) {
                        LOG.warnf("event=stream_entries_claimed stream=%s count=%d", stream, messages.size());
                        metrics.counter("engine.stream.claimed").increment(messages.size());
                        handleAll(messages);
                    }
                }, e -> LOG.warnf("event=stream_claim_failed stream=%s reason=%s", stream, e.toString()));
    }

    private void handleAll(List<StreamMessage<String, String, String>> messages) {
        if (messages == null) {
            return;
        }
        for (StreamMessage<String, String, String> m : messages) {
            inFlight.incrementAndGet();
            stats.record();
            // Hibernate Reactive needs a safe duplicated Vert.x context, as for the pub/sub listener
            io.vertx.core.Context ctx = VertxContext.getOrCreateDuplicatedContext(vertx.getOrCreateContext().getDelegate());
            VertxContextSafetyToggle.setContextSafe(ctx, true);
            ctx.runOnContext(v -> handle(m));
        }
    }

    private void handle(StreamMessage<String, String, String> m) {
        String body = m.payload() == null ? null : m.payload().get(BODY);
        processor.process(m.id(), body)
                .flatMap(outcome -> streams.xack(stream, group, m.id()).replaceWith(outcome))
                .eventually(inFlight::decrementAndGet)
                .subscribe().with(
                        outcome -> metrics.counter("engine.requests", "transport", "streams",
                                "outcome", outcome.name().toLowerCase()).increment(),
                        // not acknowledged: it will be taken over (and the journal keeps it from running twice)
                        e -> LOG.errorf(e, "event=stream_request_failed entry=%s reason=%s", m.id(), e.toString()));
    }
}
