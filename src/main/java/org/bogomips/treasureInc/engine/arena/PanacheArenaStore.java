package org.bogomips.treasureInc.engine.arena;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.hibernate.reactive.panache.Panache;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import org.bogomips.treasureInc.engine.arena.ArenaMatchmaker.Candidate;
import org.bogomips.treasureInc.engine.arena.ArenaMatchmaker.Opponent;
import org.bogomips.treasureInc.engine.arena.ArenaTeam.Level;

import java.io.UncheckedIOException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Stream;

/**
 * The arena in PostgreSQL: arena_teams, arena_scores, arena_draws, arena_fights and arena_weeks. The times are UTC, the
 * days and the weeks those of the players. The dates are read as text, which does not depend on the driver.
 */
@ApplicationScoped
class PanacheArenaStore implements ArenaStore {

    private static final String SCORE = "points, CAST(pointsat AS text), attacks, CAST(attack_day AS text), attacks_today,"
            + " CAST(defense_day AS text), defense_today, chests";
    /** The ranked players in order: at the same points, the first one to have reached them is ahead. */
    private static final String ORDER = "points DESC, pointsat ASC NULLS LAST, user_id";
    private static final String RANKED = "SELECT user_id, points, row_number() OVER (ORDER BY " + ORDER + ") AS place"
            + " FROM public.arena_scores WHERE week = :week AND attacks >= :min";

    private final ObjectMapper mapper;

    PanacheArenaStore(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    // ---- the teams

    @Override
    public Uni<Entry> team(int userId) {
        return row("SELECT CAST(team AS text), CAST(week AS text) FROM public.arena_teams WHERE user_id = :id",
                Map.of("id", userId)).map(row -> row == null ? null
                : new Entry(read((String) row[0], ArenaTeam.class), date(row[1])));
    }

    @Override
    public Uni<Boolean> enrol(int userId, LocalDate week, ArenaTeam team, double power) {
        return Panache.withTransaction(() -> execute("INSERT INTO public.arena_teams AS t (user_id, week, team, power,"
                        + " updatedat) SELECT :id, :week, " + jsonb("team") + ", :power, :now"
                        + " WHERE NOT EXISTS (SELECT 1 FROM public.arena_scores WHERE user_id = :id"
                        + " AND week = :week AND attacks > 0)"
                        + " ON CONFLICT (user_id) DO UPDATE SET week = excluded.week, team = excluded.team,"
                        + " power = excluded.power, updatedat = excluded.updatedat WHERE t.week < excluded.week",
                Map.of("id", userId, "week", week, "team", json(team), "power", power, "now", utc(Instant.now())))
                .flatMap(changed -> changed == 0 ? Uni.createFrom().item(false)
                        : execute("UPDATE public.arena_draws SET used = true WHERE user_id = :id", Map.of("id", userId))
                        .replaceWith(true)));
    }

    @Override
    public Uni<Void> refresh(int userId, ArenaTeam team, double power) {
        return Panache.withTransaction(() -> execute("UPDATE public.arena_teams SET team = " + jsonb("team") + ","
                        + " power = :power, updatedat = :now WHERE user_id = :id",
                Map.of("id", userId, "team", json(team), "power", power, "now", utc(Instant.now())))).replaceWithVoid();
    }

    @Override
    public Uni<List<Candidate>> candidates(int userId, double minPower, double maxPower, int limit) {
        return rows("SELECT t.user_id, u.nickname, CAST(t.team AS text) FROM public.arena_teams t"
                        + " JOIN public.users u ON u.id = t.user_id"
                        + " WHERE t.user_id <> :id AND t.power BETWEEN :min AND :max ORDER BY random() LIMIT :limit",
                Map.of("id", userId, "min", minPower, "max", maxPower, "limit", limit))
                .map(rows -> rows.stream().map(row -> new Candidate(number(row[0]), (String) row[1],
                        read((String) row[2], ArenaTeam.class))).toList());
    }

    // ---- the scores

    @Override
    public Uni<ArenaScore> score(int userId, LocalDate week) {
        return row("SELECT " + SCORE + " FROM public.arena_scores WHERE user_id = :id AND week = :week",
                Map.of("id", userId, "week", week)).map(row -> row == null ? ArenaScore.NONE : score(row, 0));
    }

    @Override
    public Uni<Place> place(int userId, LocalDate week, int minAttacks) {
        return row("SELECT (SELECT count(*) FROM (" + RANKED + ") a), (SELECT place FROM (" + RANKED + ") b"
                        + " WHERE user_id = :id)", Map.of("id", userId, "week", week, "min", minAttacks))
                .map(row -> new Place(row[1] == null ? null : number(row[1]), number(row[0])));
    }

    @Override
    public Uni<List<Row>> ranking(LocalDate week, int minAttacks, int limit) {
        return rows("SELECT r.place, r.user_id, u.nickname, CAST(t.team -> 'heroes' -> 0 ->> 'num' AS integer), r.points"
                        + " FROM (" + RANKED + ") r JOIN public.users u ON u.id = r.user_id"
                        + " LEFT JOIN public.arena_teams t ON t.user_id = r.user_id ORDER BY r.place LIMIT :limit",
                Map.of("week", week, "min", minAttacks, "limit", limit))
                .map(rows -> rows.stream().map(row -> new Row(number(row[0]), number(row[1]), (String) row[2],
                        row[3] == null ? null : number(row[3]), number(row[4]))).toList());
    }

    @Override
    public Uni<Boolean> openChest(int userId, LocalDate week, int chest, int points) {
        return Panache.withTransaction(() -> execute("UPDATE public.arena_scores SET chests = chests + :bit"
                        + " WHERE user_id = :id AND week = :week AND points >= :points"
                        + " AND mod(chests / :bit, 2) = 0",
                Map.of("id", userId, "week", week, "points", points, "bit", 1 << chest)))
                .map(changed -> changed > 0);
    }

    // ---- the opponents and the fights

    @Override
    public Uni<Draw> draw(int userId) {
        return row("SELECT id, CAST(day AS text), used, CAST(opponents AS text) FROM public.arena_draws"
                + " WHERE user_id = :id", Map.of("id", userId)).map(row -> row == null ? null
                : new Draw((String) row[0], date(row[1]), (Boolean) row[2],
                read((String) row[3], new TypeReference<List<Opponent>>() { })));
    }

    @Override
    public Uni<Void> saveDraw(int userId, Draw draw) {
        return Panache.withTransaction(() -> execute("INSERT INTO public.arena_draws (user_id, id, day, used, opponents)"
                        + " VALUES (:user, :id, :day, false, " + jsonb("opponents") + ") ON CONFLICT (user_id) DO UPDATE"
                        + " SET id = excluded.id, day = excluded.day, used = false, opponents = excluded.opponents",
                Map.of("user", userId, "id", draw.id(), "day", draw.day(), "opponents", json(draw.opponents()))))
                .replaceWithVoid();
    }

    /** Stops the transaction: nothing of the attack is written. */
    private static final class Refused extends RuntimeException {
        private final Outcome outcome;

        Refused(Outcome outcome) {
            super(outcome.name(), null, false, false);
            this.outcome = outcome;
        }
    }

    @Override
    public Uni<Outcome> attack(Fight fight, String drawId, LocalDate day, int maxAttacks, int maxDefense) {
        // always locked in the same order, so that two players attacking each other do not wait for each other
        List<Integer> players = fight.defenderId() == null ? List.of(fight.attackerId())
                : Stream.of(fight.attackerId(), fight.defenderId()).sorted().toList();
        return Panache.withTransaction(() -> execute("UPDATE public.arena_draws SET used = true"
                        + " WHERE user_id = :user AND id = :id AND NOT used",
                Map.of("user", fight.attackerId(), "id", drawId))
                .invoke(changed -> {
                    if (changed == 0) {
                        throw new Refused(Outcome.STALE);
                    }
                })
                .flatMap(v -> lockScores(players, fight.week()))
                .flatMap(scores -> {
                    ArenaScore attacker = scores.get(fight.attackerId());
                    if (attacker.attacksOn(day) >= maxAttacks) {
                        throw new Refused(Outcome.NONE_LEFT);
                    }
                    ArenaScore defender = scores.get(fight.defenderId());
                    int defended = defender == null ? 0
                            : defender.defensePoints(day, fight.defensePoints(), maxDefense);
                    return save(fight.attackerId(), fight.week(), attacker.withAttack(day, fight.points(), fight.at()))
                            .flatMap(v -> defended == 0 ? Uni.createFrom().voidItem()
                                    : save(fight.defenderId(), fight.week(),
                                            defender.withDefense(day, defended, fight.at())))
                            .flatMap(v -> insert(fight, defended));
                }))
                .replaceWith(Outcome.OK)
                .onFailure(Refused.class).recoverWithItem(e -> ((Refused) e).outcome);
    }

    /** The scores of these players, created if need be, which nobody else changes until the end of the transaction. */
    private Uni<Map<Integer, ArenaScore>> lockScores(List<Integer> players, LocalDate week) {
        Uni<Integer> created = Uni.createFrom().item(0);
        for (Integer player : players) {
            created = created.flatMap(v -> execute("INSERT INTO public.arena_scores (user_id, week) VALUES (:id, :week)"
                    + " ON CONFLICT DO NOTHING", Map.of("id", player, "week", week)));
        }
        return created.flatMap(v -> list("SELECT user_id, " + SCORE + " FROM public.arena_scores"
                        + " WHERE week = :week AND user_id IN (:ids) ORDER BY user_id FOR UPDATE",
                Map.of("week", week, "ids", players))).map(rows -> {
            Map<Integer, ArenaScore> scores = new HashMap<>();
            rows.forEach(row -> scores.put(number(row[0]), score(row, 1)));
            return scores;
        });
    }

    private Uni<Void> save(int userId, LocalDate week, ArenaScore score) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("id", userId);
        params.put("week", week);
        params.put("points", score.points());
        params.put("attacks", score.attacks());
        params.put("attacksToday", score.attacksToday());
        params.put("defenseToday", score.defenseToday());
        return execute("UPDATE public.arena_scores SET points = :points, attacks = :attacks,"
                + " attacks_today = :attacksToday, defense_today = :defenseToday"
                + set("pointsat", score.pointsAt() == null ? null : utc(score.pointsAt()), params)
                + set("attack_day", score.attackDay(), params) + set("defense_day", score.defenseDay(), params)
                + " WHERE user_id = :id AND week = :week", params).replaceWithVoid();
    }

    /** A column that may be null: PostgreSQL cannot guess the type of a null parameter. */
    private static String set(String column, Object value, Map<String, Object> params) {
        if (value == null) {
            return ", " + column + " = NULL";
        }
        params.put(column, value);
        return ", " + column + " = :" + column;
    }

    private Uni<Void> insert(Fight fight, int defended) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("token", fight.token());
        params.put("attacker", fight.attackerId());
        params.put("week", fight.week());
        params.put("at", utc(fight.at()));
        params.put("level", fight.level().id());
        params.put("win", fight.win());
        params.put("points", fight.points());
        params.put("defended", defended);
        params.put("attackers", json(fight.attackers()));
        params.put("defenders", json(fight.defenders()));
        params.put("seed", fight.seed());
        if (fight.defenderId() != null) {
            params.put("defender", fight.defenderId());
        }
        return execute("INSERT INTO public.arena_fights (token, attacker_id, defender_id, week, at, level, win, points,"
                + " defense_points, attackers, defenders, seed) VALUES (:token, :attacker, "
                + (fight.defenderId() == null ? "NULL" : ":defender") + ", :week, :at, :level, :win, :points, :defended,"
                + " " + jsonb("attackers") + ", " + jsonb("defenders") + ", :seed)", params).replaceWithVoid();
    }

    private static final String FIGHT = "f.token, f.attacker_id, f.defender_id, CAST(f.week AS text), CAST(f.at AS text),"
            + " f.level, f.win, f.points, f.defense_points, CAST(f.attackers AS text), CAST(f.defenders AS text), f.seed";

    @Override
    public Uni<Fight> fight(String token) {
        return row("SELECT " + FIGHT + " FROM public.arena_fights f WHERE f.token = :token", Map.of("token", token))
                .map(row -> row == null ? null : fight(row));
    }

    @Override
    public Uni<List<Suffered>> journal(int userId, int limit) {
        return rows("SELECT " + FIGHT + ", u.nickname FROM public.arena_fights f"
                        + " JOIN public.users u ON u.id = f.attacker_id WHERE f.defender_id = :id"
                        + " ORDER BY f.id DESC LIMIT :limit", Map.of("id", userId, "limit", limit))
                .map(rows -> rows.stream().map(row -> new Suffered((String) row[12], fight(row))).toList());
    }

    @Override
    public Uni<Integer> unseen(int userId) {
        return row("SELECT count(*), 0 FROM public.arena_fights f JOIN public.arena_teams t ON t.user_id = f.defender_id"
                + " WHERE f.defender_id = :id AND f.id > t.seen_fight", Map.of("id", userId)).map(row -> number(row[0]));
    }

    @Override
    public Uni<Void> markSeen(int userId) {
        return Panache.withTransaction(() -> execute("UPDATE public.arena_teams SET seen_fight = GREATEST(seen_fight,"
                + " (SELECT COALESCE(max(id), 0) FROM public.arena_fights WHERE defender_id = :id)) WHERE user_id = :id",
                Map.of("id", userId))).replaceWithVoid();
    }

    // ---- the end of the week

    @Override
    public Uni<List<LocalDate>> weeksToClose(LocalDate before) {
        return rows("SELECT DISTINCT CAST(s.week AS text), 0 FROM public.arena_scores s WHERE s.week < :before"
                + " AND NOT EXISTS (SELECT 1 FROM public.arena_weeks w WHERE w.week = s.week) ORDER BY 1",
                Map.of("before", before)).map(rows -> rows.stream().map(row -> date(row[0])).toList());
    }

    /**
     * All in one transaction. The row of the week is written first: another engine doing the same waits for it, then
     * finds the week closed; if this one stops halfway, nothing is written and the week is closed later.
     */
    @Override
    public Uni<Integer> close(LocalDate week, Instant now, int minAttacks,
                              Function<List<Standing>, List<Parcel>> parcels, Instant keepSince) {
        return Panache.withTransaction(() -> execute("INSERT INTO public.arena_weeks (week, closedat) VALUES (:week, :now)"
                + " ON CONFLICT DO NOTHING", Map.of("week", week, "now", utc(now))).flatMap(written -> {
            if (written == 0) {
                return Uni.createFrom().<Integer>nullItem();
            }
            return list("SELECT user_id, CASE WHEN attacks >= :min THEN row_number() OVER (PARTITION BY attacks >= :min"
                    + " ORDER BY " + ORDER + ") END AS place, " + SCORE + " FROM public.arena_scores WHERE week = :week"
                    + " ORDER BY place NULLS LAST", Map.of("week", week, "min", minAttacks)).flatMap(rows -> {
                List<Parcel> sent = parcels.apply(rows.stream().map(row -> new Standing(number(row[0]),
                        row[1] == null ? null : number(row[1]), score(row, 2))).toList());
                return send(week, now, sent)
                        .flatMap(v -> execute("DELETE FROM public.arena_fights WHERE at < :since",
                                Map.of("since", utc(keepSince))))
                        .replaceWith(sent.size());
            });
        }));
    }

    private Uni<Void> send(LocalDate week, Instant now, List<Parcel> parcels) {
        if (parcels.isEmpty()) {
            return Uni.createFrom().voidItem();
        }
        List<Map<String, Object>> rows = parcels.stream().map(p -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("user_id", p.userId());
            m.put("title", p.title());
            m.put("title_en", p.titleEn());
            m.put("title_pt", p.titlePt());
            m.putAll(p.reward().toMap());
            return m;
        }).toList();
        return execute("INSERT INTO public.gifts (user_id, title, title_en, title_pt, money, gems, items, rarity,"
                + " batch, createdat) SELECT p.user_id, p.title, p.title_en, p.title_pt, p.money, p.gems, p.items,"
                + " p.rarity, CAST(:batch AS varchar), CAST(:now AS timestamp)"
                + " FROM jsonb_to_recordset(" + jsonb("parcels") + ") AS p(user_id integer,"
                + " title varchar, title_en varchar, title_pt varchar, money integer, gems integer, items integer,"
                + " rarity varchar)",
                Map.of("batch", "arena-" + week, "now", utc(now), "parcels", json(rows))).replaceWithVoid();
    }

    // ---- SQL

    private static Uni<Object[]> row(String sql, Map<String, Object> params) {
        return rows(sql, params).map(rows -> rows.isEmpty() ? null : rows.get(0));
    }

    private static Uni<List<Object[]>> rows(String sql, Map<String, Object> params) {
        return Panache.withSession(() -> list(sql, params));
    }

    /** In the session under way. */
    private static Uni<List<Object[]>> list(String sql, Map<String, Object> params) {
        return Panache.getSession().flatMap(session -> {
            var query = session.createNativeQuery(sql, Object[].class);
            params.forEach(query::setParameter);
            return query.getResultList();
        });
    }

    /** In the transaction under way; emits how many rows changed. */
    private static Uni<Integer> execute(String sql, Map<String, Object> params) {
        return Panache.getSession().flatMap(session -> {
            var query = session.createNativeQuery(sql);
            params.forEach(query::setParameter);
            return query.executeUpdate();
        });
    }

    private Fight fight(Object[] row) {
        return new Fight((String) row[0], number(row[1]), row[2] == null ? null : number(row[2]), date(row[3]),
                instant(row[4]), Level.of((String) row[5]), (Boolean) row[6], number(row[7]), number(row[8]),
                read((String) row[9], ArenaTeam.class), read((String) row[10], ArenaTeam.class),
                ((Number) row[11]).longValue());
    }

    private static ArenaScore score(Object[] row, int from) {
        return new ArenaScore(number(row[from]), row[from + 1] == null ? null : instant(row[from + 1]),
                number(row[from + 2]), date(row[from + 3]), number(row[from + 4]), date(row[from + 5]),
                number(row[from + 6]), number(row[from + 7]));
    }

    private static int number(Object value) {
        return ((Number) value).intValue();
    }

    private static LocalDate date(Object text) {
        return text == null ? null : LocalDate.parse((String) text);
    }

    /** "2026-12-28 10:15:00.123" */
    private static Instant instant(Object text) {
        return LocalDateTime.parse(((String) text).replace(' ', 'T')).toInstant(ZoneOffset.UTC);
    }

    private static LocalDateTime utc(Instant at) {
        return LocalDateTime.ofInstant(at, ZoneOffset.UTC);
    }

    /** The driver would write a text given for a jsonb as a string of JSON. */
    private static String jsonb(String param) {
        return "CAST(CAST(:" + param + " AS text) AS jsonb)";
    }

    private String json(Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new UncheckedIOException(e);
        }
    }

    private <T> T read(String json, Class<T> type) {
        try {
            return mapper.readValue(json, type);
        } catch (JsonProcessingException e) {
            throw new UncheckedIOException(e);
        }
    }

    private <T> T read(String json, TypeReference<T> type) {
        try {
            return mapper.readValue(json, type);
        } catch (JsonProcessingException e) {
            throw new UncheckedIOException(e);
        }
    }
}
