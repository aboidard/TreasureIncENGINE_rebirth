package org.bogomips.treasureInc.engine.character;

import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Produces;
import org.bogomips.treasureInc.engine.character.CharacterCatalog.Info;
import org.bogomips.treasureInc.engine.character.CharacterCatalog.Rank;
import org.bogomips.treasureInc.engine.messaging.Protocol;
import org.bogomips.treasureInc.engine.messaging.RequestHandler;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Administration request types of the portals, sent by Maestro straight on the Redis request channel. The portals of
 * the game (getPortals, recruit) are served by {@link RecruitEndpoints}.
 */
@ApplicationScoped
class PortalEndpoints {

    private final PortalService portals;
    private final RecruitService recruits;

    PortalEndpoints(PortalService portals, RecruitService recruits) {
        this.portals = portals;
        this.recruits = recruits;
    }

    /**
     * Every portal, enabled or not, read again from the database, and what the administration needs to edit them:
     * {portals: [Portal#toMap], characters: [every character of the game: {num, name, rank, stats, skills}],
     * rankRates: [{rank, percent}] the usual chance of each rank, multi}.
     */
    @Produces
    RequestHandler listPortals() {
        return RequestHandler.admin("listPortals", params -> portals.reload().map(list -> {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("portals", list.stream().map(Portal::toMap).toList());
            payload.put("characters", CharacterCatalog.all().stream().map(Info::toMap).toList());
            payload.put("rankRates", rankRates());
            payload.put("multi", recruits.multi());
            return Protocol.reply(200, "OK", payload);
        }));
    }

    /**
     * params: a portal (see {@link Portal#parse}): creates it, or replaces the one of its code, which
     * keeps the guarantee, the tokens, the discount and the dates left out. 400 if wrong.
     */
    @Produces
    RequestHandler savePortal() {
        return RequestHandler.admin("savePortal", params -> {
            String code = Protocol.text(params, "code");
            // read again from the database: what is left out keeps its value, and another instance may have changed it
            return portals.reload().flatMap(list -> {
                Portal portal;
                try {
                    portal = Portal.parse(params, list.stream().filter(p -> p.code().equals(code)).findFirst().orElse(null));
                } catch (IllegalArgumentException e) {
                    return Uni.createFrom().item(Protocol.reply(400, "Bad Request: " + e.getMessage()));
                }
                return portals.save(portal).map(saved -> Protocol.reply(200, "OK", saved.toMap()));
            });
        });
    }

    /** params: {code}: deletes the portal; 404 when there is none. The characters already drawn stay. */
    @Produces
    RequestHandler deletePortal() {
        return RequestHandler.admin("deletePortal", params -> {
            String code = Protocol.text(params, "code");
            if (code == null) {
                return Uni.createFrom().item(Protocol.reply(400, "Bad Request: code is required"));
            }
            return portals.delete(code).map(deleted -> deleted
                    ? Protocol.reply(200, "OK", Map.of("code", code))
                    : Protocol.reply(404, "Portal not found"));
        });
    }

    /** From the strongest rank to the weakest. */
    private static List<Map<String, Object>> rankRates() {
        List<Map<String, Object>> rates = new ArrayList<>();
        for (int i = Rank.values().length - 1; i >= 0; i--) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("rank", Rank.values()[i].name());
            m.put("percent", Rank.values()[i].percent());
            rates.add(m);
        }
        return rates;
    }
}
