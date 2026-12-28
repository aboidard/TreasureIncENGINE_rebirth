package org.bogomips.treasureInc.engine.combat.skill;

import org.bogomips.treasureInc.engine.combat.Fighter;
import org.bogomips.treasureInc.engine.combat.Hero;
import org.bogomips.treasureInc.engine.item.Equipment.Skill.Family;

/** When the fight starts: a better defense, for a while. */
final class Engagement extends SkillEffect {

    private final int defensePercent = value("defensePercent");
    private final int durationMs = value("durationMs");

    Engagement(Fighter fighter) {
        super(fighter, Family.ENGAGEMENT);
    }

    @Override
    public void onStart(Hero hero) {
        hero.fight().used(hero, family());
    }

    @Override
    public double defense(Hero hero, double defense) {
        return hero.fight().time() < durationMs ? defense * (defensePercent / 100.0) : defense;
    }
}
