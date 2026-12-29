package org.bogomips.treasureInc.engine.messaging;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Any;
import jakarta.enterprise.inject.Instance;
import org.bogomips.treasureInc.engine.settings.Settings.Maintenance;
import org.bogomips.treasureInc.engine.settings.SettingsService;
import org.jboss.logging.Logger;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Transport-agnostic core: parses a request envelope, routes it to the {@link RequestHandler}
 * registered for its type and builds the reply envelope. New request types only need a new handler bean.
 * During a maintenance ({@link SettingsService#activeMaintenance}), the requests of the game are answered 503 without
 * reaching their handler; the administration requests ({@link RequestHandler#admin}) are still served.
 */
@ApplicationScoped
class RequestDispatcher {

    private static final Logger LOG = Logger.getLogger(RequestDispatcher.class);
    private static final Pattern SENSITIVE = Pattern.compile("(?i).*(private[_-]?key|key_?hash|password|secret|token).*");
    private static final int MAX_LOGGED_JSON_CHARS = 2000;

    /**
     * The envelope to publish back; replyId is kept apart for logging. replyTo is the reply channel the request
     * asked for (null when none): see {@link ReplyRouting}.
     */
    public record Reply(String replyId, String json, String replyTo) {
    }

    private final ObjectMapper mapper;
    private final Map<String, RequestHandler> handlers = new HashMap<>();
    private final SettingsService settings;

    RequestDispatcher(ObjectMapper mapper, @Any Instance<RequestHandler> handlerBeans, SettingsService settings) {
        this.mapper = mapper;
        this.settings = settings;
        handlerBeans.forEach(h -> handlers.put(h.type(), h));
    }

    /** Emits null (nothing to reply) when the message is malformed or has no replyId. */
    public Uni<Reply> dispatch(String message) {
        long start = System.nanoTime();
        JsonNode root;
        try {
            root = mapper.readTree(message);
        } catch (JsonProcessingException e) {
            // the location only: the message of the parser may quote a piece of the request (a private key)
            LOG.warnf("event=message_rejected reason=malformed_json bytes=%d error=%s line=%d column=%d",
                    message.length(), e.getClass().getSimpleName(),
                    e.getLocation() == null ? -1 : e.getLocation().getLineNr(),
                    e.getLocation() == null ? -1 : e.getLocation().getColumnNr());
            return Uni.createFrom().nullItem();
        }
        JsonNode replyId = root.get("replyId");
        if (replyId == null || replyId.isNull()) {
            LOG.warnf("event=message_rejected reason=missing_replyId bytes=%d keys=%s", message.length(),
                    root.properties().stream().map(Map.Entry::getKey).toList());
            return Uni.createFrom().nullItem();
        }
        String id = replyId.asText();
        String replyTo = root.path("replyTo").isTextual() ? root.get("replyTo").asText() : null;
        JsonNode payload = root.path("payload");
        String type = payload.path("type").asText(null);
        LOG.debugf("event=request_received replyId=%s type=%s bytes=%d params=%s", id, type, message.length(),
                loggable(payload.path("params")));

        RequestHandler handler = handlers.get(type);
        Maintenance maintenance = handler == null || handler.admin() ? null : settings.activeMaintenance();
        Uni<Object> result;
        if (handler == null) {
            LOG.warnf("event=request_unhandled replyId=%s type=%s knownTypes=%s", id, type, knownTypes());
            result = Uni.createFrom().item(error("unknown request type: " + type));
        } else if (maintenance != null) {
            LOG.debugf("event=request_refused_maintenance replyId=%s type=%s", id, type);
            result = Uni.createFrom().item(maintenanceReply(maintenance));
        } else {
            result = handler.handle(payload.path("params"))
                    .onFailure().recoverWithItem(t -> {
                        LOG.errorf(t, "event=handler_failed replyId=%s type=%s reason=%s", id, type, t.toString());
                        return error(t.getMessage());
                    });
        }
        return result.map(r -> {
            JsonNode body = mapper.valueToTree(r);
            JsonNode status = body.get("status");
            LOG.debugf("event=request_handled replyId=%s type=%s status=%s durationMs=%.2f reply=%s",
                    id, type, status == null ? "n/a" : status.asText(), (System.nanoTime() - start) / 1_000_000.0,
                    loggable(body));
            return new Reply(id, envelope(replyId, body), replyTo);
        });
    }

    Set<String> knownTypes() {
        return Set.copyOf(handlers.keySet());
    }

    /**
     * 503 Service Unavailable, the reason of the maintenance as message, and {"maintenance": {...}, "retryAfter"} as
     * payload (retryAfter: seconds until the planned end, null when none is planned).
     */
    private Object maintenanceReply(Maintenance m) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("maintenance", m.toMap(settings.now()));
        payload.put("retryAfter", m.secondsLeft(settings.now()));
        return Protocol.reply(503, m.reason() == null ? "Maintenance" : m.reason(), payload);
    }

    private static Map<String, Object> error(String message) {
        return Map.of("error", String.valueOf(message));
    }

    private String envelope(JsonNode replyId, JsonNode payload) {
        ObjectNode out = mapper.createObjectNode();
        out.set("replyId", replyId);
        out.set("payload", payload);
        return out.toString();
    }

    // Log lines are "event=... key=value ..." (human readable, parsable by Kibana kv/grok).

    /** JSON for a log line: sensitive fields masked, truncated past {@link #MAX_LOGGED_JSON_CHARS}. */
    static String loggable(JsonNode node) {
        String s = String.valueOf(mask(node));
        return s.length() > MAX_LOGGED_JSON_CHARS ? s.substring(0, MAX_LOGGED_JSON_CHARS) + "...(truncated)" : s;
    }

    static JsonNode mask(JsonNode node) {
        if (node == null) {
            return null;
        }
        if (node.isObject()) {
            ObjectNode copy = JsonNodeFactory.instance.objectNode();
            Iterator<Map.Entry<String, JsonNode>> it = node.fields();
            while (it.hasNext()) {
                Map.Entry<String, JsonNode> e = it.next();
                JsonNode value = e.getValue();
                copy.set(e.getKey(), SENSITIVE.matcher(e.getKey()).matches()
                        ? JsonNodeFactory.instance.textNode("***")
                        // the bytes of a picture (base64)
                        : "data".equals(e.getKey()) && value.isTextual()
                        ? JsonNodeFactory.instance.textNode("(" + value.asText().length() + " characters)")
                        : mask(value));
            }
            return copy;
        }
        if (node.isArray()) {
            ArrayNode copy = JsonNodeFactory.instance.arrayNode();
            node.forEach(n -> copy.add(mask(n)));
            return copy;
        }
        return node;
    }
}
