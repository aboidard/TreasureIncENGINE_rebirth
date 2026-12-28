package org.bogomips.treasureInc.engine.combat.skill;

import org.bogomips.treasureInc.engine.combat.Fighter;
import org.bogomips.treasureInc.engine.combat.Hero;
import org.bogomips.treasureInc.engine.item.Equipment.Skill.Family;

/** Recovers a part of its highest life at the end of each floor and, when "everyMs" is set, during the fights. */
final class Regeneration extends SkillEffect {

    private final int percent = total("percent");
    private final int everyMs = value("everyMs");
    private int next = everyMs;

    Regeneration(Fighter fighter) {
        super(fighter, Family.REGENERATION);
    }

    @Override
    public int healAtFloorEnd(int maxHp) {
        return Math.round(maxHp * percent / 100f);
    }

    @Override
    public void healOverTime(Hero hero) {
        if (everyMs == 0 || hero.fight().time() < next) {
            return;
        }
        next = hero.fight().time() + everyMs;
        if (hero.hp() < hero.maxHp()) {
            hero.heal(Math.max(1, Math.round(hero.maxHp() * percent / 100f)), family());
        }
    }
}
