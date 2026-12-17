package org.bogomips.treasureInc.engine.expedition;

import com.fasterxml.jackson.databind.JsonNode;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Inject;
import org.bogomips.treasureInc.engine.tutorial.Tutorial;
import org.bogomips.treasureInc.engine.tutorial.TutorialService;
import org.bogomips.treasureInc.engine.character.CharacterService;
import org.bogomips.treasureInc.engine.item.ItemInfo;
import org.bogomips.treasureInc.engine.messaging.Protocol;
import org.bogomips.treasureInc.engine.messaging.RequestHandler;
import org.bogomips.treasureInc.engine.story.StoryMap;
import org.bogomips.treasureInc.engine.user.UserService.SpendResult;

import org.bogomips.treasureInc.engine.events.EventService;
import org.bogomips.treasureInc.engine.events.GameEvent;
import org.bogomips.treasureInc.engine.user.UserService;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/** Expedition request types: validates params, calls the services and shapes the reply. */
@ApplicationScoped
class ExpeditionEndpoints {

    private final ExpeditionService expeditions;
    private final ExpeditionRules rules;
    private final CharacterService characters;
    private final EventService events;
    private final UserService users;
    /** The steps of the tutorial; null in the tests that send no expedition of the tutorial. */
    @Inject
    TutorialService tutorials;

    ExpeditionEndpoints(ExpeditionService expeditions, ExpeditionRules rules, CharacterService characters,
                        EventService events, UserService users) {
        this.expeditions = expeditions;
        this.rules = rules;
        this.characters = characters;
        this.events = events;
        this.users = users;
    }

    /**
     * The events open now, for a player: {"events": [{code, name, description, image, level, floors, kind, partySize,
     * boss, rewards: {gems, money, items, minRarity}, maxPerDay, runsToday, remainingToday, end}]}. The raids are only
     * listed when the params say {"raids": true}: an older client would send a single character there.
     */
    @Produces
    RequestHandler getEvents() {
        return RequestHandler.of("getEvents", this::events);
    }

    /**
     * params: {user, private_key, event, character}: sends the character to an open event, for free; the reply is
     * that of startExpedition. 404 when the event is not open, 429 when the player already went there as many times
     * today as the event allows.
     */
    @Produces
    RequestHandler startEventExpedition() {
        return RequestHandler.of("startEventExpedition", this::startEvent);
    }

    /**
     * params: {user, private_key, event, characters: [numbers]}: sends a party to an open raid, for free. Its
     * characters, all different and as many as the event asks for, fight its boss at once; the reply tells how
     * ("raid": {boss, party: [{character, maxHp, hpEnd}], win, duration, bossHp, events}, see RaidCombat), and when
     * the party is back ("readyAt", "fastestAt", "timing": {introMs, endMs}). 400 when the party is not right or the
     * event is not a raid, 404 when it is not open, 404 too for a character the user does not have, 409 when one of
     * them is on an expedition, 429 when the player already went there as many times today as the event allows.
     */
    @Produces
    RequestHandler startRaid() {
        return RequestHandler.of("startRaid", this::raid);
    }

    /**
     * Reveals the rarity of a case, for the cost of the configuration: a "cost" sent by an older client is ignored.
     * The reply tells what was paid ("cost").
     */
    @Produces
    RequestHandler digCase() {
        return RequestHandler.of("digCase", this::dig);
    }

    /**
     * Pays for an expedition, whose cost depends on its location and difficulty: 402 if the balance is too low.
     * The reply tells what happens to the character on the way ("run"), and "xp" what it will earn in the end.
     */
    @Produces
    RequestHandler startExpedition() {
        return RequestHandler.of("startExpedition", this::start);
    }

    /**
     * Opens the chest of an expedition: the number of items was set when it was sent. The reply also says what
     * the expedition brought to its character ("xp"), null when nobody led it, and how many of its floors the
     * character finished ("floorsCompleted" out of "floors"). 409 when the expedition is not back yet.
     */
    @Produces
    RequestHandler generateItemsForUser() {
        return RequestHandler.of("generateItemsForUser", this::open);
    }

    /**
     * params: {user, private_key}: sends the expedition of the tutorial (see {@link Tutorial}), for free; the reply is
     * that of startExpedition, "location" telling where it goes. 409 when the player is past this step of its
     * tutorial (or never had one) or when Kentucky Johanes is already on an expedition.
     */
    @Produces
    RequestHandler startTutorialExpedition() {
        return RequestHandler.of("startTutorialExpedition", this::startTutorial);
    }

    private Uni<Object> startTutorial(JsonNode params) {
        String publicKey = Protocol.publicKey(params);
        String privateKey = Protocol.text(params, "private_key");
        if (publicKey == null || privateKey == null) {
            return Uni.createFrom().item(Protocol.badRequest());
        }
        return users.authenticate(publicKey, privateKey).flatMap(user -> {
            if (user == null) {
                return Uni.createFrom().item(Protocol.unauthorized());
            }
            // the step moves first, so that the expedition is only sent once
            return tutorials.advance(user.id(), Tutorial.CHEST).flatMap(moved -> {
                if (!moved) {
                    return Uni.createFrom().item(Protocol.reply(409, "The tutorial is past its expedition"));
                }
                Supplier<Uni<Boolean>> rewind = () -> tutorials.rewind(user.id(), Tutorial.CHEST,
                        Tutorial.EXPEDITION);
                return expeditions.startTutorial(publicKey, privateKey)
                        .onFailure().call(rewind::get)
                        .call(result -> result.expedition() == null ? rewind.get() : Uni.createFrom().voidItem())
                        .map(this::startReply);
            });
        });
    }

    private Uni<Object> dig(JsonNode params) {
        String publicKey = Protocol.publicKey(params);
        String privateKey = Protocol.text(params, "private_key");
        String location = rules.locationKey(Protocol.text(params, "location"));
        Integer caseId = required(params, "case_id");
        if (publicKey == null || privateKey == null || location == null || caseId == null
                || !rules.isValidCase(caseId)) {
            return Uni.createFrom().item(Protocol.badRequest());
        }
        return expeditions.dig(publicKey, privateKey, location, caseId).map(result -> switch (result.status()) {
            case UNAUTHORIZED -> Protocol.unauthorized();
            case NOT_ENOUGH_MONEY -> notEnoughMoney(result.money());
            case OK -> {
                if (result.noCharacter()) {
                    yield Protocol.reply(409, "No character available");
                }
                if (result.refusal() != null) {
                    yield refused(result.refusal(), result.money());
                }
                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("rarity", result.rarity());
                payload.put("money", result.money());
                payload.put("cost", rules.digCost());
                yield Protocol.reply(200, "OK", payload);
            }
        });
    }

    private Uni<Object> start(JsonNode params) {
        String publicKey = Protocol.publicKey(params);
        String privateKey = Protocol.text(params, "private_key");
        String location = rules.locationKey(Protocol.text(params, "location"));
        Integer difficulty = required(params, "difficulty");
        boolean hasCase = params != null && params.hasNonNull("case_id");
        Integer caseId = hasCase ? required(params, "case_id") : null;
        Integer character = required(params, "character");
        boolean hasMap = params != null && params.hasNonNull("treasure_map");
        Integer treasureMap = hasMap ? required(params, "treasure_map") : null;
        if (publicKey == null || privateKey == null || location == null || difficulty == null || character == null
                || !rules.isValidDifficulty(difficulty) || !characters.isValid(character)
                || (hasCase && (caseId == null || !rules.isValidCase(caseId)))
                || (hasMap && treasureMap == null)) {
            return Uni.createFrom().item(Protocol.badRequest());
        }
        return expeditions.start(publicKey, privateKey, location, difficulty, caseId, character, treasureMap)
                .map(this::startReply);
    }

    /**
     * params: {user, private_key, location}: the map of the story of the region of the location (see
     * {@link org.bogomips.treasureInc.engine.story.StoryMap}): {region, columns, rows, village, cases: [{case,
     * revealed, completed, passes, lootPercent, exploring, rarity}], unlocked, unlockAfter, unlockProgress,
     * unlockCompleted}: a region is locked until unlockProgress, the cases completed in the region unlockAfter, reaches
     * unlockCompleted. cases: one per case in the order of their numbers
     * ({@code row * columns + column}). A case under the fog only tells {case, revealed: false}; rarity is that of
     * the case dug at this location since the last expedition sent there (null: not dug).
     */
    @Produces
    RequestHandler getMap() {
        return RequestHandler.of("getMap", this::map);
    }

    private Uni<Object> map(JsonNode params) {
        String publicKey = Protocol.publicKey(params);
        String privateKey = Protocol.text(params, "private_key");
        String location = rules.locationKey(Protocol.text(params, "location"));
        if (publicKey == null || privateKey == null || location == null) {
            return Uni.createFrom().item(Protocol.badRequest());
        }
        return expeditions.map(publicKey, privateKey, location).map(view -> {
            if (view == null) {
                return Protocol.unauthorized();
            }
            StoryMap.Layout layout = view.layout();
            List<Map<String, Object>> cases = new ArrayList<>();
            for (int id = 0; id < layout.size(); id++) {
                Map<String, Object> c = new LinkedHashMap<>();
                c.put("case", id);
                boolean revealed = view.state().isRevealed(id);
                c.put("revealed", revealed);
                if (revealed) {
                    int passes = view.state().passes(id);
                    c.put("completed", passes > 0);
                    c.put("passes", passes);
                    c.put("lootPercent", expeditions.lootPercent(passes));
                    c.put("exploring", view.exploring().contains(id));
                    c.put("rarity", view.dug().get(id));
                }
                cases.add(c);
            }
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("region", layout.region());
            payload.put("columns", layout.columns());
            payload.put("rows", layout.rows());
            payload.put("village", layout.village());
            payload.put("unlocked", view.unlocked());
            payload.put("unlockAfter", view.unlockAfter());
            payload.put("unlockProgress", view.unlockProgress());
            payload.put("unlockCompleted", view.unlockCompleted());
            payload.put("cases", cases);
            return Protocol.reply(200, "OK", payload);
        });
    }

    /** The reply to what the story mode refused (see ExpeditionService.Refusal). */
    private static Object refused(ExpeditionService.Refusal refusal, int money) {
        return switch (refusal) {
            case CASE_REQUIRED -> Protocol.reply(400, "Bad Request: an expedition of the story needs a case",
                    Map.of("reason", "case_required", "money", money));
            case CASE_HIDDEN -> Protocol.reply(403, "The case is not revealed yet",
                    Map.of("reason", "case_hidden", "money", money));
            case CASE_BUSY -> Protocol.reply(409, "An expedition is exploring the case",
                    Map.of("reason", "case_busy", "money", money));
            case MAP_NOT_FOUND -> Protocol.reply(404, "Treasure map not found",
                    Map.of("reason", "map_not_found", "money", money));
            case LOCATION_CLOSED -> Protocol.reply(403, "The location is not available yet",
                    Map.of("reason", "location_closed", "money", money));
        };
    }

    private Uni<Object> events(JsonNode params) {
        String publicKey = Protocol.publicKey(params);
        String privateKey = Protocol.text(params, "private_key");
        if (publicKey == null || privateKey == null) {
            return Uni.createFrom().item(Protocol.badRequest());
        }
        boolean raids = params.path("raids").asBoolean(false);
        List<GameEvent> open = events.open().stream().filter(e -> raids || !e.raid()).toList();
        return users.openSession(publicKey, privateKey).flatMap(user -> user == null
                ? Uni.createFrom().item(Protocol.unauthorized())
                : events.runsToday(publicKey, open).map(runs -> Protocol.reply(200, "OK", Map.of("events",
                        open.stream().map(e -> e.toPlayerMap(runs.getOrDefault(e.code(), 0))).toList()))));
    }

    private Uni<Object> startEvent(JsonNode params) {
        String publicKey = Protocol.publicKey(params);
        String privateKey = Protocol.text(params, "private_key");
        String code = Protocol.text(params, "event");
        Integer character = required(params, "character");
        if (publicKey == null || privateKey == null || code == null || character == null
                || !characters.isValid(character)) {
            return Uni.createFrom().item(Protocol.badRequest());
        }
        GameEvent event = events.openEvent(code);
        if (event == null) {
            return Uni.createFrom().item(Protocol.reply(404, "Event not found or closed"));
        }
        if (event.raid()) {
            return Uni.createFrom().item(Protocol.reply(400, "Bad Request: this event is a raid, send a party"));
        }
        return expeditions.startEvent(publicKey, privateKey, event, character).map(this::startReply);
    }

    private Uni<Object> raid(JsonNode params) {
        String publicKey = Protocol.publicKey(params);
        String privateKey = Protocol.text(params, "private_key");
        String code = Protocol.text(params, "event");
        List<Integer> party = numbers(params == null ? null : params.get("characters"));
        if (publicKey == null || privateKey == null || code == null || party == null
                || party.stream().anyMatch(num -> !characters.isValid(num))) {
            return Uni.createFrom().item(Protocol.badRequest());
        }
        GameEvent event = events.openEvent(code);
        if (event == null) {
            return Uni.createFrom().item(Protocol.reply(404, "Event not found or closed"));
        }
        if (!event.raid()) {
            return Uni.createFrom().item(Protocol.reply(400, "Bad Request: this event is not a raid"));
        }
        if (!ExpeditionService.isParty(party, event.partySize())) {
            return Uni.createFrom().item(Protocol.reply(400, "Bad Request: the raid asks for " + event.partySize()
                    + " different characters", Map.of("partySize", event.partySize())));
        }
        return expeditions.startRaid(publicKey, privateKey, event, party).map(raid -> {
            if (raid.result().expedition() == null) {
                return startReply(raid.result());
            }
            ExpeditionService.Expedition expedition = raid.result().expedition();
            Map<String, Object> fight = new LinkedHashMap<>();
            fight.put("boss", raid.boss().toMap());
            List<Map<String, Object>> heroes = new ArrayList<>();
            for (int i = 0; i < party.size(); i++) {
                Map<String, Object> hero = new LinkedHashMap<>();
                hero.put("character", party.get(i));
                hero.putAll(raid.fight().party().get(i).toMap());
                heroes.add(hero);
            }
            fight.put("party", heroes);
            Map<String, Object> played = raid.fight().toMap();
            played.remove("party");
            fight.putAll(played);
            // the best rarity of the chest, null when it is empty: all the client knows of it before it is opened
            fight.put("chest", raid.chest());

            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("expeditionId", expedition.id());
            payload.put("characters", expedition.party());
            payload.put("money", raid.result().money());
            payload.put("itemCount", expedition.loot() == null ? 0 : expedition.loot().size());
            payload.put("xp", expedition.xp());
            payload.put("raid", fight);
            payload.put("floors", expedition.difficulty());
            payload.put("readyAt", expedition.readyAt());
            payload.put("fastestAt", expedition.fastestAt());
            payload.put("location", expedition.location());
            payload.put("timing", Map.of("introMs", ExpeditionTiming.RAID_INTRO_MS,
                    "endMs", raid.fight().win() ? ExpeditionTiming.RAID_END_MS : rules.timing().deathMs()));
            return Protocol.reply(200, "OK", payload);
        });
    }

    /** A JSON array of whole numbers; null when it is not one. */
    private static List<Integer> numbers(JsonNode array) {
        if (array == null || !array.isArray()) {
            return null;
        }
        List<Integer> numbers = new ArrayList<>();
        for (JsonNode n : array) {
            if (!n.isIntegralNumber() || !n.canConvertToInt()) {
                return null;
            }
            numbers.add(n.asInt());
        }
        return numbers;
    }

    /**
     * Besides what the expedition brings, the reply tells how long it takes: "readyAt", when it comes back by itself,
     * "fastestAt", the earliest its chest can be opened (ISO-8601), and "timing", how the client makes the
     * character walk: {walkMs, maxBoost} (see {@link ExpeditionConfig.Timing}).
     */
    private Object startReply(ExpeditionService.StartResult result) {
        {
            if (result.status() == SpendResult.Status.UNAUTHORIZED) {
                return Protocol.unauthorized();
            }
            if (result.status() == SpendResult.Status.NOT_ENOUGH_MONEY) {
                return notEnoughMoney(result.money());
            }
            if (result.characterBusy()) {
                return Protocol.reply(409, "The character is on an expedition");
            }
            if (result.unknownCharacter()) {
                return Protocol.reply(404, "Character not found");
            }
            if (result.limitReached()) {
                return Protocol.reply(429, "Already done today", Map.of("money", result.money()));
            }
            if (result.refusal() != null) {
                return refused(result.refusal(), result.money());
            }
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("expeditionId", result.expedition().id());
            payload.put("character", result.expedition().character());
            payload.put("money", result.money());
            payload.put("itemCount", result.expedition().itemCount());
            payload.put("xp", result.expedition().xp());
            payload.put("run", result.run().toMap());
            payload.put("floors", result.expedition().difficulty());
            payload.put("readyAt", result.expedition().readyAt());
            payload.put("fastestAt", result.expedition().fastestAt());
            payload.put("location", result.expedition().location());
            // the story mode: the case explored, and the treasure map that went with it (null: none)
            payload.put("region", result.expedition().region());
            payload.put("case", result.expedition().caseId());
            payload.put("treasureMap", result.expedition().treasureMap());
            ExpeditionConfig.Timing timing = rules.timing();
            payload.put("timing", Map.of("walkMs", timing.walkMs(), "maxBoost", timing.maxBoost()));
            return Protocol.reply(200, "OK", payload);
        }
    }

    private Uni<Object> open(JsonNode params) {
        String publicKey = Protocol.publicKey(params);
        String privateKey = Protocol.text(params, "private_key");
        String expeditionId = Protocol.text(params, "expedition_id");
        if (publicKey == null || privateKey == null || expeditionId == null) {
            return Uni.createFrom().item(Protocol.badRequest());
        }
        return expeditions.open(publicKey, privateKey, expeditionId).map(result -> switch (result.status()) {
            case UNAUTHORIZED -> Protocol.unauthorized();
            case NOT_FOUND -> Protocol.reply(404, "Expedition not found");
            // the API only passes the message on: it tells when to come back
            case NOT_BACK -> Protocol.reply(409, "The expedition is not back yet: " + result.expedition().readyAt(),
                    Map.of("readyAt", result.expedition().readyAt(), "fastestAt", result.expedition().fastestAt()));
            case OK -> {
                Map<String, Object> payload = new LinkedHashMap<>();
                // an item a bonus brought tells which: "scout", "character" or "treasure_map"
                List<Map<String, Object>> found = new ArrayList<>();
                for (int i = 0; i < result.items().size(); i++) {
                    Map<String, Object> item = result.items().get(i).toMap();
                    String origin = result.expedition().origin(i);
                    if (origin != null) {
                        item.put("origin", origin);
                    }
                    found.add(item);
                }
                payload.put("items", found);
                payload.put("xp", result.xp() == null ? null : result.xp().toMap());
                // the story mode: what the expedition did to the map (null outside it)
                payload.put("map", result.explored() == null ? null : result.explored().toMap());
                // a raid: what each character of its party earned
                if (result.expedition().raid()) {
                    payload.put("xps", result.xps().stream().map(CharacterService.XpGain::toMap).toList());
                    payload.put("characters", result.expedition().party());
                }
                payload.put("floors", result.expedition().difficulty());
                payload.put("floorsCompleted", result.expedition().completed());
                // what an event's chest gives besides the items, and the balances afterwards
                payload.put("gems", result.gems());
                payload.put("money", result.money());
                payload.put("balance", result.balance() == null ? null
                        : Map.of("money", result.balance().money(), "gems", result.balance().gems()));
                yield Protocol.reply(200, "OK", payload);
            }
        });
    }

    /** Integer field that must be present; null when absent or not an integer. */
    private static Integer required(JsonNode params, String field) {
        return params == null || !params.hasNonNull(field) ? null : Protocol.integer(params, field, 0);
    }

    private static Object notEnoughMoney(int money) {
        return Protocol.reply(402, "Not enough money", Map.of("money", money));
    }
}
