package org.bogomips.treasureInc.engine.combat.skill;

import org.bogomips.treasureInc.engine.combat.Fighter;
import org.bogomips.treasureInc.engine.combat.Hero;
import org.bogomips.treasureInc.engine.item.Equipment.Skill.Family;

/**
 * Of the items: each one may add an item to the chest of an expedition ("chance", see ExpeditionService); a critical
 * hit received may be an ordinary one ("cancelCritChance").
 */
final class LuckCharm extends SkillEffect {

    private final int cancelCritChance = value("cancelCritChance");

    LuckCharm(Fighter fighter) {
        super(fighter, Family.LUCK_CHARM);
    }

    @Override
    public boolean cancelsCritical(Hero hero) {
        return cancelCritChance > 0 && hero.fight().roll(cancelCritChance);
    }
}
