package org.bogomips.treasureInc.engine.combat.skill;

import org.bogomips.treasureInc.engine.combat.Combatant;
import org.bogomips.treasureInc.engine.combat.Fighter;
import org.bogomips.treasureInc.engine.combat.Hero;
import org.bogomips.treasureInc.engine.item.Equipment.Skill.Family;

/** When the fight starts: a strong attack, on an enemy of the back row when there is one. */
final class Ambush extends SkillEffect {

    private final int damagePercent = value("damagePercent");

    Ambush(Fighter fighter) {
        super(fighter, Family.AMBUSH);
    }

    @Override
    public void beforeAttacks(Hero hero) {
        Combatant target = hero.fight().target(hero, true);
        if (target != null) {
            hero.hit(target, damagePercent, family(), false);
        }
    }
}
