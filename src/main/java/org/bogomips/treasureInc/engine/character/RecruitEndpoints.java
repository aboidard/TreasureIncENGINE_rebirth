package org.bogomips.treasureInc.engine.character;

import com.fasterxml.jackson.databind.JsonNode;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Produces;
import org.bogomips.treasureInc.engine.character.CharacterService.CharacterView;
import org.bogomips.treasureInc.engine.messaging.Protocol;
import org.bogomips.treasureInc.engine.messaging.RequestHandler;
import jakarta.inject.Inject;
import org.bogomips.treasureInc.engine.tutorial.Tutorial;
import org.bogomips.treasureInc.engine.tutorial.TutorialService;
import org.bogomips.treasureInc.engine.user.UserService;
import org.bogomips.treasureInc.engine.user.UserService.Currency;
import org.bogomips.treasureInc.engine.user.UserService.SpendResult;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

/** Recruitment request types: validates params, calls {@link RecruitService} and shapes the reply. */
@ApplicationScoped
class RecruitEndpoints {

    private final RecruitService recruits;
    private final PortalService portals;
    /** The users and the steps of the tutorial; null in the tests that make no summon of the tutorial. */
    @Inject
    UserService users;
    @Inject
    TutorialService tutorials;

    RecruitEndpoints(RecruitService recruits, PortalService portals) {
        this.recruits = recruits;
        this.portals = portals;
    }

    /**
     * The enabled portals, their price, their rates and their characters (see {@link Portal#toPlayerMap}): the same
     * for every user, so no credentials.
     */
    @Produces
    RequestHandler getPortals() {
        return RequestHandler.of("getPortals", params -> Uni.createFrom().item(Protocol.reply(200, "OK",
                Map.of("portals", portals.open().stream().map(p -> p.toPlayerMap(recruits.multi())).toList()))));
    }

    /**
     * Draws 1 or "multi" characters in an enabled portal, paid in its currency: {draws, currency, gems or money: the
     * balance afterwards, tokens: the balance of tokens afterwards, tokensEarned: what the
     * portal gives for them, duplicateTokens: what the duplicates in excess among them became, pity: the draws made in this portal
     * since the last character of the guaranteed rank or better, characters}; 402 {currency, gems or money} if the user cannot pay, 404 when the portal does
     * not exist or is disabled.
     * With discount (true; one draw only), it is the draw of the daily discount, paid at the discountCost of the portal; 409
     * when the portal has none or the player already had it today, and nothing is paid.
     */
    @Produces
    RequestHandler recruit() {
        return RequestHandler.of("recruit", this::recruit);
    }

    /**
     * params: {user, private_key, portal}: the summon of the tutorial (see {@link Tutorial}), one draw in an enabled
     * portal paid in gold, {@link Tutorial#recruitCost()}: what the trinkets of the chest of the tutorial sell for.
     * The reply is that of recruit; 409 when the player is past this step of its tutorial (or never had one).
     */
    @Produces
    RequestHandler tutorialRecruit() {
        return RequestHandler.of("tutorialRecruit", this::tutorialRecruit);
    }

    private Uni<Object> tutorialRecruit(JsonNode params) {
        String publicKey = Protocol.publicKey(params);
        String privateKey = Protocol.text(params, "private_key");
        String portalId = Protocol.text(params, "portal");
        if (publicKey == null || privateKey == null || portalId == null) {
            return Uni.createFrom().item(Protocol.badRequest());
        }
        Portal portal = portals.openPortal(portalId);
        if (portal == null) {
            return Uni.createFrom().item(Protocol.reply(404, "Portal not found"));
        }
        return users.authenticate(publicKey, privateKey).flatMap(user -> {
            if (user == null) {
                return Uni.createFrom().item(Protocol.unauthorized());
            }
            // the step moves first, so that the summon of the tutorial is only made once
            return tutorials.advance(user.id(), Tutorial.FAREWELL).flatMap(moved -> {
                if (!moved) {
                    return Uni.createFrom().item(Protocol.reply(409, "The tutorial is past its summon"));
                }
                Supplier<Uni<Boolean>> rewind = () -> tutorials.rewind(user.id(), Tutorial.FAREWELL,
                        Tutorial.SUMMON);
                Portal priced = portal.withPrice(Tutorial.recruitCost(), Currency.MONEY);
                AtomicBoolean paid = new AtomicBoolean();
                return recruits.recruit(publicKey, privateKey, priced, 1, () -> paid.set(true))
                        // once debited, the step stays: a second try would be paid a second time
                        .onFailure().call(() -> paid.get() ? Uni.createFrom().voidItem() : rewind.get())
                        .call(result -> result.status() == SpendResult.Status.OK ? Uni.createFrom().voidItem()
                                : rewind.get())
                        .map(this::recruitReply);
            });
        });
    }

    private Uni<Object> recruit(JsonNode params) {
        String publicKey = Protocol.publicKey(params);
        String privateKey = Protocol.text(params, "private_key");
        String portalId = Protocol.text(params, "portal");
        Integer count = Protocol.integer(params, "count", 1);
        if (publicKey == null || privateKey == null || portalId == null || count == null
                || !recruits.isValidCount(count)) {
            return Uni.createFrom().item(Protocol.badRequest());
        }
        JsonNode discount = params.path("discount");
        boolean discounted = discount.asBoolean(false);
        if (!(discount.isMissingNode() || discount.isNull() || discount.isBoolean()) || discounted && count != 1) {
            return Uni.createFrom().item(Protocol.badRequest());
        }
        Portal portal = portals.openPortal(portalId);
        if (portal == null) {
            return Uni.createFrom().item(Protocol.reply(404, "Portal not found"));
        }
        if (discounted) {
            return recruits.recruitDiscounted(publicKey, privateKey, portal).map(result -> result == null
                    ? Protocol.reply(409, "No discount left today") : recruitReply(result));
        }
        return recruits.recruit(publicKey, privateKey, portal, count).map(this::recruitReply);
    }

    private Object recruitReply(RecruitService.Result result) {
        return switch (result.status()) {
            case UNAUTHORIZED -> Protocol.unauthorized();
            case NOT_ENOUGH_MONEY -> Protocol.reply(402,
                    result.currency() == Currency.GEMS ? "Not enough gems" : "Not enough money", balance(result));
            case OK -> {
                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("draws", result.draws().stream().map(RecruitEndpoints::draw).toList());
                payload.putAll(balance(result));
                payload.put("tokens", result.tokens());
                payload.put("tokensEarned", result.tokensEarned());
                payload.put("duplicateTokens", result.duplicateTokens());
                payload.put("pity", result.pity());
                payload.put("characters", result.characters().stream().map(CharacterView::toMap).toList());
                yield Protocol.reply(200, "OK", payload);
            }
        };
    }

    /** {currency, gems: balance} or {currency, money: balance}. */
    private static Map<String, Object> balance(RecruitService.Result result) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("currency", Portal.currencyName(result.currency()));
        m.put(Portal.currencyName(result.currency()), result.balance());
        return m;
    }

    /**
     * A character drawn: {num, name, rank, sprite, stats, skills, tiers, isNew, copies, duplicates, tiersReached:
     * [{duplicates, statsPercent} or {duplicates, skill}] what this duplicate gave, empty most of the time,
     * statsPercent: the bonus of all its duplicates on its stats, guaranteed: the guarantee of the portal gave it,
     * stars, starsAt, nextStarIn (see {@link CharacterCatalog.Info#starsMap}), starGained: this draw lit the last of these
     * stars, duplicateTokens: what it became because every tier was reached, 0 when it is a copy like the others}.
     */
    static Map<String, Object> draw(RecruitService.Draw draw) {
        Map<String, Object> m = new LinkedHashMap<>(draw.character().toMap());
        m.put("isNew", draw.isNew());
        m.put("copies", draw.copies());
        m.put("duplicates", draw.duplicates());
        m.put("tiersReached", draw.tiersReached().stream().map(CharacterCatalog.Tier::toMap).toList());
        m.put("statsPercent", draw.character().statsPercent(draw.duplicates()));
        m.put("guaranteed", draw.guaranteed());
        m.putAll(draw.character().starsMap(draw.duplicates()));
        m.put("starGained", draw.starGained());
        m.put("duplicateTokens", draw.duplicateTokens());
        return m;
    }
}
