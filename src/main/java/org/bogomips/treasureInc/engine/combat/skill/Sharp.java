package org.bogomips.treasureInc.engine.combat.skill;

import org.bogomips.treasureInc.engine.combat.Fighter;
import org.bogomips.treasureInc.engine.combat.FighterStats;
import org.bogomips.treasureInc.engine.item.Equipment.Skill.Family;

/** A stronger attack. */
final class Sharp extends SkillEffect {

    Sharp(Fighter fighter) {
        super(fighter, Family.SHARP);
    }

    @Override
    public void prepare(FighterStats stats) {
        stats.attack = FighterStats.more(stats.attack, total("percent"));
    }
}
