package org.bogomips.treasureInc.engine.arena;

import com.fasterxml.jackson.databind.JsonNode;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Produces;
import org.bogomips.treasureInc.engine.arena.ArenaMatchmaker.Opponent;
import org.bogomips.treasureInc.engine.arena.ArenaService.Attack;
import org.bogomips.treasureInc.engine.arena.ArenaService.Choice;
import org.bogomips.treasureInc.engine.arena.ArenaService.Journal;
import org.bogomips.treasureInc.engine.arena.ArenaService.Ranking;
import org.bogomips.treasureInc.engine.arena.ArenaService.Result;
import org.bogomips.treasureInc.engine.arena.ArenaService.Status;
import org.bogomips.treasureInc.engine.arena.ArenaService.Training;
import org.bogomips.treasureInc.engine.arena.ArenaService.View;
import org.bogomips.treasureInc.engine.arena.ArenaStore.Draw;
import org.bogomips.treasureInc.engine.arena.ArenaStore.Place;
import org.bogomips.treasureInc.engine.arena.ArenaTeam.Level;
import org.bogomips.treasureInc.engine.combat.ArenaCombat;
import org.bogomips.treasureInc.engine.item.ItemInfo;
import org.bogomips.treasureInc.engine.messaging.Protocol;
import org.bogomips.treasureInc.engine.messaging.RequestHandler;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * The arena. Of another player, the client only receives its nickname, its characters (number, name, level), their places
 * and their skills: never its public key nor its id in the database. The power of a team, its own included, is in no
 * reply: {@link Level} is all that is said of it.
 */
@ApplicationScoped
class ArenaEndpoints {

    private final ArenaService arena;

    ArenaEndpoints(ArenaService arena) {
        this.arena = arena;
    }

    /** The team, the points, the chests and the opponents of the player; {"open": false} when the arena is closed. */
    @Produces
    RequestHandler getArena() {
        return RequestHandler.of("getArena", params -> with(params, (publicKey, privateKey) -> arena.open()
                ? reply(arena.view(publicKey, privateKey), this::toMap)
                : Uni.createFrom().item(Protocol.reply(200, "OK", Map.of("open", false)))));
    }

    /**
     * Enrols a team for the week: "heroes" is five times {"num", "skills": [ids]}, the two in front first. 400 when the
     * team is not valid, 409 when that of the week cannot change any more. Answers like getArena.
     */
    @Produces
    RequestHandler enrolArenaTeam() {
        return RequestHandler.of("enrolArenaTeam", params -> {
            List<Choice> heroes = heroes(params);
            return heroes == null ? badRequest() : with(params, (publicKey, privateKey) ->
                    reply(arena.enrol(publicKey, privateKey, heroes), this::toMap));
        });
    }

    /** An opponent, by its "token", with its skills. 409 when it is not proposed any more. */
    @Produces
    RequestHandler getArenaOpponent() {
        return RequestHandler.of("getArenaOpponent", params -> {
            String token = Protocol.text(params, "token");
            return token == null ? badRequest() : with(params, (publicKey, privateKey) ->
                    reply(arena.opponent(publicKey, privateKey, token), opponent -> {
                        Map<String, Object> m = toMap(token, opponent);
                        m.put("heroes", opponent.team().toMapWithSkills());
                        return m;
                    }));
        });
    }

    /**
     * Attacks the opponent of this "token". 409 when it is not proposed any more, 410 when no attack is left today. The
     * same token again gives the same fight, counted once.
     */
    @Produces
    RequestHandler attackArena() {
        return RequestHandler.of("attackArena", params -> {
            String token = Protocol.text(params, "token");
            return token == null ? badRequest() : with(params, (publicKey, privateKey) ->
                    reply(arena.attack(publicKey, privateKey, token), this::toMap));
        });
    }

    /** Tries a team ("heroes", as for enrolArenaTeam) on dummies of this "level". 429 when done too often. */
    @Produces
    RequestHandler trainArena() {
        return RequestHandler.of("trainArena", params -> {
            List<Choice> heroes = heroes(params);
            Level level = Level.of(Protocol.text(params, "level"));
            return heroes == null || level == null ? badRequest() : with(params, (publicKey, privateKey) ->
                    reply(arena.train(publicKey, privateKey, heroes, level), ArenaEndpoints::toMap));
        });
    }

    /** Opens a chest of the week: "chest" is 0 for the first one. 404 when it is not won, or already opened. */
    @Produces
    RequestHandler openArenaChest() {
        return RequestHandler.of("openArenaChest", params -> {
            Integer chest = Protocol.integer(params, "chest", -1);
            return chest == null || chest < 0 ? badRequest() : with(params, (publicKey, privateKey) ->
                    reply(arena.openChest(publicKey, privateKey, chest), opened -> {
                        Map<String, Object> m = new LinkedHashMap<>();
                        m.put("items", opened.items().stream().map(ItemInfo::toMap).toList());
                        m.put("chests", chests(opened.score()));
                        return m;
                    }));
        });
    }

    /** The attacks the player suffered, the latest first. */
    @Produces
    RequestHandler getArenaJournal() {
        return RequestHandler.of("getArenaJournal", params -> with(params, (publicKey, privateKey) ->
                reply(arena.journal(publicKey, privateKey), ArenaEndpoints::toMap)));
    }

    /** The first players of the week, the place of the player and what Monday brings. */
    @Produces
    RequestHandler getArenaRanking() {
        return RequestHandler.of("getArenaRanking", params -> with(params, (publicKey, privateKey) ->
                reply(arena.ranking(publicKey, privateKey), this::toMap)));
    }

    // ---- requests

    private static Uni<Object> with(JsonNode params, BiFunction<String, String, Uni<Object>> action) {
        String publicKey = Protocol.publicKey(params);
        String privateKey = Protocol.text(params, "private_key");
        return publicKey == null || privateKey == null ? badRequest() : action.apply(publicKey, privateKey);
    }

    private static Uni<Object> badRequest() {
        return Uni.createFrom().item(Protocol.badRequest());
    }

    /** Null when it is not a list of {"num", "skills"}; the service checks the rest. */
    private static List<Choice> heroes(JsonNode params) {
        JsonNode list = params == null ? null : params.get("heroes");
        if (list == null || !list.isArray() || list.size() != ArenaCombat.TEAM) {
            return null;
        }
        List<Choice> heroes = new ArrayList<>();
        for (JsonNode node : list) {
            Integer num = Protocol.integer(node, "num", -1);
            JsonNode ids = node.get("skills");
            if (num == null || num < 1 || (ids != null && !ids.isArray())) {
                return null;
            }
            List<String> skills = new ArrayList<>();
            if (ids != null) {
                ids.forEach(id -> skills.add(id.asText()));
            }
            heroes.add(new Choice(num, skills));
        }
        return heroes;
    }

    // ---- replies

    private static <T> Uni<Object> reply(Uni<Result<T>> result, Function<T, Object> payload) {
        return result.map(r -> r.status() == Status.OK ? Protocol.reply(200, "OK", payload.apply(r.value()))
                : switch (r.status()) {
            case UNAUTHORIZED -> Protocol.unauthorized();
            case CLOSED -> Protocol.reply(403, "The arena is closed");
            case INVALID_TEAM -> Protocol.reply(400, "Invalid team");
            case LOCKED -> Protocol.reply(409, "The team is enrolled until Monday");
            case STALE -> Protocol.reply(409, "This opponent is gone");
            case NONE_LEFT -> Protocol.reply(410, "No attack left today");
            case NOT_FOUND -> Protocol.reply(404, "Nothing to open");
            case TOO_MANY -> Protocol.reply(429, "Too many trainings");
            case OK -> throw new IllegalStateException();
        });
    }

    private Object toMap(View view) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("open", true);
        m.put("weekEndsIn", view.weekEndsIn());
        m.put("dayEndsIn", view.dayEndsIn());
        m.put("team", view.team() == null ? null : view.team().toOwnMap());
        m.put("locked", view.locked());
        m.put("attacksLeft", view.attacksLeft());
        m.put("attacksPerDay", arena.config().attacksPerDay());
        putScore(m, view.score(), view.place());
        m.put("unseen", view.unseen());
        Draw draw = view.draw();
        m.put("opponents", draw == null ? List.of() : draw.opponents().stream()
                .map(o -> toMap(ArenaService.token(draw, o), o)).toList());
        return m;
    }

    /** The points, the chests and the place of the player. */
    private void putScore(Map<String, Object> m, ArenaScore score, Place place) {
        m.put("points", score.points());
        m.put("chests", chests(score));
        m.put("rank", place.rank());
        m.put("ranked", place.ranked());
        // how many more attacks it takes to be ranked
        m.put("attacksToRank", Math.max(0, arena.config().ranking().minAttacks() - score.attacks()));
    }

    /** [{"points", "rarity", "state": "locked", "ready" or "opened"}] */
    private List<Map<String, Object>> chests(ArenaScore score) {
        List<Map<String, Object>> chests = new ArrayList<>();
        List<ArenaConfig.Chest> all = arena.config().chests();
        for (int i = 0; i < all.size(); i++) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("points", all.get(i).points());
            m.put("rarity", all.get(i).rarity());
            m.put("state", score.opened(i) ? "opened" : score.points() >= all.get(i).points() ? "ready" : "locked");
            chests.add(m);
        }
        return chests;
    }

    /** "marius" for a team that is not of a player: it has no nickname. */
    private Map<String, Object> toMap(String token, Opponent opponent) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("token", token);
        m.put("level", opponent.level().id());
        m.put("points", arena.config().levels().get(opponent.level().id()).points());
        m.put("nickname", opponent.nickname());
        m.put("marius", opponent.userId() == null);
        m.put("heroes", opponent.team().toMap());
        return m;
    }

    private Object toMap(Attack attack) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("level", attack.fight().level().id());
        m.put("won", attack.fight().points());
        m.put("attacksLeft", attack.attacksLeft());
        putScore(m, attack.score(), attack.place());
        m.put("rankBefore", attack.rankBefore());
        m.put("fight", fight(attack.fight().attackers(), attack.fight().defenders(), attack.result()));
        return m;
    }

    private static Object toMap(Training training) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("level", training.level().id());
        m.put("fight", fight(training.team(), training.dummies(), training.result()));
        return m;
    }

    /** What the client plays: the two teams with their life at the start and at the end, and the events. */
    private static Map<String, Object> fight(ArenaTeam attackers, ArenaTeam defenders, ArenaCombat.Result result) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("win", result.win());
        m.put("duration", result.duration());
        m.put("timeUp", result.timeUp());
        m.put("attackers", side(attackers, result.attackers()));
        m.put("defenders", side(defenders, result.defenders()));
        m.put("events", result.events().stream().map(ArenaCombat.Event::toMap).toList());
        return m;
    }

    private static List<Map<String, Object>> side(ArenaTeam team, List<ArenaCombat.HeroEnd> ends) {
        List<Map<String, Object>> heroes = team.toMap();
        for (int i = 0; i < heroes.size(); i++) {
            heroes.get(i).put("maxHp", ends.get(i).maxHp());
            heroes.get(i).put("hpEnd", ends.get(i).hpEnd());
        }
        return heroes;
    }

    private static Object toMap(Journal journal) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("unseen", journal.unseen());
        m.put("fights", journal.fights().stream().map(suffered -> {
            Map<String, Object> fight = new LinkedHashMap<>();
            fight.put("nickname", suffered.nickname());
            fight.put("at", suffered.fight().at().toString());
            fight.put("held", !suffered.fight().win());
            fight.put("points", suffered.fight().defensePoints());
            fight.put("heroes", suffered.fight().attackers().toMap());
            return fight;
        }).toList());
        return m;
    }

    private Object toMap(Ranking ranking) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("weekEndsIn", ranking.weekEndsIn());
        putScore(m, ranking.score(), ranking.place());
        m.put("players", ranking.rows().stream().map(row -> {
            Map<String, Object> player = new LinkedHashMap<>();
            player.put("rank", row.rank());
            player.put("nickname", row.nickname());
            player.put("hero", row.hero());
            player.put("points", row.points());
            player.put("me", row.userId() == ranking.userId());
            return player;
        }).toList());
        Place place = ranking.place();
        ArenaPrizes.Line mine = place.rank() == null ? null : arena.prizes().line(place.rank(), place.ranked());
        m.put("prizes", arena.prizes().lines(place.ranked()).stream().map(line -> {
            Map<String, Object> prize = new LinkedHashMap<>();
            // null for the first one
            prize.put("percent", line.percent());
            prize.put("items", line.prize().items());
            prize.put("rarity", line.prize().rarity());
            prize.put("gems", line.prize().gems());
            prize.put("mine", mine != null && Objects.equals(line.percent(), mine.percent()));
            return prize;
        }).toList());
        return m;
    }
}
