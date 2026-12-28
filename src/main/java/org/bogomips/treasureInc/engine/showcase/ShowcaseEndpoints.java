package org.bogomips.treasureInc.engine.showcase;

import com.fasterxml.jackson.databind.JsonNode;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Produces;
import org.bogomips.treasureInc.engine.messaging.Protocol;
import org.bogomips.treasureInc.engine.messaging.RequestHandler;
import org.bogomips.treasureInc.engine.showcase.ShowcaseService.Result;

import java.util.Map;
import java.util.TreeMap;

/** Showcase request types: validates params, calls {@link ShowcaseService} and shapes the reply. */
@ApplicationScoped
class ShowcaseEndpoints {

    private final ShowcaseService showcases;

    ShowcaseEndpoints(ShowcaseService showcases) {
        this.showcases = showcases;
    }

    @Produces
    RequestHandler getShowcase() {
        return RequestHandler.of("getShowcase", params -> {
            String publicKey = Protocol.publicKey(params);
            String privateKey = Protocol.text(params, "private_key");
            return publicKey == null || privateKey == null ? Uni.createFrom().item(Protocol.badRequest())
                    : showcases.list(publicKey, privateKey).map(ShowcaseEndpoints::reply);
        });
    }

    @Produces
    RequestHandler exposeItem() {
        return RequestHandler.of("exposeItem", params -> {
            String publicKey = Protocol.publicKey(params);
            String privateKey = Protocol.text(params, "private_key");
            Integer place = required(params, "place");
            Integer item = required(params, "item");
            if (publicKey == null || privateKey == null || item == null || !ShowcaseService.isPlace(place)) {
                return Uni.createFrom().item(Protocol.badRequest());
            }
            return showcases.expose(publicKey, privateKey, place, item).map(ShowcaseEndpoints::reply);
        });
    }

    @Produces
    RequestHandler removeExposedItem() {
        return RequestHandler.of("removeExposedItem", params -> {
            String publicKey = Protocol.publicKey(params);
            String privateKey = Protocol.text(params, "private_key");
            Integer place = required(params, "place");
            if (publicKey == null || privateKey == null || !ShowcaseService.isPlace(place)) {
                return Uni.createFrom().item(Protocol.badRequest());
            }
            return showcases.remove(publicKey, privateKey, place).map(ShowcaseEndpoints::reply);
        });
    }

    private static Object reply(Result result) {
        return switch (result.status()) {
            case UNAUTHORIZED -> Protocol.unauthorized();
            case NOT_FOUND -> Protocol.reply(404, "Item not found");
            case NOT_SHOWABLE -> Protocol.reply(422, "Item cannot be shown");
            case OK -> {
                Map<String, Object> items = new TreeMap<>();
                result.items().forEach((place, item) -> items.put(String.valueOf(place), item.toMap()));
                yield Protocol.reply(200, "OK", Map.of("places", ShowcaseService.PLACES, "items", items));
            }
        };
    }

    /** Integer field that must be present; null when absent or not an integer. */
    private static Integer required(JsonNode params, String field) {
        return params == null || !params.hasNonNull(field) ? null : Protocol.integer(params, field, 0);
    }
}
