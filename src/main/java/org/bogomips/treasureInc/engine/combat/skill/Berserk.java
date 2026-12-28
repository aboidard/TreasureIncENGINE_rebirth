package org.bogomips.treasureInc.engine.combat.skill;

import org.bogomips.treasureInc.engine.combat.Fighter;
import org.bogomips.treasureInc.engine.combat.Hero;
import org.bogomips.treasureInc.engine.item.Equipment.Skill.Family;

/** When its life is low: attacks faster, for a while. Once a fight. */
final class Berserk extends SkillEffect {

    private final int lifePercent = value("lifePercent");
    private final int speedPercent = value("speedPercent");
    private final int durationMs = value("durationMs");
    private boolean used;
    private int until;

    Berserk(Fighter fighter) {
        super(fighter, Family.BERSERK);
    }

    @Override
    public void onWounded(Hero hero) {
        if (!used && hero.hasAtMost(lifePercent)) {
            used = true;
            until = hero.fight().time() + durationMs;
            hero.fight().used(hero, family());
        }
    }

    @Override
    public int attackInterval(Hero hero, int interval) {
        return hero.fight().time() < until ? interval * 100 / speedPercent : interval;
    }
}
