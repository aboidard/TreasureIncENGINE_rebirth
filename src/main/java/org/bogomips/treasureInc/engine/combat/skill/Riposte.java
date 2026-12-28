package org.bogomips.treasureInc.engine.combat.skill;

import org.bogomips.treasureInc.engine.combat.Combatant.Blow;
import org.bogomips.treasureInc.engine.combat.Fighter;
import org.bogomips.treasureInc.engine.combat.Hero;
import org.bogomips.treasureInc.engine.item.Equipment.Skill.Family;

/** After a hit received: may strike back at once. A riposte never answers another one. */
final class Riposte extends SkillEffect {

    private final int chance = value("chance");
    private final int percent = value("percent");

    Riposte(Fighter fighter) {
        super(fighter, Family.RIPOSTE);
    }

    @Override
    public void afterHit(Hero hero, Blow blow, int damage) {
        if (blow.skill() != family() && hero.fight().roll(chance)) {
            hero.hit(blow.by(), percent, family(), false);
        }
    }
}
