package org.bogomips.treasureInc.engine.stamp;

import com.fasterxml.jackson.databind.JsonNode;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Produces;
import org.bogomips.treasureInc.engine.item.ItemInfo;
import org.bogomips.treasureInc.engine.item.TreasureMaps;
import org.bogomips.treasureInc.engine.item.XpPotion;
import org.bogomips.treasureInc.engine.messaging.Protocol;
import org.bogomips.treasureInc.engine.messaging.RequestHandler;
import org.bogomips.treasureInc.engine.stamp.StampConfig.Lot;
import org.bogomips.treasureInc.engine.stamp.StampService.Given;
import org.bogomips.treasureInc.engine.stamp.StampService.View;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** The daily reward: the path of stamps ({@code getStamps}) and the stamp of the day ({@code claimStamp}). */
@ApplicationScoped
class StampEndpoints {

    private final StampService stamps;

    StampEndpoints(StampService stamps) {
        this.stamps = stamps;
    }

    /** The path of the player today: see {@link #toMap(View)}. */
    @Produces
    RequestHandler getStamps() {
        return RequestHandler.of("getStamps", params -> {
            String publicKey = Protocol.publicKey(params);
            String privateKey = Protocol.text(params, "private_key");
            if (publicKey == null || privateKey == null) {
                return Uni.createFrom().item(Protocol.badRequest());
            }
            return stamps.view(publicKey, privateKey).map(view -> view == null ? Protocol.unauthorized()
                    : Protocol.reply(200, "OK", toMap(view)));
        });
    }

    /**
     * Takes the "stamp" (1 to 7) of the "map" the player sees. 409 with the path of today, as getStamps gives it, when
     * it is not the next one or when the stamp of the day is already taken: nothing is given then.
     */
    @Produces
    RequestHandler claimStamp() {
        return RequestHandler.of("claimStamp", this::claim);
    }

    private Uni<Object> claim(JsonNode params) {
        String publicKey = Protocol.publicKey(params);
        String privateKey = Protocol.text(params, "private_key");
        Integer map = Protocol.integer(params, "map", -1);
        Integer stamp = Protocol.integer(params, "stamp", -1);
        if (publicKey == null || privateKey == null || map == null || map < 0 || stamp == null || stamp < 1
                || stamp > StampState.PATH) {
            return Uni.createFrom().item(Protocol.badRequest());
        }
        return stamps.stamp(publicKey, privateKey, map, stamp).map(result -> switch (result.status()) {
            case UNAUTHORIZED -> Protocol.unauthorized();
            case STALE -> Protocol.reply(409, "The path has changed", toMap(result.view()));
            case ALREADY_STAMPED -> Protocol.reply(409, "Already stamped today", toMap(result.view()));
            case OK -> {
                Given given = result.given();
                Map<String, Object> reward = new LinkedHashMap<>();
                reward.put("money", given.money());
                reward.put("gems", given.gems());
                reward.put("materials", given.ore());
                reward.put("items", given.items().stream().map(ItemInfo::toMap).toList());
                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("stamp", stamp);
                payload.put("reward", reward);
                payload.put("money", given.moneyAfter());
                payload.put("gems", given.gemsAfter());
                payload.put("materials", given.materialsAfter().toMap());
                payload.putAll(toMap(result.view()));
                yield Protocol.reply(200, "OK", payload);
            }
        });
    }

    /**
     * {"map", "location", "stamps", "available", "resetIn", "won", "lots": [{"kind", "amount", "rarity", "graphics"}],
     * "wheel": [the same with "chance"]}. There is a lot for each stamp, the last one of kind "wheel"; won is the index
     * of the part won, null but on a finished path; the graphics are null for what has no sprite of its own.
     */
    private Map<String, Object> toMap(View view) {
        List<Object> lots = new ArrayList<>();
        stamps.config().lots().forEach(lot -> lots.add(toMap(lot)));
        lots.add(lot("wheel", 1, null, null));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("map", view.map());
        m.put("location", view.location());
        m.put("stamps", view.stamps());
        m.put("available", view.available());
        m.put("resetIn", view.resetIn());
        m.put("won", view.won());
        m.put("lots", lots);
        m.put("wheel", stamps.config().wheel().stream().map(part -> {
            Map<String, Object> p = toMap(part);
            p.put("chance", part.chance());
            return p;
        }).toList());
        return m;
    }

    private static Map<String, Object> toMap(Lot lot) {
        String kind = lot.kind().name().toLowerCase(Locale.ROOT);
        return switch (lot.kind()) {
            case MONEY, GEMS, ORE -> lot(kind, lot.amount(), null, null);
            case XP_POTION -> lot(kind, lot.amount(), XpPotion.RARITY, XpPotion.GRAPHICS);
            case TREASURE_MAP -> lot(kind, lot.amount(), lot.rarity().orElseThrow(),
                    TreasureMaps.graphics(lot.rarity().orElseThrow()));
            case EQUIPMENT -> lot(kind, lot.amount(), lot.rarity().orElseThrow(), null);
        };
    }

    private static Map<String, Object> lot(String kind, int amount, String rarity, Integer graphics) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("kind", kind);
        m.put("amount", amount);
        m.put("rarity", rarity);
        m.put("graphics", graphics);
        return m;
    }
}
