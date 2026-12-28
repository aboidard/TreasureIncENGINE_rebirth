package org.bogomips.treasureInc.engine.combat.skill;

import org.bogomips.treasureInc.engine.combat.Fighter;
import org.bogomips.treasureInc.engine.combat.Hero;
import org.bogomips.treasureInc.engine.item.Equipment.Skill.Family;

import java.util.random.RandomGenerator;

/** A monster beaten may add one item to the chest ("chance"); an enemy beaten may make it stronger ("attackPercentPerKill"). */
final class Looter extends SkillEffect {

    private final int chance = Math.min(100, total("chance"));
    private final int attackPercentPerKill = value("attackPercentPerKill");
    private int beaten;

    Looter(Fighter fighter) {
        super(fighter, Family.LOOTER);
    }

    @Override
    public boolean findsItem(RandomGenerator random) {
        return random.nextInt(100) < chance;
    }

    @Override
    public void onEnemyBeaten(Hero hero) {
        beaten++;
    }

    @Override
    public double attack(double attack) {
        return beaten == 0 || attackPercentPerKill == 0 ? attack
                : attack * (100 + beaten * attackPercentPerKill) / 100.0;
    }
}
