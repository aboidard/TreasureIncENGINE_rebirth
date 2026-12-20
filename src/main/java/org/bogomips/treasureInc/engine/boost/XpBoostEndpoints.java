package org.bogomips.treasureInc.engine.boost;

import com.fasterxml.jackson.databind.JsonNode;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Produces;
import org.bogomips.treasureInc.engine.messaging.Protocol;
import org.bogomips.treasureInc.engine.messaging.RequestHandler;

import java.util.LinkedHashMap;
import java.util.Map;

/** Using an item of the inventory: validates params, calls {@link XpBoostService} and shapes the reply. */
@ApplicationScoped
class XpBoostEndpoints {

    private final XpBoostService boosts;

    XpBoostEndpoints(XpBoostService boosts) {
        this.boosts = boosts;
    }

    /**
     * {"user", "private_key", "item": id}: uses a potion of experience of the inventory. 404 when the inventory has
     * no such item (an equipped one is not in it), 422 when the item cannot be used. The reply holds the id of the
     * item used up ("item") and the bonus afterwards ("xpBoost", see {@link XpBoostService#toMap}).
     */
    @Produces
    RequestHandler useItem() {
        return RequestHandler.of("useItem", this::use);
    }

    private Uni<Object> use(JsonNode params) {
        String publicKey = Protocol.publicKey(params);
        String privateKey = Protocol.text(params, "private_key");
        Integer itemId = Protocol.integer(params, "item", -1);
        if (publicKey == null || privateKey == null || itemId == null || itemId < 0) {
            return Uni.createFrom().item(Protocol.badRequest());
        }
        return boosts.use(publicKey, privateKey, itemId).map(result -> switch (result.status()) {
            case UNAUTHORIZED -> Protocol.unauthorized();
            case NOT_FOUND -> Protocol.reply(404, "Item not found");
            case NOT_USABLE -> Protocol.reply(422, "Item cannot be used");
            case OK -> {
                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("item", result.item().id());
                payload.put("xpBoost", boosts.toMap(result.boost()));
                yield Protocol.reply(200, "OK", payload);
            }
        });
    }
}
