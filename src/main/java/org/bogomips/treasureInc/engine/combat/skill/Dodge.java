package org.bogomips.treasureInc.engine.combat.skill;

import org.bogomips.treasureInc.engine.combat.Fighter;
import org.bogomips.treasureInc.engine.combat.FighterStats;
import org.bogomips.treasureInc.engine.combat.Hero;
import org.bogomips.treasureInc.engine.item.Equipment.Skill.Family;

/** Avoids some of the hits. */
final class Dodge extends SkillEffect {

    Dodge(Fighter fighter) {
        super(fighter, Family.DODGE);
    }

    @Override
    public void prepare(FighterStats stats) {
        stats.dodge = Math.min(100, total("chance"));
    }

    @Override
    public boolean dodges(Hero hero) {
        int chance = hero.fighter().dodgeChance();
        return chance > 0 && hero.fight().roll(chance);
    }
}
