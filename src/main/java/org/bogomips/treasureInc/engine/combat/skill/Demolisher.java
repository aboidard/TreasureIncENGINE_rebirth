package org.bogomips.treasureInc.engine.combat.skill;

import org.bogomips.treasureInc.engine.combat.Fighter;
import org.bogomips.treasureInc.engine.item.Equipment.Skill.Family;

/** Barricades are destroyed faster ("factor"); a part of the defense of the enemies is ignored ("ignoreDefensePercent"). */
final class Demolisher extends SkillEffect {

    private final int factor = Math.max(1, value("factor"));
    private final int ignoreDefensePercent = value("ignoreDefensePercent");

    Demolisher(Fighter fighter) {
        super(fighter, Family.DEMOLISHER);
    }

    @Override
    public long barricadeDuration(long duration) {
        return duration / factor;
    }

    @Override
    public double enemyDefense(double share) {
        return ignoreDefensePercent == 0 ? share : share * (100 - ignoreDefensePercent) / 100.0;
    }
}
