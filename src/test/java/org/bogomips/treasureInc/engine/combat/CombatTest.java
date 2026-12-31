package org.bogomips.treasureInc.engine.combat;

import org.bogomips.treasureInc.engine.combat.Combat.Event;
import org.bogomips.treasureInc.engine.combat.Combat.Result;
import org.bogomips.treasureInc.engine.item.Equipment.Skill;
import org.bogomips.treasureInc.engine.item.Equipment.Skill.Family;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class CombatTest {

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

    private static Fighter fighter(Skill... skills) {
        return Fighter.of(7, 5, 5, 0, skills.length == 0 ? Set.of() : EnumSet.copyOf(Arrays.asList(skills)));
    }

    /** Average on everything, attacking every 2 seconds. */
    private static Monster monster(int hp, int attack) {
        return new Monster("goblin", "Gobelin", false, hp, attack, 0, 2000);
    }

    private static List<Event> of(Result result, Family skill) {
        return result.events().stream().filter(e -> e.skill() == skill).toList();
    }

    // ---- the fighter

    @Test
    void theStatsMakeTheFighter() {
        Fighter none = Fighter.of(0, 0, 0, 0, Set.of());
        assertEquals(60, none.maxHp());
        assertEquals(6, none.attack());
        assertEquals(0, none.defense());
        assertEquals(2000, none.interval());
        assertEquals(5, none.critChance());
        assertEquals(0, none.dodgeChance());

        Fighter some = Fighter.of(10, 5, 20, 30, Set.of());
        assertEquals(100, some.maxHp());
        assertEquals(26, some.attack());
        assertEquals(5, some.defense());
        assertEquals(1000, some.interval(), "20 points of agility: twice as fast");
        assertEquals(20, some.critChance());
        assertEquals(50, Fighter.of(0, 0, 0, 500, Set.of()).critChance(), "the luck has a limit");
        assertEquals(400, Fighter.of(0, 0, 5000, 0, Set.of()).interval(), "and so has the speed");
    }

    @Test
    void thePassiveSkillsLastForTheWholeExpedition() {
        Fighter plain = Fighter.of(10, 5, 20, 30, Set.of());
        // the skills of the character: +2 % of life, attack, defense and speed, +5 points of critical, 10 % to dodge
        assertEquals(102, Fighter.of(10, 5, 20, 30, Set.of(Skill.TOUGH_1)).maxHp());
        assertEquals(27, Fighter.of(10, 5, 20, 30, Set.of(Skill.SHARP_1)).attack());
        assertEquals(5, Fighter.of(10, 5, 20, 30, Set.of(Skill.THICK_SKIN_1)).defense());
        assertEquals(980, Fighter.of(10, 5, 20, 30, Set.of(Skill.SWIFT_1)).interval());
        assertEquals(25, Fighter.of(10, 5, 20, 30, Set.of(Skill.KEEN_EYE_1)).critChance());
        assertEquals(10, Fighter.of(10, 5, 20, 30, Set.of(Skill.DODGE_1)).dodgeChance());
        assertEquals(plain.maxHp(), Fighter.of(10, 5, 20, 30, Set.of(Skill.FINISH_HIM_1)).maxHp());
    }

    @Test
    void theSkillsOfTheItemsAreSmallerAndAddUp() {
        // each worn item adds +1 % of life, +1 point of critical, 2 % to dodge
        Fighter two = Fighter.of(10, 100, 20, 30, Set.of(), List.of(Set.of(Skill.TOUGH_1, Skill.DODGE_1),
                Set.of(Skill.TOUGH_1, Skill.KEEN_EYE_1, Skill.DODGE_1), Set.of(Skill.SHARP_1)));
        assertEquals(Fighter.of(10, 100, 20, 30, Set.of()).maxHp() * 102 / 100, two.maxHp());
        assertEquals(4, two.dodgeChance());
        assertEquals(21, two.critChance());
        assertTrue(two.has(Family.SHARP));
        // the character counts once, and its items come on top of it
        Fighter both = Fighter.of(10, 100, 20, 30, Set.of(Skill.DODGE_1), List.of(Set.of(Skill.DODGE_1)));
        assertEquals(12, both.dodgeChance());
        assertEquals(7, Fighter.of(0, 0, 0, 0, Set.of(Skill.THORNS_1), List.of(Set.of(Skill.THORNS_1)))
                .stacked(Family.THORNS, "percent"));
        // an active skill uses the numbers of the character, else those of its items
        assertEquals(20, Fighter.of(0, 0, 0, 0, Set.of(Skill.FINISH_HIM_1), List.of(Set.of(Skill.FINISH_HIM_1)))
                .value(Family.FINISH_HIM, "lifePercent"));
        assertEquals(10, Fighter.of(0, 0, 0, 0, Set.of(), List.of(Set.of(Skill.FINISH_HIM_1)))
                .value(Family.FINISH_HIM, "lifePercent"));
        // a number an item does not set itself is the one of the character
        assertEquals(8000, Fighter.of(0, 0, 0, 0, Set.of(), List.of(Set.of(Skill.SHIELD_BASH_1)))
                .value(Family.SHIELD_BASH, "cooldownMs"));
        // the character itself, not its items, also poisons on some of its attacks
        assertEquals(25, Fighter.of(0, 0, 0, 0, Set.of(Skill.POISON_1)).value(Family.POISON, "chance"));
        assertEquals(0, Fighter.of(0, 0, 0, 0, Set.of(), List.of(Set.of(Skill.POISON_1))).value(Family.POISON, "chance"));
    }

    @Test
    void thereAreThirteenActiveAndTenPassiveSkillsWhoseIdsNeverChange() {
        // the id of a level is its family and its number; the events of the fights carry the id of the family
        assertEquals(List.of("finish_him_1", "engagement_1", "second_wind_1", "berserk_1", "riposte_1", "shield_bash_1",
                        "double_strike_1", "ambush_1", "poison_1", "last_stand_1", "war_cry_1", "drain_1",
                        "healing_aura_1"),
                Arrays.stream(Skill.values()).filter(s -> s.type() == Skill.Type.ACTIVE).map(Skill::id).toList());
        assertEquals(List.of("tough_1", "sharp_1", "swift_1", "thick_skin_1", "keen_eye_1", "demolisher_1",
                        "regeneration_1", "thorns_1", "looter_1", "dodge_1"),
                Arrays.stream(Skill.values()).filter(s -> s.type() == Skill.Type.PASSIVE).map(Skill::id).toList());
        assertEquals(List.of("finish_him", "engagement", "second_wind", "berserk", "riposte", "shield_bash",
                        "double_strike", "ambush", "poison", "last_stand", "war_cry", "drain", "healing_aura"),
                Arrays.stream(Family.values()).filter(f -> f.type() == Skill.Type.ACTIVE).map(Family::id).toList());
        assertSame(Skill.FINISH_HIM_1, Skill.fromId("finish_him_1"));
        // an id without a level is the first one: the items and the characters stored before the levels say so
        assertSame(Skill.FINISH_HIM_1, Skill.fromId("finish_him"));
        assertNull(Skill.fromId("finish_him_2"), "no second level yet");
        assertNull(Skill.fromId("breakable"), "a skill the game dropped is ignored");
        assertNull(Skill.fromId("nothing"));
        assertNull(Skill.fromId(null));
        for (Skill skill : Skill.values()) {
            assertEquals(1, skill.level(), "for now there is one level of each skill");
            assertSame(skill, Skill.of(skill.family(), 1));
            assertSame(skill, skill.family().first());
        }
    }

    @Test
    void theNumbersOfASkillAreThoseOfItsLevel() {
        assertEquals(10, Skill.RIPOSTE_1.value("chance"));
        assertEquals(5, Skill.THORNS_1.value("percent"));
        assertEquals(2, Skill.THORNS_1.itemValue("percent"));
        assertEquals(2, Skill.DRAIN_1.value("percent"));
        assertThrows(IllegalArgumentException.class, () -> Skill.RIPOSTE_1.value("every"));
        Fighter fighter = Fighter.of(10, 5, 20, 30, Set.of(Skill.RIPOSTE_1));
        assertTrue(fighter.has(Family.RIPOSTE));
        assertFalse(fighter.has(Family.THORNS));
        assertSame(Skill.RIPOSTE_1, fighter.skill(Family.RIPOSTE));
        assertEquals(10, fighter.value(Family.RIPOSTE, "chance"));
    }

    // ---- the fight

    @Test
    void theFightGoesOnUntilOneDies() {
        Fighter fighter = fighter();
        Result won = Combat.fight(fighter, fighter.maxHp(), monster(60, 5), true, UNLUCKY);
        assertTrue(won.win());
        assertEquals(fighter.maxHp(), won.hpStart());
        assertTrue(won.hpEnd() > 0 && won.hpEnd() < fighter.maxHp());
        Event last = won.events().get(won.events().size() - 1);
        assertEquals(0, last.monsterHp());
        assertEquals(won.hpEnd(), last.hp());
        assertEquals(won.duration(), last.time());
        // 20 of damage every 1600 ms: 3 hits
        assertEquals(4800, won.duration());

        int time = 0;
        int hp = fighter.maxHp();
        int monsterHp = 60;
        for (Event event : won.events()) {
            assertTrue(event.time() >= time, "the events are in the order of the time");
            time = event.time();
            assertEquals(Event.HIT, event.type());
            if (Combat.CHARACTER.equals(event.by())) {
                monsterHp -= event.amount();
            } else {
                hp -= event.amount();
            }
            assertEquals(hp, event.hp());
            assertEquals(monsterHp, event.monsterHp());
        }

        Result lost = Combat.fight(fighter, 10, monster(500, 30), true, UNLUCKY);
        assertFalse(lost.win());
        assertEquals(10, lost.hpStart());
        assertEquals(0, lost.hpEnd());
        assertEquals(0, lost.events().get(lost.events().size() - 1).hp());
    }

    @Test
    void theDefenseWeakensTheHits() {
        assertEquals(20, Combat.damage(20, 0));
        assertEquals(10, Combat.damage(20, 33.4), 1);
        assertEquals(1, Combat.damage(1, 1000), "a hit always hurts");
    }

    @Test
    void aLuckyHitIsCritical() {
        Result result = Combat.fight(fighter(), 100, monster(60, 5), true, rolling(0));
        Event first = result.events().get(0);
        assertTrue(first.critical());
        assertEquals(30, first.amount());
    }

    @Test
    void aFightThatNeverEndsIsLost() {
        Result result = Combat.fight(Fighter.of(0, 0, 0, 0, Set.of()), 60, new Monster("golem", "Golem", false,
                1_000_000, 1, 0, 100_000), true, UNLUCKY);
        assertFalse(result.win());
        assertEquals(Combat.MAX_DURATION, result.duration());
    }

    // ---- the active skills

    @Test
    void finishHimIsACriticalHitOnAnEnemyAlmostDead() {
        // 20 of damage a hit: after 5 hits the monster has 5 of its 105 points left, less than 10 %
        Result result = Combat.fight(fighter(Skill.FINISH_HIM_1), 100, monster(105, 1), true, UNLUCKY);
        List<Event> finish = of(result, Family.FINISH_HIM);
        assertEquals(1, finish.size());
        assertTrue(finish.get(0).critical());
        assertEquals(0, finish.get(0).monsterHp());

        // against a monster with more life left, the hit does twice the damage, once
        Result strong = Combat.fight(fighter(Skill.FINISH_HIM_1), 100,
                new Monster("golem", "Golem", false, 1000, 1, 0, 2000), true, UNLUCKY);
        finish = of(strong, Family.FINISH_HIM);
        assertEquals(1, finish.size());
        assertEquals(40, finish.get(0).amount());
        assertTrue(finish.get(0).monsterHp() + 40 < 200, "used below 20 % of 1000");

        // an item does it below 10 % and for 150 % of the damage
        Fighter worn = Fighter.of(7, 5, 5, 0, Set.of(), List.of(Set.of(Skill.FINISH_HIM_1)));
        Result item = Combat.fight(worn, 100, new Monster("golem", "Golem", false, 1000, 1, 0, 2000), true, UNLUCKY);
        finish = of(item, Family.FINISH_HIM);
        assertEquals(1, finish.size());
        assertEquals(30, finish.get(0).amount());
        assertTrue(finish.get(0).monsterHp() + 30 < 100, "used below 10 % of 1000");
    }

    @Test
    void engagementRaisesTheDefenseWhenTheFightStarts() {
        Fighter fighter = Fighter.of(0, 20, 0, 0, Set.of(Skill.ENGAGEMENT_1));
        Result result = Combat.fight(fighter, fighter.maxHp(), monster(10_000, 100), true, UNLUCKY);
        assertEquals(Family.ENGAGEMENT, result.events().get(0).skill());
        assertEquals(0, result.events().get(0).time());
        List<Event> received = result.events().stream().filter(e -> Combat.MONSTER.equals(e.by())).toList();
        // defense 20, 22 while engaged: 100 / 1.66 then 100 / 1.6
        assertEquals(60, received.get(0).amount());
        assertEquals(60, received.get(1).amount());
        assertEquals(63, received.get(2).amount(), "5 seconds later the defense is back to normal");

        // an item gives +5 % of defense: 100 / 1.63
        Fighter worn = Fighter.of(0, 20, 0, 0, Set.of(), List.of(Set.of(Skill.ENGAGEMENT_1)));
        Result item = Combat.fight(worn, worn.maxHp(), monster(10_000, 100), true, UNLUCKY);
        assertEquals(61, item.events().stream().filter(e -> Combat.MONSTER.equals(e.by())).toList().get(0).amount());
    }

    @Test
    void theOpeningSkillsComeFirst() {
        Result result = Combat.fight(fighter(Skill.WAR_CRY_1, Skill.AMBUSH_1), 100, monster(1000, 20), true, UNLUCKY);
        assertEquals(Family.WAR_CRY, result.events().get(0).skill());
        Event ambush = result.events().get(1);
        assertEquals(Family.AMBUSH, ambush.skill());
        assertEquals(0, ambush.time());
        assertEquals(30, ambush.amount(), "150 % of 20");
        List<Event> received = result.events().stream().filter(e -> Combat.MONSTER.equals(e.by())).toList();
        // defense 5: 20 / 1.15, and 18 / 1.15 for 6 seconds (-10 % of the attack)
        assertEquals(16, received.get(0).amount());
        assertEquals(16, received.get(1).amount());
        assertEquals(17, received.get(2).amount());
    }

    @Test
    void aWoundedCharacterUsesItsSkills() {
        Fighter fighter = fighter(Skill.SECOND_WIND_1, Skill.BERSERK_1);
        Result result = Combat.fight(fighter, fighter.maxHp(), monster(2000, 30), true, UNLUCKY);
        assertEquals(1, of(result, Family.BERSERK).size());
        Event berserk = of(result, Family.BERSERK).get(0);
        assertTrue(berserk.hp() * 2 <= fighter.maxHp());
        List<Event> heals = of(result, Family.SECOND_WIND);
        assertEquals(1, heals.size());
        assertEquals(Event.HEAL, heals.get(0).type());
        assertEquals(25, heals.get(0).amount(), "a quarter of 100");
        // while berserk (+30 % of speed), an attack every 1230 ms instead of 1600
        List<Event> hits = result.events().stream()
                .filter(e -> Combat.CHARACTER.equals(e.by()) && e.time() > berserk.time()).toList();
        assertEquals(1200, hits.get(1).time() - hits.get(0).time(), 100);
    }

    @Test
    void theHealingAuraHealsThreePercentOfTheLifeEveryFifteenSeconds() {
        Fighter fighter = fighter(Skill.HEALING_AURA_1);
        Result result = Combat.fight(fighter, fighter.maxHp(), monster(100_000, 5), true, UNLUCKY);
        List<Event> heals = of(result, Family.HEALING_AURA);
        assertFalse(heals.isEmpty());
        assertEquals(15_000, heals.get(0).time());
        assertEquals(Event.HEAL, heals.get(0).type());
        assertEquals(Math.round(fighter.maxHp() * 3 / 100f), heals.get(0).amount());
        if (heals.size() > 1) {
            assertEquals(15_000, heals.get(1).time() - heals.get(0).time());
        }
    }

    @Test
    void theLastStandSavesTheCharacterOnceAnExpedition() {
        Fighter fighter = fighter(Skill.LAST_STAND_1);
        // the monster dies from the second hit, 1200 ms after the deadly one
        Result saved = Combat.fight(fighter, 10, monster(40, 500), true, UNLUCKY);
        assertTrue(saved.win());
        assertTrue(saved.lastStandUsed());
        assertEquals(1, saved.hpEnd());
        assertEquals(1, of(saved, Family.LAST_STAND).stream().filter(e -> Event.SKILL.equals(e.type())).count());

        Result dead = Combat.fight(fighter, 10, monster(40, 500), false, UNLUCKY);
        assertFalse(dead.win());
        assertFalse(dead.lastStandUsed());

        Result untouched = Combat.fight(fighter, 100, monster(20, 1), true, UNLUCKY);
        assertFalse(untouched.lastStandUsed());

        // nothing hurts for 6 seconds, then the next hit kills
        Result later = Combat.fight(fighter, 10, monster(1000, 500), true, UNLUCKY);
        assertFalse(later.win());
        assertTrue(later.lastStandUsed());
        assertEquals(8000, later.duration());
    }

    @Test
    void theOtherSkillsAreUsedByThemselves() {
        // a sturdy fighter: the drain heals little now, it must live through the whole fight on its own
        Fighter fighter = Fighter.of(7, 30, 5, 0, EnumSet.of(Skill.DOUBLE_STRIKE_1, Skill.SHIELD_BASH_1, Skill.POISON_1, Skill.DRAIN_1, Skill.THORNS_1));
        Result result = Combat.fight(fighter, fighter.maxHp(), monster(2000, 2), true, UNLUCKY);
        assertTrue(result.win());
        // the fourth attack hits twice
        List<Event> attacks = result.events().stream()
                .filter(e -> Combat.CHARACTER.equals(e.by()) && Event.HIT.equals(e.type())
                        && e.skill() != Family.THORNS && e.skill() != Family.POISON).toList();
        assertEquals(Family.DOUBLE_STRIKE, attacks.get(4).skill());
        assertEquals(attacks.get(3).time(), attacks.get(4).time());
        // the bash only comes with a lucky roll
        assertTrue(of(result, Family.SHIELD_BASH).isEmpty());
        // the poison hurts 5 times, a third of the attack each time
        List<Event> poison = of(result, Family.POISON);
        assertEquals(Event.SKILL, poison.get(0).type());
        for (int i = 1; i <= 5; i++) {
            assertEquals(Event.HIT, poison.get(i).type());
            assertEquals(6, poison.get(i).amount());
            assertEquals(poison.get(0).time() + 1000 * i, poison.get(i).time());
        }
        assertEquals(Event.SKILL, poison.get(6).type());
        assertEquals(poison.get(0).time() + 10_000, poison.get(6).time(), 1600);
        // the drain gives back 2 % of the damage of its hit (1 at least)
        List<Event> drain = of(result, Family.DRAIN);
        assertEquals(Event.HIT, drain.get(0).type());
        assertEquals(Event.HEAL, drain.get(1).type());
        assertTrue(drain.get(1).amount() > 0 && drain.get(1).amount() <= drain.get(0).amount());
        // the thorns give back 5 % of each hit received, at least 1
        assertFalse(of(result, Family.THORNS).isEmpty());
        of(result, Family.THORNS).forEach(e -> assertTrue(e.amount() >= 1 && e.amount() <= 2));
    }

    @Test
    void theSkillsOfTheCharacterAlsoSetOffByChance() {
        // lucky rolls: the bash comes with the first attack, then not again before 8 seconds
        Fighter own = fighter(Skill.SHIELD_BASH_1, Skill.POISON_1);
        Result lucky = Combat.fight(own, 100, monster(2000, 1), true, rolling(0));
        List<Event> bashes = of(lucky, Family.SHIELD_BASH);
        assertEquals(own.interval(), bashes.get(0).time());
        assertTrue(bashes.get(1).time() - bashes.get(0).time() >= Skill.SHIELD_BASH_1.value("cooldownMs"));
        assertTrue(of(lucky, Family.POISON).stream().anyMatch(e -> Event.HIT.equals(e.type())));
        // a worn item sets off the bash in the same way
        Fighter worn = Fighter.of(7, 5, 5, 0, Set.of(), List.of(Set.of(Skill.SHIELD_BASH_1)));
        Result item = Combat.fight(worn, 100, monster(2000, 1), true, rolling(0));
        assertEquals(worn.interval(), of(item, Family.SHIELD_BASH).get(0).time());
    }

    @Test
    void theChancesOfDodgeAndRiposte() {
        Result lucky = Combat.fight(fighter(Skill.DODGE_1, Skill.RIPOSTE_1), 100, monster(200, 50), true, rolling(0));
        assertTrue(lucky.events().stream().noneMatch(e -> Combat.MONSTER.equals(e.by())), "every hit is dodged");
        assertFalse(of(lucky, Family.DODGE).isEmpty());
        assertEquals(100, lucky.hpEnd());

        Result unlucky = Combat.fight(fighter(Skill.DODGE_1, Skill.RIPOSTE_1), 100, monster(200, 5), true, UNLUCKY);
        assertTrue(of(unlucky, Family.DODGE).isEmpty());
        assertTrue(of(unlucky, Family.RIPOSTE).isEmpty());
    }

    // ---- the monsters

    @Test
    void theMonstersGrowWithTheLocationAndTheFloor() {
        Monster.Kind goblin = Monster.KINDS.stream().filter(k -> k.id().equals("goblin")).findFirst().orElseThrow();
        Monster first = Monster.of(goblin, 1, 1, false);
        assertEquals(26, first.hp());
        assertEquals(6, first.attack());
        assertEquals(1, first.defense());
        assertEquals(1800, first.interval());
        assertEquals("Gobelin chapardeur", first.name());
        assertFalse(first.guardian());

        assertEquals(100, Monster.scale(1, 1));
        assertEquals(112, Monster.scale(1, 2));
        assertEquals(800, Monster.scale(2, 1));
        assertEquals(6000, Monster.scale(3, 1));
        assertEquals(12480, Monster.scale(3, 10));
        assertEquals(9500, Monster.scale(4, 1));
        // a level above the last one known grows as the last one did
        assertEquals(15041, Monster.scale(5, 1));
        Monster deep = Monster.of(goblin, 3, 10, false);
        assertEquals(3245, deep.hp());
        assertEquals(501, deep.attack());

        Monster guardian = Monster.of(goblin, 1, 1, true);
        assertTrue(guardian.guardian());
        assertEquals(39, guardian.hp());
        assertEquals(7, guardian.attack());
        assertTrue(guardian.name().startsWith("Gobelin chapardeur"));

        assertEquals(10, Monster.KINDS.stream().map(Monster.Kind::id).distinct().count());
        Monster random = Monster.random(2, 3, false, new Random(1));
        assertTrue(Monster.KINDS.stream().anyMatch(k -> k.id().equals(random.kind())));
    }
}
