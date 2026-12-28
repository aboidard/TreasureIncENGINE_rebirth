package org.bogomips.treasureInc.engine.combat.skill;

import org.bogomips.treasureInc.engine.combat.Combatant;
import org.bogomips.treasureInc.engine.combat.Fighter;
import org.bogomips.treasureInc.engine.combat.Hero;
import org.bogomips.treasureInc.engine.item.Equipment.Skill.Family;

/** One attack out of a few hits twice. */
final class DoubleStrike extends SkillEffect {

    private final int every = value("every");
    private final int percent = value("percent");

    DoubleStrike(Fighter fighter) {
        super(fighter, Family.DOUBLE_STRIKE);
    }

    @Override
    public void afterAttack(Hero hero, Combatant target) {
        if (hero.attacks() % every == 0) {
            hero.hit(target, percent, family(), false);
        }
    }
}
