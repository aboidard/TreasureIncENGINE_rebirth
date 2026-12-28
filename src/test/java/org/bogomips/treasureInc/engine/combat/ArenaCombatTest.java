package org.bogomips.treasureInc.engine.combat;

import org.bogomips.treasureInc.engine.combat.ArenaCombat.Event;
import org.bogomips.treasureInc.engine.combat.ArenaCombat.Result;
import org.bogomips.treasureInc.engine.combat.ArenaCombat.Rules;
import org.bogomips.treasureInc.engine.item.Equipment.Skill;
import org.bogomips.treasureInc.engine.item.SkillValues.Source;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;

import static org.junit.jupiter.api.Assertions.*;

class ArenaCombatTest {

    private static final Rules RULES = new Rules(200, 45_000);

    private static Fighter hero(Skill... skills) {
        return hero(1, skills);
    }

    private static Fighter hero(double scale, Skill... skills) {
        Map<Skill, Source> chosen = new java.util.EnumMap<>(Skill.class);
        for (Skill skill : skills) {
            chosen.put(skill, Source.CHARACTER);
        }
        return Fighter.pvp(30, 30, 20, 10, scale, chosen);
    }

    private static List<Fighter> team(Fighter hero) {
        return Collections.nCopies(5, hero);
    }

    private static Result fight(List<Fighter> a, List<Fighter> b, long seed) {
        return ArenaCombat.fight(a, b, RULES, new SplittableRandom(seed));
    }

    @Test
    void theLifeOfEveryoneIsDoubledAndTheHitsFallInFrontFirst() {
        Result result = fight(team(hero()), team(hero()), 1);
        assertEquals(2 * hero().maxHp(), result.attackers().get(0).maxHp());
        boolean[] down = new boolean[10];
        for (Event e : result.events()) {
            if (Event.DOWN.equals(e.type())) {
                down[e.target()] = true;
            } else if (Event.HIT.equals(e.type()) && e.target() % 5 >= 2) {
                int side = e.target() / 5 * 5;
                assertTrue(down[side] && down[side + 1], "the back is hit once the front is empty");
            }
        }
        assertFalse(result.timeUp());
    }

    @Test
    void anAmbushReachesTheBackBeforeAnyoneAttacks() {
        Result result = fight(team(hero(Skill.AMBUSH_1)), team(hero()), 2);
        List<Event> first = result.events().stream().filter(e -> e.time() == 0).toList();
        assertEquals(5, first.stream().filter(e -> Event.HIT.equals(e.type())).count());
        assertTrue(first.stream().allMatch(e -> e.target() >= 7));
    }

    @Test
    void theSameSeedGivesTheSameFight() {
        List<Fighter> a = team(hero(Skill.RIPOSTE_1, Skill.POISON_1));
        List<Fighter> b = team(hero(Skill.DODGE_1, Skill.LAST_STAND_1));
        assertEquals(fight(a, b, 5), fight(a, b, 5));
        assertNotEquals(fight(a, b, 5), fight(a, b, 6));
        assertEquals(fight(a, b, 5).win(), ArenaCombat.attackersWin(a, b, RULES, new SplittableRandom(5)),
                "a fight that is not told is the same one");
    }

    /** Hard skins and weak arms: nobody falls in time. */
    private static Fighter tank(int constitution) {
        return Fighter.pvp(0, constitution, 0, 0, 1, Map.of());
    }

    @Test
    void theTimeIsUpAfter45SecondsAndTheTeamThatLostTheSmallestShareWins() {
        Result won = fight(team(tank(300)), team(tank(200)), 3);
        assertTrue(won.timeUp());
        assertEquals(45_000, won.duration());
        assertEquals(share(won.attackers()) > share(won.defenders()), won.win());
        assertTrue(won.win());
        assertFalse(fight(team(tank(200)), team(tank(300)), 3).win());
    }

    private static double share(List<ArenaCombat.HeroEnd> team) {
        return team.stream().mapToInt(ArenaCombat.HeroEnd::hpEnd).sum()
                / (double) team.stream().mapToInt(ArenaCombat.HeroEnd::maxHp).sum();
    }

    @Test
    void theDefenderWinsATie() {
        // too short for anyone to attack: nobody lost anything
        Result result = ArenaCombat.fight(team(hero()), team(hero()), new Rules(200, 500), new SplittableRandom(1));
        assertTrue(result.timeUp());
        assertEquals(1, share(result.attackers()));
        assertEquals(1, share(result.defenders()));
        assertFalse(result.win());
    }

    @Test
    void neitherSideHasAnAdvantage() {
        List<Fighter> team = List.of(hero(Skill.TOUGH_1), hero(Skill.THORNS_1), hero(Skill.POISON_1),
                hero(Skill.AMBUSH_1), hero(Skill.DRAIN_1));
        SplittableRandom random = new SplittableRandom(11);
        int wins = 0;
        for (int i = 0; i < 4000; i++) {
            wins += ArenaCombat.attackersWin(team, team, RULES, random.split()) ? 1 : 0;
        }
        assertEquals(0.5, wins / 4000.0, 0.03);
    }

    @Test
    void aStrongerTeamWinsMoreOften() {
        assertEquals(hero().power() * 1.1, hero(1.1).power(), hero().power() * 0.002, "the scale is that of the power");
        SplittableRandom random = new SplittableRandom(12);
        int wins = 0;
        for (int i = 0; i < 500; i++) {
            wins += ArenaCombat.attackersWin(team(hero(1.1)), team(hero()), RULES, random.split()) ? 1 : 0;
        }
        assertTrue(wins > 350, wins + " wins out of 500");
    }

    @Test
    void everySkillMayBeUsedByBothSides() {
        for (Skill skill : Skill.values()) {
            for (Source source : Source.values()) {
                if (skill == Skill.LUCK_CHARM_1 && source == Source.CHARACTER
                        || skill == Skill.HEALING_AURA_1 && source == Source.ITEM) {
                    continue;
                }
                List<Fighter> team = team(Fighter.pvp(30, 30, 20, 10, 1, Map.of(skill, source)));
                Result result = fight(team, team, 20);
                result.events().forEach(e -> assertTrue(e.hp() >= 0 && e.amount() >= 0, skill + ": " + e));
            }
        }
    }

    @Test
    void thePoisonOfAFallenCharacterGoesOn() {
        List<Fighter> a = team(hero(0.8, Skill.POISON_1));
        boolean seen = false;
        for (int seed = 0; seed < 200 && !seen; seed++) {
            boolean[] down = new boolean[10];
            for (Event e : fight(a, team(hero()), seed).events()) {
                down[e.target()] |= Event.DOWN.equals(e.type());
                seen |= down[e.by()] && Event.HIT.equals(e.type());
            }
        }
        assertTrue(seen);
    }
}
