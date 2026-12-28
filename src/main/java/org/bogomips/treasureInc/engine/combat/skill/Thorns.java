package org.bogomips.treasureInc.engine.combat.skill;

import org.bogomips.treasureInc.engine.combat.Combatant.Blow;
import org.bogomips.treasureInc.engine.combat.Fighter;
import org.bogomips.treasureInc.engine.combat.Hero;
import org.bogomips.treasureInc.engine.item.Equipment.Skill.Family;

/** Gives a part of the damage received back to the attacker (1 at least). */
final class Thorns extends SkillEffect {

    private final int percent = total("percent");

    Thorns(Fighter fighter) {
        super(fighter, Family.THORNS);
    }

    @Override
    public void afterHit(Hero hero, Blow blow, int damage) {
        if (percent > 0) {
            blow.by().suffer(Math.max(1, Math.round(damage * percent / 100f)), hero, family());
        }
    }
}
