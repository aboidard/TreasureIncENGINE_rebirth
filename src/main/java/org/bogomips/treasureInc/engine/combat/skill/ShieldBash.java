package org.bogomips.treasureInc.engine.combat.skill;

import org.bogomips.treasureInc.engine.combat.Combatant;
import org.bogomips.treasureInc.engine.combat.Fighter;
import org.bogomips.treasureInc.engine.combat.Hero;
import org.bogomips.treasureInc.engine.item.Equipment.Skill.Family;

/** An attack may stun the enemy; not again before some time. */
final class ShieldBash extends SkillEffect {

    private final int chance = value("chance");
    private final int cooldownMs = value("cooldownMs");
    private final int stunMs = value("stunMs");
    private int next;

    ShieldBash(Fighter fighter) {
        super(fighter, Family.SHIELD_BASH);
    }

    @Override
    public void afterAttack(Hero hero, Combatant target) {
        if (hero.fight().time() >= next && hero.fight().roll(chance)) {
            next = hero.fight().time() + cooldownMs;
            target.stun(stunMs);
            hero.fight().used(hero, family());
        }
    }
}
