package org.bogomips.treasureInc.engine.combat.skill;

import org.bogomips.treasureInc.engine.combat.Fighter;
import org.bogomips.treasureInc.engine.combat.FighterStats;
import org.bogomips.treasureInc.engine.item.Equipment.Skill.Family;

/** More life. */
final class Tough extends SkillEffect {

    Tough(Fighter fighter) {
        super(fighter, Family.TOUGH);
    }

    @Override
    public void prepare(FighterStats stats) {
        stats.hp = FighterStats.more(stats.hp, total("percent"));
    }
}
