package org.bogomips.treasureInc.engine.character;

import com.fasterxml.jackson.databind.JsonNode;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Produces;
import org.bogomips.treasureInc.engine.character.CharacterService.CharacterView;
import org.bogomips.treasureInc.engine.character.SummonService.Exchange;
import org.bogomips.treasureInc.engine.character.SummonService.View;
import org.bogomips.treasureInc.engine.messaging.Protocol;
import org.bogomips.treasureInc.engine.messaging.RequestHandler;

import java.util.LinkedHashMap;
import java.util.Map;

/** The tokens and the guarantees of a player ({@code getSummons}), and an exchange ({@code exchangeCharacter}). */
@ApplicationScoped
class SummonEndpoints {

    private final SummonService summons;

    SummonEndpoints(SummonService summons) {
        this.summons = summons;
    }

    /**
     * params: {user, private_key}: {tokens, pity: {code of a portal: the draws made there since the last character of the
     * guaranteed rank or better, absent for none}, discounts: [the codes of the portals whose daily discount is still to use
     * today], characters: [{num, name, nameEn, namePt, rank, price, copies,
     * maxCopies, stars, starsAt, nextStarIn}] those to exchange, by number, convertedTokens: what the duplicates the player
     * had in excess brought, until conversionSeen; 0 when there is nothing to tell}.
     */
    @Produces
    RequestHandler getSummons() {
        return RequestHandler.of("getSummons", params -> {
            String publicKey = Protocol.publicKey(params);
            String privateKey = Protocol.text(params, "private_key");
            if (publicKey == null || privateKey == null) {
                return Uni.createFrom().item(Protocol.badRequest());
            }
            return summons.view(publicKey, privateKey).map(view -> view == null ? Protocol.unauthorized()
                    : Protocol.reply(200, "OK", toMap(view)));
        });
    }

    /** params: {user, private_key}: the player read what its old duplicates brought; getSummons does not tell it again. */
    @Produces
    RequestHandler conversionSeen() {
        return RequestHandler.of("conversionSeen", params -> {
            String publicKey = Protocol.publicKey(params);
            String privateKey = Protocol.text(params, "private_key");
            if (publicKey == null || privateKey == null) {
                return Uni.createFrom().item(Protocol.badRequest());
            }
            return summons.conversionSeen(publicKey, privateKey).map(done -> done ? Protocol.reply(200, "OK")
                    : Protocol.unauthorized());
        });
    }

    /**
     * params: {user, private_key, num, copies: how many the player sees it has}: {draw: like those of recruit, price,
     * tokens, summons: like getSummons, characters}. 402 when there are not enough tokens, 404 when the character is not
     * exchanged, 409 when the copies are not those, 410 when every tier of its duplicates is reached; these four with
     * {price, tokens, summons}, and nothing is taken.
     */
    @Produces
    RequestHandler exchangeCharacter() {
        return RequestHandler.of("exchangeCharacter", this::exchange);
    }

    private Uni<Object> exchange(JsonNode params) {
        String publicKey = Protocol.publicKey(params);
        String privateKey = Protocol.text(params, "private_key");
        Integer num = Protocol.integer(params, "num", 0);
        Integer copies = Protocol.integer(params, "copies", -1);
        if (publicKey == null || privateKey == null || num == null || num < 1 || copies == null || copies < 0) {
            return Uni.createFrom().item(Protocol.badRequest());
        }
        return summons.exchange(publicKey, privateKey, num, copies).map(SummonEndpoints::reply);
    }

    private static Object reply(Exchange exchange) {
        return switch (exchange.status()) {
            case UNAUTHORIZED -> Protocol.unauthorized();
            case NOT_FOUND -> Protocol.reply(404, "Not exchanged", state(exchange));
            case STALE -> Protocol.reply(409, "The copies changed", state(exchange));
            case COMPLETE -> Protocol.reply(410, "Every tier is reached", state(exchange));
            case NOT_ENOUGH_TOKENS -> Protocol.reply(402, "Not enough tokens", state(exchange));
            case OK -> {
                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("draw", RecruitEndpoints.draw(exchange.draw()));
                payload.putAll(state(exchange));
                payload.put("characters", exchange.characters().stream().map(CharacterView::toMap).toList());
                yield Protocol.reply(200, "OK", payload);
            }
        };
    }

    private static Map<String, Object> state(Exchange exchange) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("price", exchange.price());
        m.put("tokens", exchange.view().summons().tokens());
        m.put("summons", toMap(exchange.view()));
        return m;
    }

    private static Map<String, Object> toMap(View view) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("tokens", view.summons().tokens());
        m.put("pity", view.summons().pity());
        m.put("discounts", view.discounts());
        m.put("convertedTokens", view.summons().convertedTokens());
        m.put("characters", view.offers().stream().map(offer -> {
            Map<String, Object> c = new LinkedHashMap<>();
            c.put("num", offer.character().num());
            c.put("name", offer.character().name());
            c.put("nameEn", offer.character().nameEn());
            c.put("namePt", offer.character().namePt());
            c.put("rank", offer.character().rank().name());
            c.put("price", offer.price());
            c.put("copies", offer.copies());
            c.put("maxCopies", offer.maxCopies());
            c.putAll(offer.character().starsMap(Math.max(0, offer.copies() - 1)));
            return c;
        }).toList());
        return m;
    }
}
