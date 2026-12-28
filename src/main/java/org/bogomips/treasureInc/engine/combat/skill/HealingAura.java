package org.bogomips.treasureInc.engine.combat.skill;

import org.bogomips.treasureInc.engine.combat.Fighter;
import org.bogomips.treasureInc.engine.combat.Hero;
import org.bogomips.treasureInc.engine.item.Equipment.Skill.Family;

/** From time to time: each character standing of the party, itself included, recovers a part of its own highest life. */
final class HealingAura extends SkillEffect {

    private final int everyMs = value("everyMs");
    private final int percent = value("percent");
    private int next = everyMs;

    HealingAura(Fighter fighter) {
        super(fighter, Family.HEALING_AURA);
    }

    @Override
    public void healOverTime(Hero hero) {
        if (hero.fight().time() < next) {
            return;
        }
        next = hero.fight().time() + everyMs;
        for (Hero ally : hero.fight().allies(hero)) {
            if (ally.alive() && ally.hp() < ally.maxHp()) {
                ally.heal(Math.max(1, Math.round(ally.maxHp() * percent / 100f)), family());
            }
        }
    }
}
