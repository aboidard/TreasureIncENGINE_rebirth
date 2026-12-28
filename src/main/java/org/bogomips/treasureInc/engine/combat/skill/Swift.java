package org.bogomips.treasureInc.engine.combat.skill;

import org.bogomips.treasureInc.engine.combat.Fighter;
import org.bogomips.treasureInc.engine.combat.FighterStats;
import org.bogomips.treasureInc.engine.item.Equipment.Skill.Family;

/** Faster attacks. */
final class Swift extends SkillEffect {

    Swift(Fighter fighter) {
        super(fighter, Family.SWIFT);
    }

    @Override
    public void prepare(FighterStats stats) {
        stats.speed = FighterStats.more(stats.speed, total("percent"));
    }
}
