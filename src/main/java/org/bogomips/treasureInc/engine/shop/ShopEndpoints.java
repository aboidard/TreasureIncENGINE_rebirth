package org.bogomips.treasureInc.engine.shop;

import com.fasterxml.jackson.databind.JsonNode;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Produces;
import org.bogomips.treasureInc.engine.item.TreasureMaps;
import org.bogomips.treasureInc.engine.item.XpPotion;
import org.bogomips.treasureInc.engine.messaging.Protocol;
import org.bogomips.treasureInc.engine.messaging.RequestHandler;
import org.bogomips.treasureInc.engine.shop.ShopService.Purchase;
import org.bogomips.treasureInc.engine.shop.ShopService.View;
import org.bogomips.treasureInc.engine.user.UserService.Currency;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** The shop: what it sells today ({@code getShop}) and a purchase ({@code buyShopItem}). */
@ApplicationScoped
class ShopEndpoints {

    private final ShopService shop;

    ShopEndpoints(ShopService shop) {
        this.shop = shop;
    }

    /** The shelves of the shop of the player, its equipments of the day drawn on the first look of a day. */
    @Produces
    RequestHandler getShop() {
        return RequestHandler.of("getShop", params -> {
            String publicKey = Protocol.publicKey(params);
            String privateKey = Protocol.text(params, "private_key");
            if (publicKey == null || privateKey == null) {
                return Uni.createFrom().item(Protocol.badRequest());
            }
            return shop.view(publicKey, privateKey).map(view -> view == null ? Protocol.unauthorized()
                    : Protocol.reply(200, "OK", toMap(view)));
        });
    }

    /**
     * Buys from a shelf: "potion", "mystery" or "map" with a rarity, "daily" with the slot and the day of the shop the player
     * saw. 402 when the balance is too low, 404 when the shop does not sell it, 409 when that day is over, 410 when it
     * is sold out for today.
     */
    @Produces
    RequestHandler buyShopItem() {
        return RequestHandler.of("buyShopItem", this::buy);
    }

    private Uni<Object> buy(JsonNode params) {
        String publicKey = Protocol.publicKey(params);
        String privateKey = Protocol.text(params, "private_key");
        String shelf = Protocol.text(params, "shelf");
        String rarity = Protocol.text(params, "rarity");
        String day = Protocol.text(params, "day");
        Integer slot = Protocol.integer(params, "slot", -1);
        if (publicKey == null || privateKey == null || shelf == null) {
            return Uni.createFrom().item(Protocol.badRequest());
        }
        Uni<Purchase> purchase = switch (shelf) {
            case "potion" -> shop.buyPotion(publicKey, privateKey);
            case "mystery" -> rarity == null ? null : shop.buyMystery(publicKey, privateKey, rarity);
            case "map" -> rarity == null ? null : shop.buyMap(publicKey, privateKey, rarity);
            case "daily" -> day == null || slot == null || slot < 0 ? null
                    : shop.buyDaily(publicKey, privateKey, day, slot);
            default -> null;
        };
        return purchase == null ? Uni.createFrom().item(Protocol.badRequest()) : purchase.map(this::reply);
    }

    private Object reply(Purchase purchase) {
        return switch (purchase.status()) {
            case UNAUTHORIZED -> Protocol.unauthorized();
            case NOT_FOUND -> Protocol.reply(404, "Not sold here");
            case STALE -> Protocol.reply(409, "Shop renewed");
            case SOLD_OUT -> Protocol.reply(410, "Sold out");
            case NOT_ENOUGH_MONEY -> {
                Map<String, Object> payload = price(purchase.price(), purchase.currency());
                payload.put("balance", purchase.balance());
                yield Protocol.reply(402, "Not enough money", payload);
            }
            case OK -> {
                Map<String, Object> payload = price(purchase.price(), purchase.currency());
                payload.put("item", purchase.item().toMap());
                payload.put("money", purchase.view().money());
                payload.put("gems", purchase.view().gems());
                payload.put("shop", toMap(purchase.view()));
                yield Protocol.reply(200, "OK", payload);
            }
        };
    }

    private Map<String, Object> toMap(View view) {
        ShopConfig config = shop.config();
        List<Object> mystery = new ArrayList<>();
        List<Object> maps = new ArrayList<>();
        for (String rarity : ShopService.RARITIES) {
            Integer chest = config.mystery().prices().get(rarity);
            if (chest != null) {
                Map<String, Object> m = price(chest, config.mystery().currency());
                m.put("rarity", rarity);
                mystery.add(m);
            }
            Integer map = config.maps().prices().get(rarity);
            if (map != null) {
                Map<String, Object> m = price(map, config.maps().currency());
                m.put("rarity", rarity);
                m.put("graphics", TreasureMaps.graphics(rarity));
                m.put("left", Math.max(0, config.maps().maxPerDay() - view.state().mapsBought(rarity)));
                m.put("owned", view.ownedMaps().getOrDefault(rarity, 0));
                maps.add(m);
            }
        }
        List<Object> daily = new ArrayList<>();
        for (int slot = 0; slot < view.state().offers().size(); slot++) {
            ShopState.Offer offer = view.state().offers().get(slot);
            Map<String, Object> m = price(offer.price(), offer.currency());
            m.put("slot", slot);
            m.put("item", offer.item().toMap());
            m.put("sold", offer.sold());
            daily.add(m);
        }
        Map<String, Object> potion = price(config.potion().price(), config.potion().currency());
        potion.put("graphics", XpPotion.GRAPHICS);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("day", view.state().day());
        m.put("resetIn", view.resetIn());
        m.put("money", view.money());
        m.put("gems", view.gems());
        m.put("mystery", mystery);
        m.put("daily", daily);
        m.put("maps", maps);
        m.put("potions", List.of(potion));
        return m;
    }

    private static Map<String, Object> price(int price, Currency currency) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("price", price);
        m.put("currency", currency.name().toLowerCase(Locale.ROOT));
        return m;
    }
}
