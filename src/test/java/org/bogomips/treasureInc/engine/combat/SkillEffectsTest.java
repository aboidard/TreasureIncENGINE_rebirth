package org.bogomips.treasureInc.engine.combat;

import org.bogomips.treasureInc.engine.combat.Combat.Event;
import org.bogomips.treasureInc.engine.combat.skill.SkillEffect;
import org.bogomips.treasureInc.engine.item.Equipment.Skill;
import org.bogomips.treasureInc.engine.item.Equipment.Skill.Family;
import org.bogomips.treasureInc.engine.item.SkillValues.Mode;
import org.bogomips.treasureInc.engine.item.SkillValues.Source;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** The numbers of the skills (skills.csv), for each source and each kind of fight, and the class of each family. */
class SkillEffectsTest {

    private static Fighter fighter(Mode mode, Skill skill) {
        return Fighter.of(FighterStats.of(20, 30, 15, 0), Set.of(skill), List.of(), mode);
    }

    private static Combat.Result fight(Mode mode, Skill skill, int defense) {
        return Combat.fight(fighter(mode, skill), 1000, new Monster("rat", "Rat", false, 3000, 40, defense, 1500), true,
                new Random(5));
    }

    @Test
    void everyFamilyHasItsClass() {
        for (Family family : Family.values()) {
            List<SkillEffect> effects = Fighter.of(1, 1, 1, 1, Set.of(family.first())).effects();
            assertEquals(1, effects.size());
            assertSame(family, effects.get(0).family());
            assertEquals(family.id().replace("_", ""), effects.get(0).getClass().getSimpleName().toLowerCase());
        }
    }

    @Test
    void aNumberDependsOnTheSourceAndOnTheKindOfFight() {
        assertEquals(50, Skill.RIPOSTE_1.value(Mode.PVE, Source.CHARACTER, "percent"));
        assertEquals(20, Skill.RIPOSTE_1.value(Mode.PVE, Source.ITEM, "percent"));
        assertEquals(100, Skill.RIPOSTE_1.value(Mode.PVP, Source.CHARACTER, "percent"));
        assertEquals(75, Skill.RIPOSTE_1.value(Mode.PVP, Source.ITEM, "percent"));
        // a number the arena does not set is that of the expeditions
        assertEquals(20, Skill.LOOTER_1.value(Mode.PVP, Source.CHARACTER, "chance"));
        // a number the expeditions do not set is 0: the effect does nothing there
        assertEquals(0, Skill.LOOTER_1.value(Mode.PVE, Source.CHARACTER, "attackPercentPerKill"));
        assertEquals(150, Skill.LOOTER_1.value(Mode.PVP, Source.CHARACTER, "attackPercentPerKill"));
        // a skill only one source can have gives the same numbers to both
        assertEquals(25, Skill.LUCK_CHARM_1.value(Mode.PVE, Source.CHARACTER, "chance"));
        assertEquals(5, Skill.HEALING_AURA_1.value(Mode.PVP, Source.ITEM, "percent"));
        assertThrows(IllegalArgumentException.class, () -> Skill.LOOTER_1.value(Mode.PVP, Source.ITEM, "nothing"));
    }

    @Test
    void thePassiveSkillsAreStrongerAgainstPlayers() {
        assertEquals(306, fighter(Mode.PVE, Skill.TOUGH_1).maxHp());
        assertEquals(366, fighter(Mode.PVP, Skill.TOUGH_1).maxHp());
        assertEquals(62, fighter(Mode.PVP, Skill.SHARP_1).attack());
        assertEquals(22, fighter(Mode.PVP, Skill.DODGE_1).dodgeChance());
        assertEquals(30, fighter(Mode.PVP, Skill.KEEN_EYE_1).critChance());
        FighterStats lucky = FighterStats.of(0, 0, 0, 200);
        assertEquals(50, lucky.crit);
        assertEquals(50, Fighter.of(lucky, Set.of(Skill.KEEN_EYE_1), List.of(), Mode.PVE).critChance());
        assertEquals(75, Fighter.of(FighterStats.of(0, 0, 0, 200), Set.of(Skill.KEEN_EYE_1), List.of(), Mode.PVP)
                .critChance(), "the limit is higher against players");
    }

    @Test
    void someSkillsHaveAnEffectOfTheirOwnAgainstPlayers() {
        // demolisher: 40 % of the defense is ignored
        int hit = Combat.damage(46, 50);
        assertEquals(hit, fight(Mode.PVE, Skill.DEMOLISHER_1, 50).events().get(0).amount());
        assertEquals(Combat.damage(46, 30), fight(Mode.PVP, Skill.DEMOLISHER_1, 50).events().get(0).amount());
        // regeneration: during the fight, every 5 seconds
        assertTrue(fight(Mode.PVE, Skill.REGENERATION_1, 0).events().stream().noneMatch(e -> Event.HEAL.equals(e.type())));
        List<Event> heals = fight(Mode.PVP, Skill.REGENERATION_1, 0).events().stream()
                .filter(e -> Event.HEAL.equals(e.type())).toList();
        assertEquals(List.of(5000, 10_000), heals.stream().map(Event::time).limit(2).toList());
        assertEquals(24, heals.get(1).amount(), "8 % of 300 points of life");
        // keen eye: the critical hits are stronger
        List<Event> crits = fight(Mode.PVP, Skill.KEEN_EYE_1, 0).events().stream().filter(Event::critical).toList();
        assertFalse(crits.isEmpty());
        assertEquals(92, crits.get(0).amount());
    }
}
