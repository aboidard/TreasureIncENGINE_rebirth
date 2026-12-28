package org.bogomips.treasureInc.engine.combat;

import org.bogomips.treasureInc.engine.item.Equipment.Skill;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * The fights of the expeditions and of the raids are those they were before the skills became classes of their own:
 * same events, in the same order, drawn from the same random numbers (see {@link Reference}).
 */
class CombatReferenceTest {

    /** Where a skill comes from: the character, one item, or the character and two items that carry it. */
    private static final Map<String, Integer> SOURCES = Map.of("own", 0, "item", 1, "stacked", 2);
    private static final List<String> SOURCE_NAMES = List.of("own", "item", "stacked");

    /** A close fight, one that is lost and a long one. */
    private static final List<Monster> MONSTERS = List.of(
            new Monster("goblin", "Gobelin", false, 420, 42, 12, 1500),
            new Monster("golem", "Golem", true, 3000, 60, 30, 2300),
            new Monster("rat", "Rat", false, 1900, 14, 0, 700));

    private static Fighter fighter(int strength, int constitution, int agility, int luck, Skill skill, String source) {
        return Fighter.of(strength, constitution, agility, luck, SOURCES.get(source) == 1 ? Set.of() : Set.of(skill),
                switch (SOURCES.get(source)) {
                    case 1 -> List.of(Set.of(skill));
                    case 2 -> List.of(Set.of(skill), Set.of(), Set.of(skill));
                    default -> List.<Set<Skill>>of();
                });
    }

    /** Any stats, any skills of its own and any equipment. */
    private static Fighter any(Random random) {
        List<Set<Skill>> worn = new ArrayList<>();
        for (int i = random.nextInt(8); i > 0; i--) {
            worn.add(some(random, 3));
        }
        return Fighter.of(random.nextInt(60), random.nextInt(60), random.nextInt(60), random.nextInt(80),
                some(random, 6), worn);
    }

    private static Set<Skill> some(Random random, int most) {
        Set<Skill> skills = EnumSet.noneOf(Skill.class);
        for (int i = random.nextInt(most + 1); i > 0; i--) {
            skills.add(Skill.values()[random.nextInt(Skill.values().length)]);
        }
        return skills;
    }

    private static String summary(Combat.Result r) {
        return (r.win() ? "won" : "lost") + " " + r.duration() + "ms hp " + r.hpEnd() + " events " + r.events().size()
                + (r.lastStandUsed() ? " lastStand" : "");
    }

    private static String summary(RaidCombat.Result r) {
        return (r.win() ? "won" : "lost") + " " + r.duration() + "ms boss " + r.bossHp() + " standing " + r.standing()
                + " events " + r.events().size();
    }

    @Test
    void theFightsAreThoseOfTheReference() {
        Reference reference = new Reference("combats.txt");
        for (Skill skill : Skill.values()) {
            for (String source : SOURCE_NAMES) {
                for (Monster monster : MONSTERS) {
                    for (int seed = 1; seed <= 4; seed++) {
                        Fighter fighter = fighter(20, 30, 15, 20, skill, source);
                        Combat.Result result = Combat.fight(fighter, seed == 4 ? fighter.maxHp() / 2 : fighter.maxHp(),
                                monster, seed != 3, new Random(seed));
                        reference.add(String.join("/", skill.id(), source, monster.kind(), "" + seed), summary(result),
                                List.of(fighter.toMap(), result.toMap()));
                    }
                }
            }
        }
        for (int i = 1; i <= 400; i++) {
            Random draw = new Random(202_800 + i);
            Fighter fighter = any(draw);
            Monster monster = Monster.random(1 + draw.nextInt(2), 1 + draw.nextInt(10), draw.nextBoolean(), draw);
            Combat.Result result = Combat.fight(fighter, 1 + draw.nextInt(fighter.maxHp()), monster, draw.nextInt(4) > 0,
                    draw);
            // the next draw says that the fight took as many random numbers as before
            reference.add("mixed/" + i, summary(result), List.of(fighter.toMap(), result.toMap(), draw.nextLong()));
        }
        reference.check();
    }

    @Test
    void theRaidsAreThoseOfTheReference() {
        Reference reference = new Reference("raids.txt");
        Boss boss = new Boss("fulbubulg", "Fulbubulg", 5200, 95, 20, 1900, 4, 150, 1500, 30, 140, 125, 12_000, 5_000);
        Boss weak = new Boss("poule_phoque", "Poule-phoque", 2600, 60, 5, 2600, 4, 150, 1500, 30, 120, 110, 0, 0);
        for (Skill skill : Skill.values()) {
            for (String source : SOURCE_NAMES) {
                for (Boss against : List.of(boss, weak)) {
                    for (int seed = 1; seed <= 2; seed++) {
                        List<Fighter> party = List.of(fighter(20, 30, 15, 20, skill, source),
                                Fighter.of(25, 12, 20, 40, Set.of()), fighter(12, 45, 8, 10, skill, source));
                        RaidCombat.Result result = RaidCombat.fight(party, against, new Random(seed));
                        reference.add(String.join("/", skill.id(), source, against.kind(), "" + seed), summary(result),
                                result.toMap());
                    }
                }
            }
        }
        for (int i = 1; i <= 200; i++) {
            Random draw = new Random(122_800 + i);
            List<Fighter> party = new ArrayList<>();
            for (int size = 1 + draw.nextInt(6); size > 0; size--) {
                party.add(any(draw));
            }
            RaidCombat.Result result = RaidCombat.fight(party, i % 2 == 0 ? boss : weak, draw);
            reference.add("mixed/" + i, summary(result), List.of(result.toMap(), draw.nextLong()));
        }
        reference.check();
    }

    /** A few fights in full, to see what changed when a hash differs. */
    @Test
    void theEventsAreThoseOfTheReference() {
        Reference reference = new Reference("events.txt");
        for (Skill skill : Skill.values()) {
            for (String source : SOURCE_NAMES) {
                reference.add("combat/" + skill.id() + "/" + source, Combat.fight(fighter(20, 30, 15, 20, skill, source),
                        250, MONSTERS.get(0), true, new Random(11)).toMap().toString());
            }
            reference.add("raid/" + skill.id(), RaidCombat.fight(List.of(fighter(20, 30, 15, 20, skill, "own"),
                    fighter(20, 30, 15, 20, skill, "item")), new Boss("poule_phoque", "Poule-phoque", 900, 70, 5, 1900, 4,
                    150, 1500, 30, 120, 110, 6000, 2000), new Random(11)).toMap().toString());
        }
        reference.check();
    }
}
