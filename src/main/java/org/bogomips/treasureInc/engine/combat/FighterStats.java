package org.bogomips.treasureInc.engine.combat;

/**
 * The numbers of a character while its {@link Fighter} is made: those of its stats first, which its skills then
 * strengthen (see SkillEffect.prepare).
 */
public final class FighterStats {

    public int hp;
    public int attack;
    public int defense;
    /** In percent of the base speed. */
    public int speed;
    /** Chance, in percent, of a critical hit; the skills may raise it up to {@link #maxCrit}. */
    public int crit;
    public int maxCrit = Fighter.MAX_CRIT;
    /** Chance, in percent, to dodge a hit. */
    public int dodge;

    /** The numbers that the stats of a character give (see {@link Fighter}). */
    static FighterStats of(int strength, int constitution, int agility, int luck) {
        FighterStats stats = new FighterStats();
        stats.hp = Fighter.BASE_HP + Fighter.HP_PER_CONSTITUTION * Math.max(0, constitution);
        stats.attack = Fighter.BASE_ATTACK + Fighter.ATTACK_PER_STRENGTH * Math.max(0, strength);
        stats.defense = Math.max(0, constitution);
        stats.speed = 100 + 5 * Math.max(0, agility);
        stats.crit = Math.min(Fighter.MAX_CRIT, Fighter.BASE_CRIT + Math.max(0, luck) / 2);
        return stats;
    }

    /** A number and this many percent more. */
    public static int more(int value, int percent) {
        return Math.round(value * (100 + percent) / 100f);
    }
}
