package org.bogomips.treasureInc.engine.mine;

import com.fasterxml.jackson.databind.JsonNode;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Produces;
import org.bogomips.treasureInc.engine.messaging.Protocol;
import org.bogomips.treasureInc.engine.messaging.RequestHandler;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The mine (the match 3): a game starts ({@code startMine}), then is brought back ({@code finishMine}). */
@ApplicationScoped
class MineEndpoints {

    private final MineService mine;

    MineEndpoints(MineService mine) {
        this.mine = mine;
    }

    /** 404 when the player does not have the character, 409 when it is on an expedition. */
    @Produces
    RequestHandler startMine() {
        return RequestHandler.of("startMine", params -> {
            String publicKey = Protocol.publicKey(params);
            String privateKey = Protocol.text(params, "private_key");
            Integer character = Protocol.integer(params, "character", 0);
            if (publicKey == null || privateKey == null || character == null || character < 1) {
                return Uni.createFrom().item(Protocol.badRequest());
            }
            return mine.start(publicKey, privateKey, character).map(start -> switch (start.status()) {
                case UNAUTHORIZED -> Protocol.unauthorized();
                case NOT_FOUND -> Protocol.reply(404, "Unknown character");
                case BUSY -> Protocol.reply(409, "This character is already on an expedition");
                case OK -> {
                    Map<String, Object> payload = new LinkedHashMap<>();
                    payload.put("mine", start.game().id());
                    payload.put("character", start.game().character());
                    payload.put("depths", mine.depths());
                    payload.put("cargo", mine.cargo());
                    yield Protocol.reply(200, "OK", payload);
                }
            });
        });
    }

    /** 404 when the game is not the last one of the player: another one replaced it, or it is too old. */
    @Produces
    RequestHandler finishMine() {
        return RequestHandler.of("finishMine", params -> {
            String publicKey = Protocol.publicKey(params);
            String privateKey = Protocol.text(params, "private_key");
            String game = Protocol.text(params, "mine");
            Integer plants = count(params, "plants");
            Integer ore = count(params, "ore");
            Integer monsters = count(params, "monsters");
            Integer chests = count(params, "chests");
            List<Integer> chestDepths = counts(params, "chestDepths");
            if (publicKey == null || privateKey == null || game == null || plants == null || ore == null
                    || monsters == null || chests == null || chestDepths == null) {
                return Uni.createFrom().item(Protocol.badRequest());
            }
            return mine.finish(publicKey, privateKey, game, new MineService.Found(plants, ore, monsters, chests,
                            chestDepths))
                    .map(finish -> switch (finish.status()) {
                        case UNAUTHORIZED -> Protocol.unauthorized();
                        case NOT_FOUND, BUSY -> Protocol.reply(404, "Unknown game");
                        case OK -> Protocol.reply(200, "OK", finish.outcome());
                    });
        });
    }

    /** A count of things found, 0 when absent; null when it is not a positive integer. */
    private static Integer count(JsonNode params, String field) {
        Integer count = Protocol.integer(params, field, 0);
        return count == null || count < 0 ? null : count;
    }

    /** A list of counts, empty when absent; null when it is not a list of positive integers. */
    private static List<Integer> counts(JsonNode params, String field) {
        JsonNode list = params.get(field);
        if (list == null || list.isNull()) {
            return List.of();
        }
        if (!list.isArray()) {
            return null;
        }
        List<Integer> counts = new ArrayList<>();
        for (JsonNode n : list) {
            if (!n.isIntegralNumber() || !n.canConvertToInt() || n.intValue() < 0) {
                return null;
            }
            counts.add(n.intValue());
        }
        return counts;
    }
}
