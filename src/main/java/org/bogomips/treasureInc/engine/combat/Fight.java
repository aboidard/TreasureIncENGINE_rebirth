package org.bogomips.treasureInc.engine.combat;

import org.bogomips.treasureInc.engine.item.Equipment.Skill.Family;

import java.util.List;
import java.util.random.RandomGenerator;

/**
 * What the fights have in common, for the characters ({@link Hero}) and their skills: the time, the luck, who faces
 * whom and what is written of it. Each kind of fight (expedition: {@link Combat}, raid: {@link RaidCombat}) says who
 * attacks when, and keeps its own events.
 */
public abstract class Fight {

    /** The time moves by steps of this many milliseconds. */
    static final int TICK = 100;

    protected final RandomGenerator random;
    /** Milliseconds since the fight started. */
    protected int time;

    protected Fight(RandomGenerator random) {
        this.random = random;
    }

    public final int time() {
        return time;
    }

    /** Whether something that has this chance, in percent, happens. */
    public final boolean roll(int chance) {
        return random.nextInt(100) < chance;
    }

    /**
     * The enemy a character attacks now; null when none is left.
     *
     * @param behind true to reach the enemies of the back row first, when the fight has rows
     */
    public abstract Combatant target(Hero hero, boolean behind);

    /** The party of a character, itself included. */
    public abstract List<Hero> allies(Hero hero);

    /** Weakens the attack of every enemy of a character until this time. */
    public abstract void weakenEnemies(Hero by, int attackPercent, int until);

    /** What the attack of a character is worth, 1 when nothing weakens it. */
    protected double weakness(Hero hero) {
        return 1;
    }

    // ---- what happened

    protected abstract void hit(Combatant by, Combatant target, Family skill, int damage, boolean critical);

    protected abstract void healed(Hero hero, Family skill, int amount);

    protected abstract void dodged(Hero hero, Family skill);

    /** A skill was used, with no hit. */
    public abstract void used(Hero hero, Family skill);

    /** The life of a character fell to zero. */
    protected abstract void fell(Hero hero);

    /** The war cries heard by one side: the strongest one counts, as long as one of them lasts. */
    static final class WarCry {
        private int until;
        private int percent = 100;

        void heard(int attackPercent, int until) {
            this.until = Math.max(this.until, until);
            this.percent = Math.min(this.percent, attackPercent);
        }

        /** What an attack is worth at this time. */
        double share(int time) {
            return time < until ? percent / 100.0 : 1;
        }
    }
}
