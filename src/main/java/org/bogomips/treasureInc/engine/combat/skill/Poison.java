package org.bogomips.treasureInc.engine.combat.skill;

import org.bogomips.treasureInc.engine.combat.Combatant;
import org.bogomips.treasureInc.engine.combat.Fighter;
import org.bogomips.treasureInc.engine.combat.Hero;
import org.bogomips.treasureInc.engine.item.Equipment.Skill.Family;

/**
 * From time to time, an attack poisons the enemy: it loses life each second, whatever its defense. Some attacks may
 * also do it by chance ("chance", 0 for an item).
 */
final class Poison extends SkillEffect {

    private final int everyMs = value("everyMs");
    private final int durationMs = value("durationMs");
    private final int tickMs = value("tickMs");
    private final int percent = value("percent");
    private final int chance = value("chance");
    private int next;
    private Combatant victim;
    private int until;
    private int nextTick;

    Poison(Fighter fighter) {
        super(fighter, Family.POISON);
    }

    @Override
    public void afterAttack(Hero hero, Combatant target) {
        int time = hero.fight().time();
        if (time >= next) {
            next = time + everyMs;
        } else if (chance == 0 || !hero.fight().roll(chance)) {
            return;
        }
        victim = target;
        until = time + durationMs;
        nextTick = time + tickMs;
        hero.fight().used(hero, family());
    }

    @Override
    public void harmOverTime(Hero hero) {
        int time = hero.fight().time();
        if (victim != null && victim.alive() && time <= until && time >= nextTick) {
            nextTick += tickMs;
            victim.suffer(Math.max(1, Math.round(hero.fighter().attack() * percent / 100f)), hero, family());
        }
    }
}
