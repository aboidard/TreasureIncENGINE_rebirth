package org.bogomips.treasureInc.engine.messaging;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.smallrye.mutiny.Uni;
import org.jboss.logging.Logger;

import java.time.Duration;
import java.util.Set;
import java.util.function.Function;
import java.util.function.LongSupplier;

/**
 * Handles one entry of the request stream, whatever the delivery (first read, or taken over from a dead instance),
 * and tells the consumer what happened; the consumer acknowledges the entry in every case. See docs/redis-streams.md.
 * <ul>
 *     <li>an expired request (its producer stopped waiting) is never executed;</li>
 *     <li>a request whose type is not {@link #REPLAY_SAFE} goes through the {@link Journal}, keyed by replyId: it is
 *     executed at most once, and its reply is published again if it is delivered again;</li>
 *     <li>the reply is published on the channel the request asked for ({@link ReplyRouting}).</li>
 * </ul>
 */
class StreamRequestProcessor {

    private static final Logger LOG = Logger.getLogger(StreamRequestProcessor.class);

    /**
     * The request types that may run again without harm: reads, and writes whose result does not depend on how many
     * times they run. Any other type, including a new one, is journaled.
     */
    static final Set<String> REPLAY_SAFE = Set.of(
            "healthcheck", "login", "getItems", "getPrivateItems", "getCharacters", "getPortals", "getQuests",
            "getGifts", "getEvents", "getSettings", "listEvents",
            "equipItem", "unequipItem", "setMaintenance", "setMinClientVersion", "saveEvent", "deleteEvent", "forceSync");

    /** What became of an entry. */
    enum Outcome {
        /** Executed and answered. */
        PROCESSED,
        /** Already executed: the reply kept in the journal was published again. */
        REPLAYED,
        /** Another execution started and never finished: not executed again, answered 409. */
        UNKNOWN,
        /** Its producer stopped waiting: dropped without being executed. */
        EXPIRED,
        /** Not a request (malformed, no replyId): dropped. */
        REJECTED
    }

    /** The idempotency journal: one key per replyId of a request that is not replay safe. */
    interface Journal {
        /** Value of a request being executed. */
        String PENDING = "pending";

        /**
         * Marks the request as being executed if nothing is known about it yet, and emits null; otherwise emits
         * what is known: {@link #PENDING}, or the reply envelope once it is done.
         */
        Uni<String> begin(String replyId);

        /** Keeps the reply envelope of a request that was executed. */
        Uni<Void> complete(String replyId, String reply);
    }

    /** Publishes a reply envelope. */
    interface Replies {
        Uni<Void> publish(String channel, String json);
    }

    private final ObjectMapper mapper;
    private final Function<String, Uni<RequestDispatcher.Reply>> dispatch;
    private final Journal journal;
    private final Replies replies;
    private final ReplyRouting routing;
    private final Duration maxAge;
    private final LongSupplier clock;

    StreamRequestProcessor(ObjectMapper mapper, Function<String, Uni<RequestDispatcher.Reply>> dispatch,
                           Journal journal, Replies replies, ReplyRouting routing, Duration maxAge, LongSupplier clock) {
        this.mapper = mapper;
        this.dispatch = dispatch;
        this.journal = journal;
        this.replies = replies;
        this.routing = routing;
        this.maxAge = maxAge;
        this.clock = clock;
    }

    /** {@code entryId}: the id of the stream entry ({@code <epoch ms>-<seq>}), {@code body}: the request envelope. */
    Uni<Outcome> process(String entryId, String body) {
        JsonNode root = parse(body);
        if (root == null || !root.path("replyId").isTextual()) {
            LOG.warnf("event=stream_request_rejected entry=%s bytes=%d", entryId, body == null ? 0 : body.length());
            return Uni.createFrom().item(Outcome.REJECTED);
        }
        String replyId = root.get("replyId").asText();
        String type = root.path("payload").path("type").asText(null);
        String replyTo = root.path("replyTo").isTextual() ? root.get("replyTo").asText() : null;
        long now = clock.getAsLong();
        long deadline = root.path("expiresAt").canConvertToLong() && root.path("expiresAt").isNumber()
                ? root.get("expiresAt").asLong()
                : entryTime(entryId) + maxAge.toMillis();
        if (now > deadline) {
            LOG.infof("event=stream_request_expired entry=%s replyId=%s type=%s lateMs=%d", entryId, replyId, type,
                    now - deadline);
            return Uni.createFrom().item(Outcome.EXPIRED);
        }
        if (REPLAY_SAFE.contains(type)) {
            return execute(body, replyTo, null);
        }
        return journal.begin(replyId).flatMap(known -> {
            if (known == null) {
                return execute(body, replyTo, replyId);
            }
            if (!Journal.PENDING.equals(known)) {
                LOG.infof("event=stream_request_replayed entry=%s replyId=%s type=%s", entryId, replyId, type);
                return replies.publish(routing.channelFor(replyTo), known).replaceWith(Outcome.REPLAYED);
            }
            LOG.warnf("event=stream_request_outcome_unknown entry=%s replyId=%s type=%s", entryId, replyId, type);
            return replies.publish(routing.channelFor(replyTo), unknownOutcome(root.get("replyId")))
                    .replaceWith(Outcome.UNKNOWN);
        });
    }

    /** Runs the request, keeps its reply in the journal when {@code journaledId} is set, then publishes it. */
    private Uni<Outcome> execute(String body, String replyTo, String journaledId) {
        return dispatch.apply(body).flatMap(reply -> {
            if (reply == null) {
                return Uni.createFrom().item(Outcome.REJECTED);
            }
            Uni<Void> kept = journaledId == null
                    ? Uni.createFrom().voidItem()
                    : journal.complete(journaledId, reply.json());
            return kept.flatMap(v -> replies.publish(routing.channelFor(replyTo), reply.json()))
                    .replaceWith(Outcome.PROCESSED);
        });
    }

    private JsonNode parse(String body) {
        try {
            return body == null ? null : mapper.readTree(body);
        } catch (JsonProcessingException e) {
            return null;
        }
    }

    private String unknownOutcome(JsonNode replyId) {
        ObjectNode out = mapper.createObjectNode();
        out.set("replyId", replyId);
        out.set("payload", mapper.valueToTree(Protocol.reply(409, "request outcome unknown")));
        return out.toString();
    }

    /** The time part of a stream entry id, 0 when it cannot be read (the request then counts as expired). */
    static long entryTime(String entryId) {
        if (entryId == null) {
            return 0;
        }
        int dash = entryId.indexOf('-');
        try {
            return Long.parseLong(dash < 0 ? entryId : entryId.substring(0, dash));
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
