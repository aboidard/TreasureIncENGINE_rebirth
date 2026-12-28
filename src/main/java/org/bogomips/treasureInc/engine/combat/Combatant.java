package org.bogomips.treasureInc.engine.combat;

import org.bogomips.treasureInc.engine.item.Equipment.Skill.Family;

/**
 * Whoever takes part in a {@link Fight}, as the one who faces it sees it: a character ({@link Hero}), a monster or a
 * boss. The skills act on their target through it, so the same skill works in every kind of fight.
 */
public interface Combatant {

    int hp();

    int maxHp();

    default boolean alive() {
        return hp() > 0;
    }

    /**
     * Receives a hit, which may be dodged, weakened by the defense, answered...
     *
     * @return the damage done: 0 when it was dodged
     */
    int struck(Blow blow);

    /** Loses life without a hit (poison, thorns): no defense, no dodge, no answer. */
    void suffer(int damage, Hero by, Family skill);

    /** Cannot attack for a while. */
    void stun(int durationMs);

    /**
     * A hit on its way to its target.
     *
     * @param attack       the attack behind it, before the defense of the target
     * @param defenseShare what is left of the defense of the target against it: 1 when it ignores none of it
     * @param skill        the skill it comes from; null for a plain hit
     */
    record Blow(Combatant by, double attack, double defenseShare, Family skill, boolean critical) {

        /** A plain hit of a monster or of a boss. */
        static Blow plain(Combatant by, double attack) {
            return new Blow(by, attack, 1, null, false);
        }

        /** The damage it does to a target of this defense. */
        int damage(double defense) {
            return Combat.damage(attack, defense * defenseShare);
        }
    }
}
