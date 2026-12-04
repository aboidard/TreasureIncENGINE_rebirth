package org.bogomips.treasureInc.engine.messaging;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.smallrye.mutiny.Uni;
import org.bogomips.treasureInc.engine.messaging.StreamRequestProcessor.Outcome;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class StreamRequestProcessorTest {

    private static final long NOW = 1_764_520_000_000L;
    private static final String ENTRY = NOW + "-0";

    private final ObjectMapper mapper = new ObjectMapper();
    private final List<String> dispatched = new ArrayList<>();
    private final List<String[]> published = new ArrayList<>();
    private final Map<String, String> journal = new HashMap<>();
    private final ReplyRouting routing = new ReplyRouting("message-log-res");

    private final StreamRequestProcessor.Journal fakeJournal = new StreamRequestProcessor.Journal() {
        public Uni<String> begin(String replyId) {
            String known = journal.putIfAbsent(replyId, PENDING);
            return Uni.createFrom().item(known);
        }

        public Uni<Void> complete(String replyId, String reply) {
            journal.put(replyId, reply);
            return Uni.createFrom().voidItem();
        }
    };

    private final StreamRequestProcessor processor = new StreamRequestProcessor(mapper,
            this::fakeDispatch,
            fakeJournal,
            (channel, json) -> {
                published.add(new String[]{channel, json});
                return Uni.createFrom().voidItem();
            },
            routing, Duration.ofSeconds(30), () -> NOW);

    /** Stands for the dispatcher: records the request and answers 200. */
    private Uni<RequestDispatcher.Reply> fakeDispatch(String body) {
        dispatched.add(body);
        try {
            JsonNode root = mapper.readTree(body);
            String replyId = root.get("replyId").asText();
            return Uni.createFrom().item(new RequestDispatcher.Reply(replyId,
                    "{\"replyId\":\"" + replyId + "\",\"payload\":{\"status\":200,\"n\":" + dispatched.size() + "}}",
                    root.path("replyTo").asText(null)));
        } catch (Exception e) {
            return Uni.createFrom().failure(e);
        }
    }

    private static String request(String replyId, String type, String extra) {
        return "{\"replyId\":\"" + replyId + "\"" + extra + ",\"payload\":{\"type\":\"" + type + "\",\"params\":{}}}";
    }

    private Outcome process(String entry, String body) {
        return processor.process(entry, body).await().indefinitely();
    }

    @Test
    void replaySafeRequestIsExecutedWithoutJournal() {
        assertEquals(Outcome.PROCESSED, process(ENTRY, request("r1", "getItems", "")));
        assertEquals(1, dispatched.size());
        assertTrue(journal.isEmpty());
        assertEquals("message-log-res", published.get(0)[0]);
    }

    @Test
    void dangerousRequestIsJournaledAndRunsOnce() throws Exception {
        String body = request("r2", "recruit", ",\"replyTo\":\"message-log-res.api-1\"");
        assertEquals(Outcome.PROCESSED, process(ENTRY, body));
        assertEquals("message-log-res.api-1", published.get(0)[0]);
        String reply = published.get(0)[1];
        assertEquals(reply, journal.get("r2"));

        // delivered again (crash before XACK): not executed, the same reply is published again
        assertEquals(Outcome.REPLAYED, process(ENTRY, body));
        assertEquals(1, dispatched.size());
        assertEquals(reply, published.get(1)[1]);
        assertEquals("message-log-res.api-1", published.get(1)[0]);
    }

    @Test
    void dangerousRequestLeftPendingIsNotExecutedAgain() throws Exception {
        journal.put("r3", StreamRequestProcessor.Journal.PENDING);
        assertEquals(Outcome.UNKNOWN, process(ENTRY, request("r3", "sendGift", "")));
        assertTrue(dispatched.isEmpty());
        JsonNode reply = mapper.readTree(published.get(0)[1]);
        assertEquals("r3", reply.get("replyId").asText());
        assertEquals(409, reply.at("/payload/status").asInt());
    }

    @Test
    void unknownTypesAreTreatedAsDangerous() {
        process(ENTRY, request("r4", "someNewType", ""));
        assertTrue(journal.containsKey("r4"));
    }

    @Test
    void expiredRequestIsNeverExecuted() {
        assertEquals(Outcome.EXPIRED, process(ENTRY, request("r5", "recruit", ",\"expiresAt\":" + (NOW - 1))));
        // without expiresAt: the time of the entry plus max-age
        assertEquals(Outcome.EXPIRED, process((NOW - 31_000) + "-0", request("r6", "getItems", "")));
        assertTrue(dispatched.isEmpty());
        assertTrue(published.isEmpty());
        assertTrue(journal.isEmpty());

        assertEquals(Outcome.PROCESSED, process(ENTRY, request("r7", "recruit", ",\"expiresAt\":" + (NOW + 5000))));
        assertEquals(Outcome.PROCESSED, process((NOW - 29_000) + "-0", request("r8", "getItems", "")));
    }

    @Test
    void malformedEntriesAreRejected() {
        assertEquals(Outcome.REJECTED, process(ENTRY, null));
        assertEquals(Outcome.REJECTED, process(ENTRY, "not json"));
        assertEquals(Outcome.REJECTED, process(ENTRY, "{\"payload\":{\"type\":\"getItems\"}}"));
        assertTrue(dispatched.isEmpty());
    }

    @Test
    void replyToOutsideTheReplyChannelsIsRefused() {
        assertEquals("message-log-res", routing.channelFor(null));
        assertEquals("message-log-res.api-1", routing.channelFor("message-log-res.api-1"));
        assertEquals("message-log-res", routing.channelFor("message-log"));
        assertEquals("message-log-res", routing.channelFor("message-log-res."));
        assertEquals("message-log-res", routing.channelFor("message-log-resX"));
        assertEquals("message-log-res", routing.channelFor("message-log-res." + "x".repeat(200)));
    }

    @Test
    void entryTimeIsReadFromTheId() {
        assertEquals(NOW, StreamRequestProcessor.entryTime(NOW + "-3"));
        assertEquals(0, StreamRequestProcessor.entryTime("bad"));
        assertEquals(0, StreamRequestProcessor.entryTime(null));
    }
}
