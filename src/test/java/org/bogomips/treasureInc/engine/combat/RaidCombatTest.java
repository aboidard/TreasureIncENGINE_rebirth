package org.bogomips.treasureInc.engine.combat;

import org.bogomips.treasureInc.engine.combat.RaidCombat.Event;
import org.bogomips.treasureInc.engine.combat.RaidCombat.Result;
import org.bogomips.treasureInc.engine.item.Equipment.Skill;
import org.bogomips.treasureInc.engine.item.Equipment.Skill.Family;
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
        return new Boss("test", "Test", hp, attack, 0, 2000, 4, 150, 1500, 30, 140, 125, 0, 0);
    }

    private static List<Event> of(Result result, String type) {
        return result.events().stream().filter(e -> e.type().equals(type)).toList();
    }

    // level 20 characters: rank B in uncommon equipment, rank B in rare equipment, rank C in common equipment
    private static final Fighter B20_UNCOMMON = Fighter.of(50, 33, 19, 37, Set.of());
    private static final Fighter B20_RARE = Fighter.of(62, 51, 25, 55, Set.of());
    private static final Fighter C20_COMMON = Fighter.of(30, 20, 12, 15, Set.of());
    // level 20 characters at the top: rank A in epic equipment, rank S in epic equipment
    private static final Fighter A20_EPIC = Fighter.of(100, 80, 40, 90, Set.of());
    private static final Fighter S20_EPIC = Fighter.of(130, 100, 50, 110, Set.of());

    @Test
    void fulbubulgIsMadeForThreeCharactersOfLevelTwenty() {
        Boss fulbubulg = Boss.of(Boss.FULBUBULG, 3, 3);
        assertEquals("fulbubulg", fulbubulg.kind());
        assertEquals(28283, fulbubulg.hp());
        assertEquals(162, fulbubulg.attack());
        assertEquals(5000, fulbubulg.fetterMs());
        assertEquals(40, fulbubulg.defense());
        assertEquals(2 * fulbubulg.hp(), Boss.of(Boss.FULBUBULG, 3, 6).hp(), "a bigger party meets a stronger boss");
        assertTrue(Boss.exists("fulbubulg"));
        assertFalse(Boss.exists("troll"), "the troll of the expeditions is not a boss");
        assertThrows(IllegalArgumentException.class, () -> Boss.of("smaug", 2, 3));
    }

    @Test
    void onlyTheBestPartiesOfLevelTwentyWin() {
        Boss fulbubulg = Boss.of(Boss.FULBUBULG, 3, 3);
        Random random = new Random(42);
        int best = 0;
        int epic = 0;
        int rare = 0;
        for (int i = 0; i < 300; i++) {
            best += RaidCombat.fight(List.of(S20_EPIC, S20_EPIC, S20_EPIC), fulbubulg, random).win() ? 1 : 0;
            epic += RaidCombat.fight(List.of(A20_EPIC, A20_EPIC, A20_EPIC), fulbubulg, random).win() ? 1 : 0;
            rare += RaidCombat.fight(List.of(B20_RARE, B20_RARE, B20_RARE), fulbubulg, random).win() ? 1 : 0;
        }
        assertTrue(best > 270, "rank S in epic equipment nearly always wins: " + best);
        assertTrue(epic < 30, "rank A in epic equipment nearly always loses: " + epic);
        assertEquals(0, rare, "rank B in rare equipment loses");
    }

    @Test
    void thePoulePhoqueIsACloseFightForAWellEquippedPartyOfLevelFive() {
        Boss boss = Boss.of(Boss.POULE_PHOQUE, 1, 3);
        assertEquals("poule_phoque", boss.kind());
        assertEquals(3380, boss.hp());
        assertEquals(66, boss.attack());
        assertEquals(5, boss.defense());
        // level 5 of rank C, wearing 9 uncommon items (which bring a skill here and there), 9 common ones, or 9 rare ones
        List<Fighter> uncommon = List.of(
                Fighter.of(19, 25, 11, 28, Set.of(), List.of(Set.of(Skill.SECOND_WIND_1))),
                Fighter.of(19, 25, 11, 28, Set.of(), List.of(Set.of(Skill.POISON_1))),
                Fighter.of(19, 25, 11, 28, Set.of(), List.of(Set.of(Skill.BERSERK_1))));
        Fighter common = Fighter.of(10, 13, 7, 16, Set.of());
        Fighter rare = Fighter.of(30, 43, 17, 48, Set.of());
        Random random = new Random(42);
        int wins = 0;
        int commonWins = 0;
        int rareWins = 0;
        for (int i = 0; i < 300; i++) {
            Result fight = RaidCombat.fight(uncommon, boss, random);
            wins += fight.win() ? 1 : 0;
            assertTrue(of(fight, Event.FETTER).isEmpty(), "it never fetters anyone");
            commonWins += RaidCombat.fight(List.of(common, common, common), boss, random).win() ? 1 : 0;
            rareWins += RaidCombat.fight(List.of(rare, rare, rare), boss, random).win() ? 1 : 0;
        }
        assertTrue(wins > 60 && wins < 240, "a close fight in uncommon equipment: " + wins);
        assertEquals(0, commonWins, "in common equipment they lose");
        assertTrue(rareWins > 270, "in rare equipment they nearly always win: " + rareWins);
    }

    @Test
    void thePoulePhoqueGivesTwiceTheExperience() {
        assertEquals(200, Boss.xpPercent(Boss.POULE_PHOQUE));
        assertEquals(100, Boss.xpPercent(Boss.FULBUBULG));
        assertEquals(100, Boss.xpPercent(null));
    }

    /** A boss of this life and attack that shuts itself in like the crabe-coffre; smashEvery 0: no big blow. */
    private static Boss shelled(int hp, int attack, int smashEvery) {
        return new Boss("test", "Test", hp, attack, 0, 2600, smashEvery, 150, 1500, 0, 125, 115, 0, 0,
                new Boss.Shell(8_000, 11_000, 4_000, 15, 3_000, 150));
    }

    private static List<Event> hitsBy(Result result, String by) {
        return of(result, Event.HIT).stream().filter(e -> e.by().equals(by)).toList();
    }

    @Test
    void theCrabeCoffreShutsItselfInThenComesOutDazed() {
        Fighter hero = Fighter.of(47, 200, 0, 0, Set.of());
        Result r = RaidCombat.fight(List.of(hero, hero), shelled(1_000_000, 10, 0), UNLUCKY);
        List<Event> shells = of(r, Event.SHELL);
        List<Event> unshells = of(r, Event.UNSHELL);
        assertEquals(8_000, shells.get(0).time());
        assertEquals(4_000, shells.get(0).amount(), "the client knows how long it stays in");
        assertEquals(12_000, unshells.get(0).time());
        assertEquals(3_000, unshells.get(0).amount(), "and how long it is dazed");
        assertEquals(23_000, shells.get(1).time(), "11 s after it came out");
        assertEquals(27_000, unshells.get(1).time());
        assertEquals(-1, shells.get(0).hero());
        assertFalse(shells.get(0).toMap().containsKey("hero"));

        // out of its shell 100, in it 15, dazed 150, then 100 again
        assertEquals(100, hero.attack());
        for (Event hit : hitsBy(r, RaidCombat.CHARACTER)) {
            int t = hit.time();
            // the characters hit before the boss acts: on the very moment it shuts itself in or comes out, as before
            int expected = t <= 8_000 ? 100 : t <= 12_000 ? 15 : t < 15_000 ? 150 : t <= 23_000 ? 100 : -1;
            if (expected > 0) {
                assertEquals(expected, hit.amount(), "at " + t);
            }
        }
        assertTrue(hitsBy(r, RaidCombat.BOSS).stream().noneMatch(e -> e.time() >= 8_000 && e.time() < 15_000),
                "no attack in its shell nor dazed");
        assertEquals(15_000, hitsBy(r, RaidCombat.BOSS).stream().mapToInt(Event::time).filter(t -> t > 8_000).min()
                .orElseThrow(), "it attacks as soon as it recovers");
    }

    @Test
    void theShellWeakensThePoisonTooButNeverBelowOne() {
        Fighter poisoner = Fighter.of(47, 200, 0, 0, Set.of(Skill.POISON_1));
        Result r = RaidCombat.fight(List.of(poisoner), shelled(1_000_000, 1, 0), rolling(0));
        List<Event> poison = r.events().stream().filter(e -> e.skill() == Family.POISON && e.type().equals(Event.HIT))
                .toList();
        int open = poison.stream().filter(e -> e.time() < 8_000).mapToInt(Event::amount).max().orElseThrow();
        int closed = poison.stream().filter(e -> e.time() > 8_000 && e.time() < 12_000).mapToInt(Event::amount).max()
                .orElseThrow();
        assertEquals(Math.max(1, Math.round(open * 0.15f)), closed);

        Fighter weak = Fighter.of(0, 200, 0, 0, Set.of());
        Result scratches = RaidCombat.fight(List.of(weak), new Boss("test", "Test", 1_000_000, 1, 1000, 2600, 0, 150,
                1500, 0, 125, 115, 0, 0, new Boss.Shell(8_000, 11_000, 4_000, 15, 3_000, 150)), UNLUCKY);
        assertTrue(hitsBy(scratches, RaidCombat.CHARACTER).stream().allMatch(e -> e.amount() >= 1));
    }

    @Test
    void theCrabeCoffreNeverShutsItselfInWhileItChargesItsBlow() {
        Fighter tank = Fighter.of(0, 500, 0, 0, Set.of());
        int waited = 0;
        for (int smashEvery = 1; smashEvery <= 4; smashEvery++) {
            Result r = RaidCombat.fight(List.of(tank, tank, tank), shelled(1_000_000, 20, smashEvery), UNLUCKY);
            boolean charging = false;
            boolean shut = false;
            for (Event e : r.events()) {
                switch (e.type()) {
                    case Event.CHARGE -> {
                        assertFalse(shut, "it charges nothing in its shell");
                        charging = true;
                    }
                    case Event.SMASH -> charging = false;
                    case Event.SHELL -> {
                        assertFalse(charging, "it waits until its blow fell");
                        shut = true;
                    }
                    case Event.UNSHELL -> shut = false;
                    default -> {
                    }
                }
            }
            waited += of(r, Event.SHELL).get(0).time() > 8_000 ? 1 : 0;
        }
        assertTrue(waited > 0, "one of these fights made it wait");
    }

    @Test
    void theOtherBossesHaveNoShell() {
        for (String kind : List.of(Boss.FULBUBULG, Boss.POULE_PHOQUE)) {
            assertNull(Boss.of(kind, 2, 3).shell());
            assertNull(Boss.loot(kind), "their chests have the chances of the level of the raid");
            Result r = RaidCombat.fight(List.of(S20_EPIC, S20_EPIC, S20_EPIC), Boss.of(kind, 2, 3), new Random(5));
            assertTrue(of(r, Event.SHELL).isEmpty() && of(r, Event.UNSHELL).isEmpty());
        }
        assertNull(Boss.loot(null));
    }

    @Test
    void theCrabeCoffreIsMadeForThreeCharactersOfLevelTwelve() {
        Boss boss = Boss.of(Boss.CRABE_COFFRE, 2, 3);
        assertEquals("crabe_coffre", boss.kind());
        assertEquals(7020, boss.hp());
        assertEquals(88, boss.attack());
        assertEquals(15, boss.defense());
        assertEquals(new Boss.Shell(8_000, 11_000, 4_000, 15, 3_000, 150), boss.shell());
        assertEquals(150, Boss.xpPercent(Boss.CRABE_COFFRE));
        assertEquals(List.of(0, 900, 100, 0, 0), Boss.loot(Boss.CRABE_COFFRE), "uncommon, one out of ten rare");
        // level 12 of rank B, with the average stats of 9 common, uncommon (which bring a skill here and there) or rare
        // items; with random items and all their skills, the real characters of rank B win half of the time
        Fighter common = Fighter.of(23, 26, 10, 20, Set.of());
        List<Fighter> uncommon = List.of(
                Fighter.of(31, 38, 14, 33, Set.of(), List.of(Set.of(Skill.SECOND_WIND_1))),
                Fighter.of(31, 38, 14, 33, Set.of(), List.of(Set.of(Skill.POISON_1))),
                Fighter.of(31, 38, 14, 33, Set.of(), List.of(Set.of(Skill.BERSERK_1))));
        Fighter rare = Fighter.of(43, 56, 20, 52, Set.of());
        Fighter weaker = Fighter.of(23, 29, 15, 33, Set.of());
        Random random = new Random(42);
        int commonWins = 0;
        int uncommonWins = 0;
        int weakerWins = 0;
        int rareWins = 0;
        for (int i = 0; i < 300; i++) {
            weakerWins += RaidCombat.fight(List.of(weaker, weaker, weaker), boss, random).win() ? 1 : 0;
            commonWins += RaidCombat.fight(List.of(common, common, common), boss, random).win() ? 1 : 0;
            uncommonWins += RaidCombat.fight(uncommon, boss, random).win() ? 1 : 0;
            Result fight = RaidCombat.fight(List.of(rare, rare, rare), boss, random);
            rareWins += fight.win() ? 1 : 0;
            assertTrue(of(fight, Event.FETTER).isEmpty(), "it never fetters anyone");
        }
        assertEquals(0, commonWins, "in common equipment they lose");
        assertTrue(uncommonWins > 60 && uncommonWins < 240, "a close fight in uncommon equipment: " + uncommonWins);
        assertTrue(weakerWins < 60, "rank C in uncommon equipment mostly loses: " + weakerWins);
        assertTrue(rareWins > 290, "in rare equipment they nearly always win: " + rareWins);
    }

    @Test
    void theHealingAuraHealsTheWholePartyEveryFifteenSeconds() {
        Boss boss = new Boss("test", "Test", 1_000_000, 40, 0, 2000, 0, 150, 1500, 0, 140, 125, 0, 0);
        Fighter healer = Fighter.of(10, 50, 0, 0, Set.of(Skill.HEALING_AURA_1));
        Fighter ally = Fighter.of(10, 20, 0, 0, Set.of());
        Result result = RaidCombat.fight(List.of(healer, ally), boss, UNLUCKY);
        List<Event> heals = result.events().stream().filter(e -> e.skill() == Family.HEALING_AURA).toList();
        assertFalse(heals.isEmpty());
        assertEquals(15_000, heals.get(0).time());
        assertTrue(heals.stream().anyMatch(e -> e.hero() == 0), "the healer heals itself");
        assertTrue(heals.stream().anyMatch(e -> e.hero() == 1), "and its ally");
        Event onAlly = heals.stream().filter(e -> e.hero() == 1).findFirst().orElseThrow();
        assertEquals(Math.round(ally.maxHp() * 3 / 100f), onAlly.amount(), "3 % of the highest life of the one healed");
    }

    @Test
    void theBossFettersACharacterWhoCannotAttackMeanwhile() {
        Boss fetterer = new Boss("test", "Test", 100_000, 1, 0, 2000, 0, 150, 1500, 0, 140, 125, 10_000, 5_000);
        Fighter hero = Fighter.of(10, 50, 0, 0, Set.of());
        Result r = RaidCombat.fight(List.of(hero), fetterer, UNLUCKY);
        List<Event> fetters = of(r, Event.FETTER);
        assertFalse(fetters.isEmpty());
        Event first = fetters.get(0);
        assertEquals(5_000, first.time(), "the first fetter after half of its delay");
        assertEquals(0, first.hero());
        assertEquals(5_000, first.amount());
        assertEquals(RaidCombat.BOSS, first.by());
        assertTrue(r.events().stream().noneMatch(e -> e.by().equals(RaidCombat.CHARACTER) && e.type().equals(Event.HIT)
                && e.time() > first.time() && e.time() < first.time() + 5_000), "no hit while fettered");
        assertTrue(r.events().stream().anyMatch(e -> e.by().equals(RaidCombat.CHARACTER) && e.type().equals(Event.HIT)
                && e.time() >= first.time() + 5_000 && e.time() < first.time() + 7_100), "it hits again afterwards");
        assertEquals(15_000, fetters.get(1).time());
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
        Fighter crier = Fighter.of(0, 0, 0, 0, Set.of(Skill.WAR_CRY_1));
        Fighter other = Fighter.of(0, 0, 0, 0, Set.of());
        Result r = RaidCombat.fight(List.of(crier, other), boss(100_000, 40), UNLUCKY);
        Event first = r.events().stream().filter(e -> e.by().equals(RaidCombat.BOSS) && e.type().equals(Event.HIT))
                .findFirst().orElseThrow();
        assertEquals(36, first.amount(), "90 % of 40 on whoever is hit");
    }

    @Test
    void theEventsNameTheCharacterTheyConcern() {
        Result r = RaidCombat.fight(List.of(B20_RARE, B20_UNCOMMON, C20_COMMON), Boss.of(Boss.FULBUBULG, 3, 3),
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
