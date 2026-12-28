package org.bogomips.treasureInc.engine.combat.skill;

import org.bogomips.treasureInc.engine.combat.Combatant;
import org.bogomips.treasureInc.engine.combat.Fighter;
import org.bogomips.treasureInc.engine.combat.Hero;
import org.bogomips.treasureInc.engine.item.Equipment.Skill.Family;

/** An enemy whose life is low: a sure critical hit, much stronger. Once a fight. */
final class FinishHim extends SkillEffect {

    private final int lifePercent = value("lifePercent");
    private final int damagePercent = value("damagePercent");
    private boolean used;

    FinishHim(Fighter fighter) {
        super(fighter, Family.FINISH_HIM);
    }

    @Override
    public boolean replacesAttack(Hero hero, Combatant target) {
        if (used || target.hp() * 100L >= (long) target.maxHp() * lifePercent) {
            return false;
        }
        used = true;
        hero.hit(target, damagePercent, family(), true);
        return true;
    }
}
