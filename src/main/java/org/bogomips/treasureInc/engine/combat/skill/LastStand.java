package org.bogomips.treasureInc.engine.combat.skill;

import org.bogomips.treasureInc.engine.combat.Fighter;
import org.bogomips.treasureInc.engine.combat.Hero;
import org.bogomips.treasureInc.engine.item.Equipment.Skill.Family;

/**
 * The first deadly hit leaves 1 point of life, and nothing hurts for a while. Once an expedition, once a
 * fight elsewhere.
 */
final class LastStand extends SkillEffect {

    private final int durationMs = value("durationMs");
    private boolean left = true;
    private int until;

    LastStand(Fighter fighter) {
        super(fighter, Family.LAST_STAND);
    }

    @Override
    public boolean savesLife() {
        return left;
    }

    @Override
    public void onLifeSaved(Hero hero) {
        left = false;
        until = hero.fight().time() + durationMs;
        hero.fight().used(hero, family());
    }

    @Override
    public boolean protects(Hero hero) {
        return hero.fight().time() < until;
    }
}
