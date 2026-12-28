package org.bogomips.treasureInc.engine.arena;

import org.bogomips.treasureInc.engine.arena.ArenaMatchmaker.Candidate;
import org.bogomips.treasureInc.engine.arena.ArenaTeam.Chosen;
import org.bogomips.treasureInc.engine.arena.ArenaTeam.Level;
import org.bogomips.treasureInc.engine.arena.ArenaTeam.Member;
import org.bogomips.treasureInc.engine.character.CharacterCatalog;
import org.bogomips.treasureInc.engine.character.CharacterService;
import org.bogomips.treasureInc.engine.character.CharacterService.Contender;
import org.bogomips.treasureInc.engine.combat.ArenaCombat;
import org.bogomips.treasureInc.engine.item.Equipment;
import org.bogomips.treasureInc.engine.item.Equipment.Skill;
import org.bogomips.treasureInc.engine.item.ItemInfo;
import org.bogomips.treasureInc.engine.item.ItemService;
import org.bogomips.treasureInc.engine.item.SkillValues.Source;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.SplittableRandom;
import java.util.TreeMap;
import java.util.stream.IntStream;

/**
 * Not a test: measures the balance of the arena with the rules of application.yml and the real skills, characters and
 * items, for the README (« Arène »). To run after changing them:
 * {@code ./mvnw test -Dtest=ArenaBalanceMeasure -Darena.measure=true}
 */
@EnabledIfSystemProperty(named = "arena.measure", matches = "true")
class ArenaBalanceMeasure {

    private record Tier(String name, int from, int to, int level, String rarity) {
    }

    private static final List<Tier> TIERS = List.of(new Tier("debut (D-C, niv. 8, peu commun)", 1, 10, 8, "uncommon"),
            new Tier("milieu (C-A, niv. 20, rare)", 1, 17, 20, "rare"),
            new Tier("avance (B-SS, niv. 40, epique)", 11, 19, 40, "epic"));

    private final ArenaConfig config = ArenaEndpointsTest.config(Map.of());
    private final ArenaMatchmaker matchmaker = new ArenaMatchmaker(config);
    private final ItemService items = new ItemService(null, null, null, null, null, 325, 1, 0);

    /** A character with an equipment in each slot. */
    private Contender contender(CharacterCatalog.Info info, Tier tier, Random random) {
        Map<Integer, ItemInfo> worn = new TreeMap<>();
        while (worn.size() < Equipment.Slot.values().length) {
            ItemInfo item = items.rollEquipment(tier.rarity());
            worn.putIfAbsent(Equipment.slot(item.stats()), item);
        }
        return CharacterService.contender(info, tier.level() + random.nextInt(5) - 2, 0, worn.values());
    }

    private ArenaTeam team(Tier tier, Random random) {
        return team(contenders(tier, random), random);
    }

    private static ArenaTeam team(List<Contender> heroes, Random random) {
        return new ArenaTeam(heroes.stream().map(c -> ArenaTeam.member(c, two(c, random))).toList());
    }

    private List<Contender> contenders(Tier tier, Random random) {
        List<CharacterCatalog.Info> infos = new ArrayList<>(CharacterCatalog.all().subList(tier.from() - 1, tier.to()));
        Collections.shuffle(infos, random);
        List<Contender> heroes = new ArrayList<>(infos.subList(0, 5).stream().map(i -> contender(i, tier, random)).toList());
        heroes.sort(Comparator.comparingInt(Contender::constitution).reversed());
        return heroes;
    }

    private static List<Chosen> two(Contender c, Random random) {
        List<Map.Entry<Skill, Source>> skills = new ArrayList<>(c.skills().entrySet());
        Collections.shuffle(skills, random);
        return skills.stream().limit(2).map(e -> new Chosen(e.getKey().id(), e.getValue())).toList();
    }

    @Test
    void balance() {
        for (Tier tier : TIERS) {
            int pairs = 300;
            int fights = 100;
            int[][] durations = new int[pairs][fights];
            double[] wins = new double[pairs];
            double[][] scaled = new double[2][pairs];
            int[] timeUp = new int[pairs];
            IntStream.range(0, pairs).parallel().forEach(p -> {
                Random random = new Random(1000 + p);
                ArenaTeam a = team(tier, random);
                ArenaTeam b = team(tier, random);
                b = b.scaled(a.power() / b.power());
                SplittableRandom luck = new SplittableRandom(p);
                for (int i = 0; i < fights; i++) {
                    ArenaCombat.Result r = ArenaCombat.fight(a.fighters(), b.fighters(), matchmaker.rules(), luck.split());
                    durations[p][i] = r.duration();
                    timeUp[p] += r.timeUp() ? 1 : 0;
                    wins[p] += r.win() ? 1.0 / fights : 0;
                }
                scaled[0][p] = matchmaker.chance(a.fighters(), b.scaled(0.95), fights, p);
                scaled[1][p] = matchmaker.chance(a.fighters(), b.scaled(1.05), fights, p);
            });
            int[] all = Arrays.stream(durations).flatMapToInt(Arrays::stream).sorted().toArray();
            System.out.printf("MESURE %s : duree mediane %.1f s, 95 %% sous %.1f s, limite %.1f %% ; victoires a puissance egale"
                            + " %.0f %% (un duel sur deux entre %.0f et %.0f %%), contre -5 %% %.0f %%, contre +5 %% %.0f %%%n",
                    tier.name(), all[all.length / 2] / 1000.0, all[all.length * 95 / 100] / 1000.0,
                    100.0 * Arrays.stream(timeUp).sum() / all.length, 100 * Arrays.stream(wins).average().orElse(0),
                    100 * quantile(wins, 0.25), 100 * quantile(wins, 0.75),
                    100 * Arrays.stream(scaled[0]).average().orElse(0), 100 * Arrays.stream(scaled[1]).average().orElse(0));
        }
    }

    private static double quantile(double[] values, double q) {
        double[] sorted = values.clone();
        Arrays.sort(sorted);
        return sorted[(int) (q * (sorted.length - 1))];
    }

    @Test
    void opponents() {
        for (Tier tier : TIERS) {
            Random random = new Random(5);
            List<ArenaTeam> players = IntStream.range(0, 300).mapToObj(i -> team(tier, random)).toList();
            for (int crowd : new int[]{0, 20, 299}) {
                double[] error = new double[3];
                double[] rate = new double[3];
                int[] marius = new int[3];
                int looks = 40;
                List<Long> times = new ArrayList<>();
                List<List<ArenaMatchmaker.Opponent>> all = new ArrayList<>();
                for (int i = 0; i < looks; i++) {
                    ArenaTeam mine = players.get(i);
                    double margin = config.matching().powerPercent() / 100.0;
                    List<Candidate> near = new ArrayList<>();
                    for (int j = players.size() - crowd; j < players.size(); j++) {
                        double share = players.get(j).power() / mine.power();
                        if (j != i && Math.abs(share - 1) <= margin) {
                            near.add(new Candidate(j, "a.b", players.get(j)));
                        }
                    }
                    Collections.shuffle(near, random);
                    near = near.stream().limit(config.matching().candidates()).toList();
                    long start = System.nanoTime();
                    all.add(matchmaker.opponents(mine, near, Set.of(), i));
                    times.add((System.nanoTime() - start) / 1000);
                }
                for (Level level : Level.values()) {
                    int l = level.ordinal();
                    double[] real = IntStream.range(0, looks).parallel().mapToDouble(i -> matchmaker.chance(
                            players.get(i).fighters(), all.get(i).get(l).team(), 400, 77)).toArray();
                    rate[l] = Arrays.stream(real).average().orElse(0);
                    error[l] = Arrays.stream(real).map(r -> Math.abs(r - config.levels().get(level.id()).winPercent() / 100.0))
                            .average().orElse(0);
                    marius[l] = (int) all.stream().filter(found -> found.get(l).userId() == null).count();
                }
                Collections.sort(times);
                System.out.printf("MESURE %s, %d joueurs : victoires reelles %.0f / %.0f / %.0f %% (ecart moyen %.0f / %.0f / %.0f),"
                                + " Marius %d / %d / %d sur %d, calcul median %.0f ms, max %.0f ms%n", tier.name(), crowd,
                        100 * rate[0], 100 * rate[1], 100 * rate[2], 100 * error[0], 100 * error[1], 100 * error[2],
                        marius[0], marius[1], marius[2], looks, times.get(looks / 2) / 1000.0, times.get(looks - 1) / 1000.0);
            }
        }
    }

    @Test
    void dummies() {
        for (Tier tier : TIERS) {
            StringBuilder line = new StringBuilder("MESURE " + tier.name() + ", mannequins :");
            for (Level level : Level.values()) {
                double rate = IntStream.range(0, 200).parallel().mapToDouble(i -> {
                    Random random = new Random(i);
                    List<Contender> heroes = contenders(tier, random);
                    ArenaTeam mine = team(heroes, random);
                    Map<Integer, Map<Skill, Source>> usable = new TreeMap<>();
                    heroes.forEach(h -> usable.put(h.num(), h.skills()));
                    return matchmaker.chance(mine.fighters(), matchmaker.dummies(mine, level, usable), 100, i);
                }).average().orElse(0);
                line.append(String.format(" %s %.0f %%", level.id(), 100 * rate));
            }
            System.out.println(line);
        }
    }
}
