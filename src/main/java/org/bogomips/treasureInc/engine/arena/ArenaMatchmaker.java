package org.bogomips.treasureInc.engine.arena;

import com.fasterxml.jackson.annotation.JsonProperty;
import org.bogomips.treasureInc.engine.arena.ArenaTeam.Chosen;
import org.bogomips.treasureInc.engine.arena.ArenaTeam.Level;
import org.bogomips.treasureInc.engine.arena.ArenaTeam.Member;
import org.bogomips.treasureInc.engine.character.CharacterCatalog;
import org.bogomips.treasureInc.engine.character.Leveling;
import org.bogomips.treasureInc.engine.combat.ArenaCombat;
import org.bogomips.treasureInc.engine.combat.Fighter;
import org.bogomips.treasureInc.engine.item.Equipment;
import org.bogomips.treasureInc.engine.item.Equipment.Skill;
import org.bogomips.treasureInc.engine.item.SkillValues.Source;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.SplittableRandom;
import java.util.TreeSet;

/**
 * Finds whom a team may fight: an easy, a balanced and a hard opponent. The power of a team says little of its chances,
 * which its skills change a lot: fights are played in secret to know them. All of this is computing, without any I/O,
 * for some tenths of a second at most (see the README): never call it on an event loop.
 */
final class ArenaMatchmaker {

    /** How many times the strength of a team of Marius is halved in on, and with how many fights each time. */
    private static final int STEPS = 7;
    private static final int STEP_FIGHTS = 60;

    /** The dummies: always the same places and skills, so that two trials can be compared. */
    private static final List<List<Skill>> DUMMY_SKILLS = List.of(
            List.of(Skill.TOUGH_1, Skill.THICK_SKIN_1),
            List.of(Skill.THORNS_1, Skill.TOUGH_1),
            List.of(Skill.SHARP_1, Skill.SWIFT_1),
            List.of(Skill.SHARP_1, Skill.DODGE_1),
            List.of(Skill.SWIFT_1, Skill.KEEN_EYE_1));

    private final ArenaConfig config;
    private final ArenaCombat.Rules rules;

    ArenaMatchmaker(ArenaConfig config) {
        this.config = config;
        this.rules = new ArenaCombat.Rules(config.combat().lifePercent(), (int) config.combat().maxDuration().toMillis());
    }

    /** A team another player enrolled. */
    record Candidate(int userId, String nickname, ArenaTeam team) {
    }

    /** Whom a player may attack, as the database keeps it. @param userId null for a team of Marius */
    record Opponent(@JsonProperty("level") Level level, @JsonProperty("userId") Integer userId,
                    @JsonProperty("nickname") String nickname, @JsonProperty("team") ArenaTeam team) {
    }

    ArenaCombat.Rules rules() {
        return rules;
    }

    /** @param before the players proposed the last time: another one is preferred */
    List<Opponent> opponents(ArenaTeam team, List<Candidate> candidates, Set<Integer> before, long seed) {
        SplittableRandom random = new SplittableRandom(seed);
        List<Fighter> mine = team.fighters();
        Map<Candidate, Double> chances = new LinkedHashMap<>();
        candidates.stream().limit(config.matching().candidates()).forEach(candidate ->
                chances.put(candidate, chance(mine, candidate.team(), config.matching().fights(), random.nextLong())));
        List<Opponent> found = new ArrayList<>();
        for (Level level : Level.values()) {
            double target = config.levels().get(level.id()).winPercent() / 100.0;
            Candidate best = chances.entrySet().stream()
                    .filter(e -> Math.abs(e.getValue() - target) <= config.matching().tolerance() / 100.0)
                    .min(Comparator.<Map.Entry<Candidate, Double>>comparingInt(e -> before.contains(e.getKey().userId()) ? 1 : 0)
                            .thenComparingDouble(e -> Math.abs(e.getValue() - target)))
                    .map(Map.Entry::getKey).orElse(null);
            if (best == null) {
                found.add(new Opponent(level, null, null, marius(team, target, random)));
            } else {
                chances.remove(best);
                found.add(new Opponent(level, best.userId(), best.nickname(), best.team()));
            }
        }
        return found;
    }

    /** The share of the fights that these characters win when they attack this team. */
    double chance(List<Fighter> attackers, ArenaTeam defenders, int fights, long seed) {
        return chances(List.of(attackers), defenders, fights, seed);
    }

    private double chances(List<List<Fighter>> attackers, ArenaTeam defenders, int fights, long seed) {
        SplittableRandom random = new SplittableRandom(seed);
        List<Fighter> theirs = defenders.fighters();
        int won = 0;
        for (int i = 0; i < fights; i++) {
            won += ArenaCombat.attackersWin(attackers.get(i % attackers.size()), theirs, rules, random.split()) ? 1 : 0;
        }
        return won / (double) fights;
    }

    /**
     * A team of Marius, when no player fits: characters of the game with the stats and as many skills as those of the
     * team they face, made stronger or weaker until it wins as often as wanted.
     */
    private ArenaTeam marius(ArenaTeam facing, double target, SplittableRandom random) {
        List<CharacterCatalog.Info> all = new ArrayList<>(CharacterCatalog.all());
        Collections.shuffle(all, new Random(random.nextLong()));
        List<Member> members = new ArrayList<>();
        for (int i = 0; i < ArenaCombat.TEAM; i++) {
            members.add(lookalike(facing.heroes().get(i), all.get(i % all.size()), random));
        }
        // the ones who last the longest in front
        members.sort(Comparator.comparingInt(Member::constitution).reversed());
        ArenaTeam team = new ArenaTeam(members);
        return tuned(team.scaled(facing.power() / team.power()), List.of(facing.fighters()), target, random.nextLong());
    }

    /** This team made stronger or weaker until those who attack it, each in turn, win as often as wanted. */
    private ArenaTeam tuned(ArenaTeam team, List<List<Fighter>> attackers, double target, long seed) {
        double low = 0.4;
        double high = 2.5;
        for (int step = 0; step < STEPS; step++) {
            double middle = Math.sqrt(low * high);
            if (chances(attackers, team.scaled(middle), STEP_FIGHTS, seed + step) > target) {
                low = middle;
            } else {
                high = middle;
            }
        }
        return team.scaled(Math.sqrt(low * high));
    }

    /** This character with as many stat points as another one, shared like its own. */
    private static Member lookalike(Member of, CharacterCatalog.Info info, SplittableRandom random) {
        Map<String, Object> own = Leveling.stats(info, of.level());
        double sum = Math.max(1, own.values().stream().mapToInt(v -> (Integer) v).sum());
        double points = of.strength() + of.constitution() + of.agility() + of.luck();
        return new Member(info.num(), of.level(), share(own, Equipment.STRENGTH, points / sum),
                share(own, Equipment.CONSTITUTION, points / sum), share(own, Equipment.AGILITY, points / sum),
                share(own, Equipment.LUCK, points / sum), 1, skills(info, of.skills().size(), random));
    }

    private static int share(Map<String, Object> stats, String key, double times) {
        return (int) Math.round((Integer) stats.get(key) * times);
    }

    /** Its own skills first, then some that an item could give. */
    private static List<Chosen> skills(CharacterCatalog.Info info, int count, SplittableRandom random) {
        Map<Skill.Family, Chosen> chosen = new EnumMap<>(Skill.Family.class);
        List<Skill> own = new ArrayList<>(info.skills());
        List<Skill> worn = new ArrayList<>(List.of(Skill.values()));
        worn.remove(Skill.HEALING_AURA_1);
        Random shuffler = new Random(random.nextLong());
        Collections.shuffle(own, shuffler);
        Collections.shuffle(worn, shuffler);
        own.stream().limit(count).forEach(s -> chosen.put(s.family(), new Chosen(s.id(), Source.CHARACTER)));
        for (Skill skill : worn) {
            if (chosen.size() < count && own.stream().noneMatch(s -> s.family() == skill.family())) {
                chosen.putIfAbsent(skill.family(), new Chosen(skill.id(), Source.ITEM));
            }
        }
        return List.copyOf(chosen.values());
    }

    /**
     * Five dummies to try a team on: all alike, with the average stats of the team. They depend on its characters only,
     * not on their places nor on their skills, which are what a player comes to try: against the balanced ones, the same
     * characters win half of the time with skills taken at random, the ones who last the longest in front.
     *
     * @param usable the skills that each character of the team could use, by number
     */
    ArenaTeam dummies(ArenaTeam team, Level level, Map<Integer, Map<Skill, Source>> usable) {
        List<Member> byLife = team.heroes().stream()
                .sorted(Comparator.comparingInt(Member::constitution).reversed().thenComparingInt(Member::num)).toList();
        // always the same luck: the same characters find the same dummies again
        Random random = new Random(1);
        List<List<Fighter>> atRandom = new ArrayList<>();
        for (int i = 0; i < STEP_FIGHTS; i++) {
            atRandom.add(byLife.stream().map(m -> new Member(m.num(), m.level(), m.strength(), m.constitution(),
                    m.agility(), m.luck(), 1, some(usable.get(m.num()), random)).fighter()).toList());
        }
        List<Member> dummies = DUMMY_SKILLS.stream().map(skills -> new Member(0, average(team, Member::level),
                average(team, Member::strength), average(team, Member::constitution), average(team, Member::agility),
                average(team, Member::luck), 1,
                skills.stream().map(s -> new Chosen(s.id(), Source.ITEM)).toList())).toList();
        return tuned(new ArenaTeam(dummies), atRandom, 0.5, 1)
                .scaled(config.training().powerPercent().get(level.id()) / 100.0);
    }

    /** As many skills as a character may use, at random. */
    private static List<Chosen> some(Map<Skill, Source> usable, Random random) {
        List<Skill> skills = new ArrayList<>(new TreeSet<>(usable.keySet()));
        Collections.shuffle(skills, random);
        return skills.stream().limit(ArenaService.MAX_SKILLS).map(s -> new Chosen(s.id(), usable.get(s))).toList();
    }

    private static int average(ArenaTeam team, java.util.function.ToIntFunction<Member> stat) {
        return (int) Math.round(team.heroes().stream().mapToInt(stat).average().orElse(0));
    }
}
