package org.bogomips.treasureInc.engine.combat.skill;

import org.bogomips.treasureInc.engine.combat.Fighter;
import org.bogomips.treasureInc.engine.combat.Hero;
import org.bogomips.treasureInc.engine.item.Equipment.Skill.Family;

/** When its life is low: recovers a part of it. Once a fight. */
final class SecondWind extends SkillEffect {

    private final int lifePercent = value("lifePercent");
    private final int healPercent = value("healPercent");
    private boolean used;

    SecondWind(Fighter fighter) {
        super(fighter, Family.SECOND_WIND);
    }

    @Override
    public void onWounded(Hero hero) {
        if (!used && hero.hasAtMost(lifePercent)) {
            used = true;
            hero.heal(Math.round(hero.maxHp() * healPercent / 100f), family());
        }
    }
}
