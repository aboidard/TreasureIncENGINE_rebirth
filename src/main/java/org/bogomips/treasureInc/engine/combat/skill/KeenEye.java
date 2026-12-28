package org.bogomips.treasureInc.engine.combat.skill;

import org.bogomips.treasureInc.engine.combat.Fighter;
import org.bogomips.treasureInc.engine.combat.FighterStats;
import org.bogomips.treasureInc.engine.item.Equipment.Skill.Family;

/** More critical hits, which are also stronger when "critPercent" says so. */
final class KeenEye extends SkillEffect {

    private final int points = total("points");
    private final int critPercent = value("critPercent");

    KeenEye(Fighter fighter) {
        super(fighter, Family.KEEN_EYE);
    }

    @Override
    public void prepare(FighterStats stats) {
        stats.crit = Math.min(stats.maxCrit, stats.crit + points);
    }

    @Override
    public int critPercent(int percent) {
        return Math.max(percent, critPercent);
    }
}
