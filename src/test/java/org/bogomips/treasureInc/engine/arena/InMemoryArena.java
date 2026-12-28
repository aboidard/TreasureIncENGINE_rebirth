package org.bogomips.treasureInc.engine.arena;

import io.smallrye.mutiny.Uni;
import org.bogomips.treasureInc.engine.arena.ArenaMatchmaker.Candidate;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;

/** The arena kept in memory, with the conditions of the database. */
class InMemoryArena implements ArenaStore {

    final Map<Integer, Entry> teams = new HashMap<>();
    final Map<Integer, Double> powers = new HashMap<>();
    final Map<Integer, String> nicknames = new HashMap<>();
    final Map<LocalDate, Map<Integer, ArenaScore>> scores = new HashMap<>();
    final Map<Integer, Draw> draws = new HashMap<>();
    final List<Fight> fights = new ArrayList<>();
    final Map<Integer, Integer> seen = new HashMap<>();
    final Set<LocalDate> closed = new HashSet<>();
    final List<Parcel> gifts = new ArrayList<>();
    int searches;

    private static <T> Uni<T> of(T value) {
        return Uni.createFrom().item(value);
    }

    private Map<Integer, ArenaScore> scores(LocalDate week) {
        return scores.computeIfAbsent(week, w -> new HashMap<>());
    }

    public Uni<Entry> team(int userId) {
        return of(teams.get(userId));
    }

    public Uni<Boolean> enrol(int userId, LocalDate week, ArenaTeam team, double power) {
        Entry before = teams.get(userId);
        if (before != null && !before.week().isBefore(week)
                || scores(week).getOrDefault(userId, ArenaScore.NONE).attacks() > 0) {
            return of(false);
        }
        teams.put(userId, new Entry(team, week));
        powers.put(userId, power);
        draws.computeIfPresent(userId, (id, d) -> new Draw(d.id(), d.day(), true, d.opponents()));
        return of(true);
    }

    public Uni<Void> refresh(int userId, ArenaTeam team, double power) {
        teams.put(userId, new Entry(team, teams.get(userId).week()));
        powers.put(userId, power);
        return Uni.createFrom().voidItem();
    }

    public Uni<ArenaScore> score(int userId, LocalDate week) {
        return of(scores(week).getOrDefault(userId, ArenaScore.NONE));
    }

    private List<Integer> ranked(LocalDate week, int minAttacks) {
        return scores(week).entrySet().stream().filter(e -> e.getValue().attacks() >= minAttacks)
                .sorted(Comparator.<Map.Entry<Integer, ArenaScore>>comparingInt(e -> -e.getValue().points())
                        .thenComparing(e -> e.getValue().pointsAt(), Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(Map.Entry::getKey))
                .map(Map.Entry::getKey).toList();
    }

    public Uni<Place> place(int userId, LocalDate week, int minAttacks) {
        List<Integer> ranked = ranked(week, minAttacks);
        int index = ranked.indexOf(userId);
        return of(new Place(index < 0 ? null : index + 1, ranked.size()));
    }

    public Uni<List<Row>> ranking(LocalDate week, int minAttacks, int limit) {
        List<Integer> ranked = ranked(week, minAttacks);
        List<Row> rows = new ArrayList<>();
        for (int i = 0; i < Math.min(limit, ranked.size()); i++) {
            int id = ranked.get(i);
            Entry entry = teams.get(id);
            rows.add(new Row(i + 1, id, nicknames.get(id), entry == null ? null : entry.team().heroes().get(0).num(),
                    scores(week).get(id).points()));
        }
        return of(rows);
    }

    public Uni<List<Candidate>> candidates(int userId, double minPower, double maxPower, int limit) {
        searches++;
        return of(teams.entrySet().stream()
                .filter(e -> e.getKey() != userId && powers.get(e.getKey()) >= minPower && powers.get(e.getKey()) <= maxPower)
                .limit(limit).map(e -> new Candidate(e.getKey(), nicknames.get(e.getKey()), e.getValue().team())).toList());
    }

    public Uni<Draw> draw(int userId) {
        return of(draws.get(userId));
    }

    public Uni<Void> saveDraw(int userId, Draw draw) {
        draws.put(userId, draw);
        return Uni.createFrom().voidItem();
    }

    public Uni<Outcome> attack(Fight fight, String drawId, LocalDate day, int maxAttacks, int maxDefense) {
        Draw draw = draws.get(fight.attackerId());
        if (draw.used() || !draw.id().equals(drawId)) {
            return of(Outcome.STALE);
        }
        Map<Integer, ArenaScore> week = scores(fight.week());
        ArenaScore attacker = week.getOrDefault(fight.attackerId(), ArenaScore.NONE);
        if (attacker.attacksOn(day) >= maxAttacks) {
            return of(Outcome.NONE_LEFT);
        }
        draws.put(fight.attackerId(), new Draw(draw.id(), draw.day(), true, draw.opponents()));
        week.put(fight.attackerId(), attacker.withAttack(day, fight.points(), fight.at()));
        int defended = 0;
        if (fight.defenderId() != null) {
            ArenaScore defender = week.getOrDefault(fight.defenderId(), ArenaScore.NONE);
            defended = defender.defensePoints(day, fight.defensePoints(), maxDefense);
            week.put(fight.defenderId(), defender.withDefense(day, defended, fight.at()));
        }
        fights.add(new Fight(fight.token(), fight.attackerId(), fight.defenderId(), fight.week(), fight.at(), fight.level(),
                fight.win(), fight.points(), defended, fight.attackers(), fight.defenders(), fight.seed()));
        return of(Outcome.OK);
    }

    public Uni<Fight> fight(String token) {
        return of(fights.stream().filter(f -> f.token().equals(token)).findFirst().orElse(null));
    }

    private List<Fight> suffered(int userId) {
        return fights.stream().filter(f -> f.defenderId() != null && f.defenderId() == userId).toList();
    }

    public Uni<List<Suffered>> journal(int userId, int limit) {
        List<Suffered> list = new ArrayList<>();
        suffered(userId).forEach(f -> list.add(0, new Suffered(nicknames.get(f.attackerId()), f)));
        return of(list.stream().limit(limit).toList());
    }

    public Uni<Integer> unseen(int userId) {
        return of(suffered(userId).size() - seen.getOrDefault(userId, 0));
    }

    public Uni<Void> markSeen(int userId) {
        seen.put(userId, suffered(userId).size());
        return Uni.createFrom().voidItem();
    }

    public Uni<Boolean> openChest(int userId, LocalDate week, int chest, int points) {
        ArenaScore score = scores(week).getOrDefault(userId, ArenaScore.NONE);
        if (score.points() < points || score.opened(chest)) {
            return of(false);
        }
        scores(week).put(userId, score.withChest(chest));
        return of(true);
    }

    public Uni<List<LocalDate>> weeksToClose(LocalDate before) {
        return of(new TreeSet<>(scores.keySet()).stream()
                .filter(w -> w.isBefore(before) && !scores.get(w).isEmpty() && !closed.contains(w)).toList());
    }

    public Uni<Integer> close(LocalDate week, Instant now, int minAttacks,
                              Function<List<Standing>, List<Parcel>> parcels, Instant keepSince) {
        if (!closed.add(week)) {
            return Uni.createFrom().nullItem();
        }
        List<Integer> ranked = ranked(week, minAttacks);
        List<Parcel> sent = parcels.apply(scores(week).entrySet().stream().map(e -> new Standing(e.getKey(),
                ranked.contains(e.getKey()) ? ranked.indexOf(e.getKey()) + 1 : null, e.getValue())).toList());
        gifts.addAll(sent);
        fights.removeIf(f -> f.at().isBefore(keepSince));
        return of(sent.size());
    }
}
