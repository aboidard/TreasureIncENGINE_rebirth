package org.bogomips.treasureInc.engine.combat;

import org.bogomips.treasureInc.engine.combat.skill.SkillEffect;
import org.bogomips.treasureInc.engine.item.Equipment.Skill.Family;

import java.util.ArrayList;
import java.util.List;

/**
 * A character in a {@link Fight}: its life, when it attacks next, and its skills, which act at each moment of the
 * fight (see {@link SkillEffect}). The same in an expedition and in a raid.
 */
public final class Hero implements Combatant {

    private final Fight fight;
    private final Fighter fighter;
    private final int index;
    private final int maxHp;
    private final List<SkillEffect> effects;

    private int hp;
    private int nextAttack;
    private int attacks;

    /** @param index its place in its party: the events name it so */
    Hero(Fight fight, Fighter fighter, int index, int maxHp, int hp) {
        this.fight = fight;
        this.fighter = fighter;
        this.index = index;
        this.maxHp = maxHp;
        this.hp = hp;
        this.effects = new ArrayList<>(fighter.effects());
    }

    public Fight fight() {
        return fight;
    }

    public Fighter fighter() {
        return fighter;
    }

    int index() {
        return index;
    }

    @Override
    public int hp() {
        return hp;
    }

    @Override
    public int maxHp() {
        return maxHp;
    }

    /** How many times it attacked. */
    public int attacks() {
        return attacks;
    }

    /** Whether at most this percentage of its life is left. */
    public boolean hasAtMost(int lifePercent) {
        return hp * 100L <= (long) maxHp * lifePercent;
    }

    // ---- what the fight asks of it

    /** Fights without this skill: it was already used. */
    void without(Family skill) {
        effects.removeIf(effect -> effect.family() == skill);
    }

    void start() {
        prepare();
        strikeFirst();
    }

    /** The start of the fight: what its skills raise... */
    void prepare() {
        nextAttack = fighter.interval();
        effects.forEach(effect -> effect.onStart(this));
    }

    /** ... then what they strike, before anyone attacks. */
    void strikeFirst() {
        effects.forEach(effect -> effect.beforeAttacks(this));
    }

    boolean readyToAttack() {
        return fight.time() >= nextAttack;
    }

    /** Its attack, with the skills that change it or follow it. */
    void attack() {
        Combatant target = fight.target(this, false);
        if (target == null) {
            return;
        }
        attacks++;
        int interval = fighter.interval();
        for (SkillEffect effect : effects) {
            interval = effect.attackInterval(this, interval);
        }
        nextAttack = fight.time() + interval;
        if (effects.stream().noneMatch(effect -> effect.replacesAttack(this, target))) {
            hit(target, 100, null, false);
        }
        for (SkillEffect effect : effects) {
            if (alive() && target.alive()) {
                effect.afterAttack(this, target);
            }
        }
    }

    /** The harm its skills do as the time goes by. */
    void harmOverTime() {
        effects.forEach(effect -> effect.harmOverTime(this));
    }

    /** The life its skills give back as the time goes by. */
    void healOverTime() {
        effects.forEach(effect -> effect.healOverTime(this));
    }

    /** At the end of each step: the skills of a wounded character. */
    void checkWounds() {
        effects.forEach(effect -> effect.onWounded(this));
    }

    /** Cannot attack before this time. */
    void holdUntil(int until) {
        nextAttack = Math.max(nextAttack, until);
    }

    // ---- what its skills ask of it

    /**
     * Hits an enemy.
     *
     * @param percent  of its attack; a sure critical hit is not multiplied again
     * @param critical true for a hit that is always critical
     * @return the damage done
     */
    public int hit(Combatant target, int percent, Family skill, boolean critical) {
        boolean lucky = !critical && fighter.critChance() > 0 && fight.roll(fighter.critChance())
                && !(target instanceof Hero hero && hero.cancelsCritical());
        double attack = fighter.attack() * percent / 100.0 * (lucky ? critPercent() / 100.0 : 1);
        double defenseShare = 1;
        for (SkillEffect effect : effects) {
            attack = effect.attack(attack);
            defenseShare = effect.enemyDefense(defenseShare);
        }
        return target.struck(new Blow(this, attack * fight.weakness(this), defenseShare, skill, critical || lucky));
    }

    public void heal(int amount, Family skill) {
        int healed = Math.min(maxHp - hp, Math.max(0, amount));
        hp += healed;
        fight.healed(this, skill, healed);
    }

    private int critPercent() {
        int percent = Combat.CRIT_PERCENT;
        for (SkillEffect effect : effects) {
            percent = effect.critPercent(percent);
        }
        return percent;
    }

    private boolean cancelsCritical() {
        return effects.stream().anyMatch(effect -> effect.cancelsCritical(this));
    }

    // ---- what its enemies do to it

    @Override
    public int struck(Blow blow) {
        for (SkillEffect effect : effects) {
            if (effect.protects(this) || effect.dodges(this)) {
                fight.dodged(this, effect.family());
                return 0;
            }
        }
        double defense = fighter.defense();
        for (SkillEffect effect : effects) {
            defense = effect.defense(this, defense);
        }
        int damage = Math.min(hp, blow.damage(defense));
        lose(damage, blow.by(), blow.skill(), blow.critical());
        if (alive()) {
            for (SkillEffect effect : effects) {
                if (blow.by().alive() && alive()) {
                    effect.afterHit(this, blow, damage);
                }
            }
        }
        return damage;
    }

    @Override
    public void suffer(int damage, Hero by, Family skill) {
        if (effects.stream().noneMatch(effect -> effect.protects(this))) {
            lose(Math.min(hp, damage), by, skill, false);
        }
    }

    private void lose(int damage, Combatant by, Family skill, boolean critical) {
        hp -= damage;
        SkillEffect saver = null;
        if (hp <= 0) {
            saver = effects.stream().filter(SkillEffect::savesLife).findFirst().orElse(null);
            hp = saver == null ? 0 : 1;
        }
        fight.hit(by, this, skill, damage, critical);
        if (saver != null) {
            saver.onLifeSaved(this);
        }
        if (hp <= 0) {
            fight.fell(this);
            if (by instanceof Hero winner) {
                winner.effects.forEach(effect -> effect.onEnemyBeaten(winner));
            }
        }
    }

    @Override
    public void stun(int durationMs) {
        nextAttack = Math.max(nextAttack, fight.time()) + durationMs;
    }
}
