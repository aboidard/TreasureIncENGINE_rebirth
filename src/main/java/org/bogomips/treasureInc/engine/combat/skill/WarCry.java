package org.bogomips.treasureInc.engine.combat.skill;

import org.bogomips.treasureInc.engine.combat.Fighter;
import org.bogomips.treasureInc.engine.combat.Hero;
import org.bogomips.treasureInc.engine.item.Equipment.Skill.Family;

/** When the fight starts: the attack of the enemies is weaker, for a while. */
final class WarCry extends SkillEffect {

    private final int attackPercent = value("attackPercent");
    private final int durationMs = value("durationMs");

    WarCry(Fighter fighter) {
        super(fighter, Family.WAR_CRY);
    }

    @Override
    public void onStart(Hero hero) {
        hero.fight().weakenEnemies(hero, attackPercent, durationMs);
        hero.fight().used(hero, family());
    }
}
