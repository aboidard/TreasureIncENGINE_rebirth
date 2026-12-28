package org.bogomips.treasureInc.engine.combat.skill;

import org.bogomips.treasureInc.engine.combat.Fighter;
import org.bogomips.treasureInc.engine.combat.FighterStats;
import org.bogomips.treasureInc.engine.item.Equipment.Skill.Family;

/** A better defense. */
final class ThickSkin extends SkillEffect {

    ThickSkin(Fighter fighter) {
        super(fighter, Family.THICK_SKIN);
    }

    @Override
    public void prepare(FighterStats stats) {
        stats.defense = FighterStats.more(stats.defense, total("percent"));
    }
}
