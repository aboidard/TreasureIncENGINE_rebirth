package org.bogomips.treasureInc.engine.material;

import com.fasterxml.jackson.databind.JsonNode;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Produces;
import org.bogomips.treasureInc.engine.messaging.Protocol;
import org.bogomips.treasureInc.engine.messaging.RequestHandler;

import java.util.LinkedHashMap;
import java.util.Map;

/** The forge making ingots and cloth: {@code refineMaterial}. */
@ApplicationScoped
class RefineEndpoints {

    private final Refinery refinery;

    RefineEndpoints(Refinery refinery) {
        this.refinery = refinery;
    }

    /**
     * Makes {@code count} ingots of an ore or cloth of a plant ({@code material}, "ore_3", "plant_9"...), from ten times
     * as many units. 422 when the material is none of those, 402 when the player does not own enough of it (with what
     * it owns), 200 with all its materials otherwise.
     */
    @Produces
    RequestHandler refineMaterial() {
        return RequestHandler.of("refineMaterial", params -> {
            String publicKey = Protocol.publicKey(params);
            String privateKey = Protocol.text(params, "private_key");
            String material = Protocol.text(params, "material");
            Integer count = Protocol.integer(params, "count", 1);
            if (publicKey == null || privateKey == null || material == null || count == null || count < 1) {
                return Uni.createFrom().item(Protocol.badRequest());
            }
            return refinery.refine(publicKey, privateKey, material, count).map(result -> switch (result.status()) {
                case UNAUTHORIZED -> Protocol.unauthorized();
                case NOT_REFINABLE -> Protocol.reply(422, "Material cannot be refined");
                case NOT_ENOUGH -> Protocol.reply(402, "Not enough material",
                        Map.of("materials", result.materials().toMap(), "needed", count * Materials.REFINING));
                case OK -> {
                    Map<String, Object> payload = new LinkedHashMap<>();
                    payload.put("made", result.made());
                    payload.put("count", result.count());
                    payload.put("materials", result.materials().toMap());
                    yield Protocol.reply(200, "OK", payload);
                }
            });
        });
    }
}
