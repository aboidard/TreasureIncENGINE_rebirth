package org.bogomips.treasureInc.engine.combat.skill;

import org.bogomips.treasureInc.engine.combat.Combatant;
import org.bogomips.treasureInc.engine.combat.Combatant.Blow;
import org.bogomips.treasureInc.engine.combat.Fighter;
import org.bogomips.treasureInc.engine.combat.FighterStats;
import org.bogomips.treasureInc.engine.combat.Hero;
import org.bogomips.treasureInc.engine.item.Equipment.Skill.Family;

import java.util.List;
import java.util.random.RandomGenerator;

/**
 * What a skill does. Each family of skills is a class that extends this one and acts at the moments it cares about;
 * the expeditions, the raids and the arena all use it. Where the skill comes from (the character or an item) and the
 * kind of fight (against monsters or players) only change its numbers, see skills.csv: a number that a kind of fight
 * does not set is 0, and the effect it stands for does nothing there.
 * <p>
 * An effect belongs to one character in one fight: it may remember what it did (used once, next time...).
 */
public abstract class SkillEffect {

    private final Fighter fighter;
    private final Family family;

    protected SkillEffect(Fighter fighter, Family family) {
        this.fighter = fighter;
        this.family = family;
    }

    /**
     * The effects of the skills a character has, one for each family, in the order they act when several of them do
     * at the same moment. The fights draw their random numbers in this order: moving a line changes them.
     */
    public static List<SkillEffect> of(Fighter fighter) {
        return ORDER.stream().filter(fighter::has).map(family -> create(family, fighter)).toList();
    }

    private static final List<Family> ORDER = List.of(
            // when the fight starts
            Family.ENGAGEMENT, Family.WAR_CRY, Family.AMBUSH,
            // the attack: these two replace it, the others follow it
            Family.FINISH_HIM, Family.DRAIN, Family.DOUBLE_STRIKE, Family.POISON, Family.SHIELD_BASH,
            // a hit received: avoided, or answered
            Family.LAST_STAND, Family.DODGE, Family.THORNS, Family.RIPOSTE,
            // the time that goes by, then the wounds
            Family.HEALING_AURA, Family.REGENERATION, Family.BERSERK, Family.SECOND_WIND,
            // no order between those
            Family.TOUGH, Family.SHARP, Family.SWIFT, Family.THICK_SKIN, Family.KEEN_EYE, Family.DEMOLISHER,
            Family.LOOTER, Family.LUCK_CHARM);

    static {
        if (ORDER.size() != Family.values().length) {
            throw new IllegalStateException("a family of skills has no place in the order");
        }
    }

    private static SkillEffect create(Family family, Fighter fighter) {
        return switch (family) {
            case LUCK_CHARM -> new LuckCharm(fighter);
            case FINISH_HIM -> new FinishHim(fighter);
            case ENGAGEMENT -> new Engagement(fighter);
            case SECOND_WIND -> new SecondWind(fighter);
            case BERSERK -> new Berserk(fighter);
            case RIPOSTE -> new Riposte(fighter);
            case SHIELD_BASH -> new ShieldBash(fighter);
            case DOUBLE_STRIKE -> new DoubleStrike(fighter);
            case AMBUSH -> new Ambush(fighter);
            case POISON -> new Poison(fighter);
            case LAST_STAND -> new LastStand(fighter);
            case WAR_CRY -> new WarCry(fighter);
            case DRAIN -> new Drain(fighter);
            case HEALING_AURA -> new HealingAura(fighter);
            case TOUGH -> new Tough(fighter);
            case SHARP -> new Sharp(fighter);
            case SWIFT -> new Swift(fighter);
            case THICK_SKIN -> new ThickSkin(fighter);
            case KEEN_EYE -> new KeenEye(fighter);
            case DEMOLISHER -> new Demolisher(fighter);
            case REGENERATION -> new Regeneration(fighter);
            case THORNS -> new Thorns(fighter);
            case LOOTER -> new Looter(fighter);
            case DODGE -> new Dodge(fighter);
        };
    }

    public final Family family() {
        return family;
    }

    /** A number of the skill that does not add up: that of the character, else that of its items. */
    protected final int value(String key) {
        return fighter.value(family, key);
    }

    /** A number of the skill that adds up: that of the character plus that of each item carrying it. */
    protected final int total(String key) {
        return fighter.stacked(family, key);
    }

    // ---- before the fights

    /** The stats of the character are being set. */
    public void prepare(FighterStats stats) {
    }

    // ---- the fight starts

    public void onStart(Hero hero) {
    }

    /** Right after: a blow struck before anyone attacks. */
    public void beforeAttacks(Hero hero) {
    }

    // ---- the character attacks

    /** Milliseconds before its next attack. */
    public int attackInterval(Hero hero, int interval) {
        return interval;
    }

    /** Whether the skill attacked instead of the character: the first one that does so wins. */
    public boolean replacesAttack(Hero hero, Combatant target) {
        return false;
    }

    /** After an attack, when both are still standing. */
    public void afterAttack(Hero hero, Combatant target) {
    }

    /** The attack behind each of its hits. */
    public double attack(double attack) {
        return attack;
    }

    /** What is left of the defense of its enemies against its hits, from 0 to 1. */
    public double enemyDefense(double share) {
        return share;
    }

    /** What a critical hit does, in percent of the damage. */
    public int critPercent(int percent) {
        return percent;
    }

    // ---- the character is hit

    /** Whether nothing hurts the character now. */
    public boolean protects(Hero hero) {
        return false;
    }

    /** Whether the character avoids this hit. */
    public boolean dodges(Hero hero) {
        return false;
    }

    /** Whether a critical hit on the character is an ordinary one. */
    public boolean cancelsCritical(Hero hero) {
        return false;
    }

    public double defense(Hero hero, double defense) {
        return defense;
    }

    /** Whether the skill can leave 1 point of life to the character, whose life fell to zero. */
    public boolean savesLife() {
        return false;
    }

    /** The skill has just saved the life of the character. */
    public void onLifeSaved(Hero hero) {
    }

    /** After a hit that was not avoided, when both are still standing. */
    public void afterHit(Hero hero, Blow blow, int damage) {
    }

    // ---- the time goes by

    public void harmOverTime(Hero hero) {
    }

    public void healOverTime(Hero hero) {
    }

    /** At the end of each step of time: for the skills used when the life of the character is low. */
    public void onWounded(Hero hero) {
    }

    // ---- an enemy is beaten

    /** In a fight against several enemies. */
    public void onEnemyBeaten(Hero hero) {
    }

    /** Whether the character finds one more item on the monster of an expedition it has just beaten. */
    public boolean findsItem(RandomGenerator random) {
        return false;
    }

    // ---- between the fights of an expedition

    /** The life recovered at the end of a floor. */
    public int healAtFloorEnd(int maxHp) {
        return 0;
    }

    /** Milliseconds to destroy a barricade. */
    public long barricadeDuration(long duration) {
        return duration;
    }
}
