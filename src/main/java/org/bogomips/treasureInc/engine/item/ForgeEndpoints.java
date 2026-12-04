package org.bogomips.treasureInc.engine.item;

import com.fasterxml.jackson.databind.JsonNode;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Produces;
import org.bogomips.treasureInc.engine.messaging.Protocol;
import org.bogomips.treasureInc.engine.messaging.RequestHandler;

import java.util.LinkedHashMap;
import java.util.Map;

/** The forge: what it costs ({@code getForgeCosts}) and the forging of an item ({@code forgeItem}). */
@ApplicationScoped
class ForgeEndpoints {

    private final ItemService items;
    private final ForgeCosts costs;

    ForgeEndpoints(ItemService items, ForgeCosts costs) {
        this.items = items;
        this.costs = costs;
    }

    /**
     * The cost of each rarity and the sprites of the items the forge accepts: the same for every user, so no
     * credentials.
     */
    @Produces
    RequestHandler getForgeCosts() {
        return RequestHandler.of("getForgeCosts", params -> Uni.createFrom().item(
                Protocol.reply(200, "OK", Map.of("costs", costs.byRarity(), "sprites", Equipment.forgeableSprites()))));
    }

    /**
     * Makes an ordinary item of the inventory an equipment: 409 if it is one already, 422 if its icon shows no
     * equipment, 402 if the user has not enough gold.
     */
    @Produces
    RequestHandler forgeItem() {
        return RequestHandler.of("forgeItem", this::forge);
    }

    private Uni<Object> forge(JsonNode params) {
        String publicKey = Protocol.publicKey(params);
        String privateKey = Protocol.text(params, "private_key");
        JsonNode item = params == null ? null : params.get("item");
        if (publicKey == null || privateKey == null || item == null || !item.isIntegralNumber()
                || !item.canConvertToInt()) {
            return Uni.createFrom().item(Protocol.badRequest());
        }
        return items.forge(publicKey, privateKey, item.intValue(), costs).map(result -> switch (result.status()) {
            case UNAUTHORIZED -> Protocol.unauthorized();
            case NOT_FOUND -> Protocol.reply(404, "Item not found");
            case ALREADY_EQUIPABLE -> Protocol.reply(409, "Item already equipable");
            case NOT_FORGEABLE -> Protocol.reply(422, "Item cannot be forged");
            case NOT_ENOUGH_MONEY -> {
                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("money", result.money());
                payload.put("cost", result.cost());
                yield Protocol.reply(402, "Not enough money", payload);
            }
            case OK -> {
                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("item", result.item().toMap());
                payload.put("money", result.money());
                payload.put("cost", result.cost());
                yield Protocol.reply(200, "OK", payload);
            }
        });
    }
}
