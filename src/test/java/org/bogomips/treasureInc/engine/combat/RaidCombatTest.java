package org.bogomips.treasureInc.engine.combat;

import org.bogomips.treasureInc.engine.combat.RaidCombat.Event;
import org.bogomips.treasureInc.engine.combat.RaidCombat.Result;
import org.bogomips.treasureInc.engine.item.Equipment.Skill;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class RaidCombatTest {

    /** A generator whose percent rolls are always the same: 99 never succeeds, 0 always does. */
    private static Random rolling(int percentRoll) {
        return new Random(7) {
            @Override
            public int nextInt(int bound) {
                return bound == 100 ? percentRoll : super.nextInt(bound);
            }
        };
    }

    private static final Random UNLUCKY = rolling(99);

    /** A boss of 1000 life and 20 attack, without defense, attacking every 2 s, charging every 4th attack. */
    private static Boss boss(int hp, int attack) {
        return new Boss("test", "Test", hp, attack, 0, 2000, 4, 150, 1500, 30, 140, 125);
    }

    private static List<Event> of(Result result, String type) {
        return result.events().stream().filter(e -> e.type().equals(type)).toList();
    }

    // level 20 characters: rank B in uncommon equipment, rank B in rare equipment, rank C in common equipment
    private static final Fighter B20_UNCOMMON = Fighter.of(50, 33, 19, 37, Set.of());
    private static final Fighter B20_RARE = Fighter.of(62, 51, 25, 55, Set.of());
    private static final Fighter C20_COMMON = Fighter.of(30, 20, 12, 15, Set.of());

    @Test
    void fulbubulgIsMadeForThreeCharactersOfLevelTwenty() {
        Boss fulbubulg = Boss.of(Boss.FULBUBULG, 2, 3);
        assertEquals("fulbubulg", fulbubulg.kind());
        assertEquals(7072, fulbubulg.hp());
        assertEquals(54, fulbubulg.attack());
        assertEquals(40, fulbubulg.defense());
        assertEquals(2 * fulbubulg.hp(), Boss.of(Boss.FULBUBULG, 2, 6).hp(), "a bigger party meets a stronger boss");
        assertTrue(Boss.exists("fulbubulg"));
        assertFalse(Boss.exists("troll"), "the troll of the expeditions is not a boss");
        assertThrows(IllegalArgumentException.class, () -> Boss.of("smaug", 2, 3));
    }

    @Test
    void aGoodPartyOfLevelTwentyWinsAndAWeakOneLoses() {
        Boss fulbubulg = Boss.of(Boss.FULBUBULG, 2, 3);
        Random random = new Random(42);
        int rare = 0;
        int uncommon = 0;
        int common = 0;
        for (int i = 0; i < 300; i++) {
            rare += RaidCombat.fight(List.of(B20_RARE, B20_RARE, B20_RARE), fulbubulg, random).win() ? 1 : 0;
            uncommon += RaidCombat.fight(List.of(B20_UNCOMMON, B20_UNCOMMON, B20_UNCOMMON), fulbubulg, random).win()
                    ? 1 : 0;
            common += RaidCombat.fight(List.of(C20_COMMON, C20_COMMON, C20_COMMON), fulbubulg, random).win() ? 1 : 0;
        }
        assertTrue(rare > 270, "rank B in rare equipment nearly always wins: " + rare);
        assertTrue(uncommon > 30 && uncommon < 200, "rank B in uncommon equipment sometimes wins: " + uncommon);
        assertTrue(common < 10, "rank C in common equipment loses: " + common);
    }

    @Test
    void thePartyWinsWhenTheBossDies() {
        Fighter strong = Fighter.of(100, 50, 0, 0, Set.of());
        Result r = RaidCombat.fight(List.of(strong, strong, strong), boss(500, 5), UNLUCKY);
        assertTrue(r.win());
        assertEquals(0, r.bossHp());
        assertEquals(3, r.standing());
        assertEquals(3, r.party().size());
        Event last = r.events().get(r.events().size() - 1);
        assertEquals(0, last.bossHp());
        assertEquals(RaidCombat.CHARACTER, last.by());
    }

    @Test
    void theBossHitsOneCharacterAtATimeAndChargesItsBlowEveryFourAttacks() {
        Fighter tank = Fighter.of(0, 200, 0, 0, Set.of());
        Result r = RaidCombat.fight(List.of(tank, tank, tank), boss(100_000, 20), UNLUCKY);
        List<Event> charges = of(r, Event.CHARGE);
        List<Event> smashes = of(r, Event.SMASH);
        assertFalse(charges.isEmpty());
        assertTrue(charges.size() - smashes.size() <= 1, "every charged blow falls, unless the fight ends first");
        assertEquals(1500, smashes.get(0).time() - charges.get(0).time(), "the blow falls once charged");

        // three ordinary attacks hit one character each, then the blow hits all of them at once
        List<Event> bossHits = r.events().stream().filter(e -> e.by().equals(RaidCombat.BOSS) && e.type().equals(Event.HIT))
                .toList();
        assertEquals(3, bossHits.stream().filter(e -> e.time() < charges.get(0).time()).count());
        List<Event> smashed = bossHits.stream().filter(e -> e.time() == smashes.get(0).time()).toList();
        assertEquals(3, smashed.size());
        assertEquals(List.of(0, 1, 2), smashed.stream().map(Event::hero).toList());
        assertEquals(Combat.damage(30, tank.defense()), smashed.get(0).amount(), "150 % of its attack");
    }

    @Test
    void theBossGetsAngryOnceBelowThirtyPercent() {
        Fighter steady = Fighter.of(20, 200, 0, 0, Set.of());
        Result r = RaidCombat.fight(List.of(steady, steady, steady), boss(3000, 10), UNLUCKY);
        List<Event> rage = of(r, Event.RAGE);
        assertEquals(1, rage.size());
        assertTrue(rage.get(0).bossHp() <= 900);
        int before = r.events().stream().filter(e -> e.time() < rage.get(0).time()).mapToInt(Event::bossHp).min()
                .orElseThrow();
        assertTrue(before > 900, "not angry before");
    }

    @Test
    void aFallenCharacterIsOutAndThePartyLosesWhenAllFell() {
        Fighter weak = Fighter.of(0, 0, 0, 0, Set.of());
        Result r = RaidCombat.fight(List.of(weak, weak, weak), boss(100_000, 50), UNLUCKY);
        assertFalse(r.win());
        assertEquals(0, r.standing());
        List<Event> down = of(r, Event.DOWN);
        assertEquals(3, down.size(), "each character falls once");
        for (Event fall : down) {
            assertTrue(r.events().stream().noneMatch(e -> e.hero() == fall.hero() && e.time() > fall.time()),
                    "nothing happens to a fallen character");
        }
    }

    @Test
    void aWarCryWeakensTheBossForTheWholeParty() {
        Fighter crier = Fighter.of(0, 0, 0, 0, Set.of(Skill.WAR_CRY));
        Fighter other = Fighter.of(0, 0, 0, 0, Set.of());
        Result r = RaidCombat.fight(List.of(crier, other), boss(100_000, 40), UNLUCKY);
        Event first = r.events().stream().filter(e -> e.by().equals(RaidCombat.BOSS) && e.type().equals(Event.HIT))
                .findFirst().orElseThrow();
        assertEquals(30, first.amount(), "75 % of 40 on whoever is hit");
    }

    @Test
    void theEventsNameTheCharacterTheyConcern() {
        Result r = RaidCombat.fight(List.of(B20_RARE, B20_UNCOMMON, C20_COMMON), Boss.of(Boss.FULBUBULG, 2, 3),
                new Random(3));
        for (Event e : r.events()) {
            if (e.type().equals(Event.CHARGE) || e.type().equals(Event.SMASH) || e.type().equals(Event.RAGE)) {
                assertEquals(-1, e.hero());
                assertFalse(e.toMap().containsKey("hero"));
            } else {
                assertTrue(e.hero() >= 0 && e.hero() < 3, e.toString());
                assertEquals(e.hero(), e.toMap().get("hero"));
            }
        }
        assertThrows(IllegalArgumentException.class, () -> RaidCombat.fight(List.of(), boss(10, 1), UNLUCKY));
    }
}
