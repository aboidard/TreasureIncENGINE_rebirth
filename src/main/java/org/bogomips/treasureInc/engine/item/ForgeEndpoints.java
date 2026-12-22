package org.bogomips.treasureInc.engine.item;

import com.fasterxml.jackson.databind.JsonNode;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Inject;
import org.bogomips.treasureInc.engine.material.MaterialStore;
import org.bogomips.treasureInc.engine.material.Materials;
import org.bogomips.treasureInc.engine.user.UserInfo;
import org.bogomips.treasureInc.engine.messaging.Protocol;
import org.bogomips.treasureInc.engine.messaging.RequestHandler;

import java.util.LinkedHashMap;
import java.util.Map;

/** The forge: what it costs ({@code getForgeCosts}) and the forging of an item ({@code forgeItem}). */
@ApplicationScoped
class ForgeEndpoints {

    private final ItemService items;
    private final ForgeCosts costs;
    private final ForgeRecipes recipes;
    private final ItemService.Ingredients ingredients;

    @Inject
    ForgeEndpoints(ItemService items, ForgeCosts costs, ForgeRecipes recipes, MaterialStore materials) {
        this.items = items;
        this.costs = costs;
        this.recipes = recipes;
        this.ingredients = new ItemService.Ingredients() {
            @Override
            public Map<String, Integer> recipe(ItemInfo item) {
                return recipes.of(item);
            }

            @Override
            public Uni<Map<String, Integer>> missing(UserInfo user, Map<String, Integer> recipe) {
                return materials.getLocked(user.publicKey(), user.id()).map(owned -> owned.missing(recipe));
            }

            @Override
            public Uni<Void> take(UserInfo user, Map<String, Integer> recipe) {
                return materials.exchangeLocked(user.publicKey(), user.id(), recipe, Map.of()).replaceWithVoid();
            }
        };
    }

    /** Without materials: the forge asks for gold only. */
    ForgeEndpoints(ItemService items, ForgeCosts costs) {
        this.items = items;
        this.costs = costs;
        this.recipes = null;
        this.ingredients = ItemService.Ingredients.NONE;
    }

    /**
     * The cost of each rarity, the sprites of the items the forge accepts, the kind of equipment each one shows
     * ("kinds", by sprite) and the materials each kind asks for by rarity ("recipes"): the same for every user, so no
     * credentials.
     */
    @Produces
    RequestHandler getForgeCosts() {
        return RequestHandler.of("getForgeCosts", params -> {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("costs", costs.byRarity());
            payload.put("sprites", Equipment.forgeableSprites());
            if (recipes != null) {
                payload.put("kinds", ForgeRecipes.kindsBySprite());
                payload.put("recipes", recipes.byKind());
                payload.put("refining", Materials.REFINING);
            }
            return Uni.createFrom().item(Protocol.reply(200, "OK", payload));
        });
    }

    /**
     * Makes an ordinary item of the inventory an equipment: 409 if it is one already, 422 if its icon shows no
     * equipment, 402 if the user has not enough gold, 412 if it lacks ingots or cloth (the payload has what is
     * missing). The gold and the materials of its recipe are taken together.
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
        return items.forge(publicKey, privateKey, item.intValue(), costs, ingredients).map(result -> switch (result.status()) {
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
            case MISSING_MATERIALS -> {
                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("missing", result.materials());
                yield Protocol.reply(412, "Missing materials", payload);
            }
            case OK -> {
                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("item", result.item().toMap());
                payload.put("money", result.money());
                payload.put("cost", result.cost());
                payload.put("materials", result.materials());
                yield Protocol.reply(200, "OK", payload);
            }
        });
    }
}
