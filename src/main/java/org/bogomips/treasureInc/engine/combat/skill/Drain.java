package org.bogomips.treasureInc.engine.combat.skill;

import org.bogomips.treasureInc.engine.combat.Combatant;
import org.bogomips.treasureInc.engine.combat.Fighter;
import org.bogomips.treasureInc.engine.combat.Hero;
import org.bogomips.treasureInc.engine.item.Equipment.Skill.Family;

/** From time to time, when wounded: an attack that gives back a part of the damage it does as life (1 at least). */
final class Drain extends SkillEffect {

    private final int everyMs = value("everyMs");
    private final int percent = value("percent");
    private int next;

    Drain(Fighter fighter) {
        super(fighter, Family.DRAIN);
    }

    @Override
    public boolean replacesAttack(Hero hero, Combatant target) {
        if (hero.fight().time() < next || hero.hp() >= hero.maxHp()) {
            return false;
        }
        next = hero.fight().time() + everyMs;
        int damage = hero.hit(target, 100, family(), false);
        // the hit may have been dodged, or its answer deadly
        if (damage > 0 && hero.alive()) {
            hero.heal(Math.max(1, Math.round(damage * percent / 100f)), family());
        }
        return true;
    }
}
