package org.bogomips.treasureInc.engine.combat;

import org.bogomips.treasureInc.engine.item.Equipment.Skill;

import java.util.Collection;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * A character as it fights: what its stats (its own at its level, plus those of its equipment) and its passive
 * skills make of it for a whole expedition.
 * <ul>
 * <li>constitution gives life ({@value #BASE_HP} + {@value #HP_PER_CONSTITUTION} a point) and defense (1 a point);</li>
 * <li>strength gives attack ({@value #BASE_ATTACK} + {@value #ATTACK_PER_STRENGTH} a point);</li>
 * <li>agility gives speed: {@value #BASE_INTERVAL} ms between two attacks, divided by 1 + 5 % a point;</li>
 * <li>luck gives critical hits: {@value #BASE_CRIT} % + 1 point for 2 of luck, {@value #MAX_CRIT} % at most.</li>
 * </ul>
 *
 * @param maxHp       the life the character starts an expedition with
 * @param attack      damage of a hit, before the defense of the enemy
 * @param defense     each point makes the hits received 3 % weaker (see {@link Combat#damage})
 * @param interval    milliseconds between two attacks
 * @param critChance  chance, in percent, that a hit is critical (150 % of the damage)
 * @param dodgeChance chance, in percent, to dodge a hit
 * @param skills      every skill of the character and of its equipment
 * @param own         the skills of the character itself (a skill of both the character and an item works with the
 *                    values of the character)
 * @param items       for each skill, how many worn items carry it
 */
public record Fighter(int maxHp, int attack, int defense, int interval, int critChance, int dodgeChance,
                      Set<Skill> skills, Set<Skill> own, Map<Skill, Integer> items) {

    static final int BASE_HP = 60;
    static final int HP_PER_CONSTITUTION = 8;
    static final int BASE_ATTACK = 6;
    static final int ATTACK_PER_STRENGTH = 2;
    static final int BASE_INTERVAL = 2000;
    static final int MIN_INTERVAL = 400;
    static final int BASE_CRIT = 5;
    static final int MAX_CRIT = 50;

    /*
     * The passive skills, by source. A skill of the character counts once, and each worn item that carries it adds
     * its own, smaller, value.
     */
    static final int TOUGH_HP_PERCENT = 2;
    static final int TOUGH_HP_PERCENT_ITEM = 1;
    static final int SHARP_ATTACK_PERCENT = 2;
    static final int SHARP_ATTACK_PERCENT_ITEM = 1;
    static final int SWIFT_SPEED_PERCENT = 2;
    static final int SWIFT_SPEED_PERCENT_ITEM = 1;
    static final int THICK_SKIN_DEFENSE_PERCENT = 2;
    static final int THICK_SKIN_DEFENSE_PERCENT_ITEM = 1;
    static final int KEEN_EYE_CRIT = 5;
    static final int KEEN_EYE_CRIT_ITEM = 1;
    static final int DODGE_CHANCE = 10;
    static final int DODGE_CHANCE_ITEM = 2;
    static final int THORNS_PERCENT = 5;
    static final int THORNS_PERCENT_ITEM = 2;
    static final int REGENERATION_PERCENT = 10;
    static final int REGENERATION_PERCENT_ITEM = 2;
    static final int LOOTER_CHANCE = 20;
    static final int LOOTER_CHANCE_ITEM = 5;

    /** A character with skills of its own and no equipment. */
    public static Fighter of(int strength, int constitution, int agility, int luck, Set<Skill> skills) {
        return of(strength, constitution, agility, luck, skills, java.util.List.of());
    }

    /**
     * @param skills the skills of the character itself
     * @param worn   the skills of each worn item
     */
    public static Fighter of(int strength, int constitution, int agility, int luck, Set<Skill> skills,
                             Collection<? extends Collection<Skill>> worn) {
        Set<Skill> own = skills.isEmpty() ? EnumSet.noneOf(Skill.class) : EnumSet.copyOf(skills);
        Map<Skill, Integer> items = new EnumMap<>(Skill.class);
        for (Collection<Skill> item : worn) {
            for (Skill skill : EnumSet.copyOf(item.isEmpty() ? EnumSet.noneOf(Skill.class) : item)) {
                items.merge(skill, 1, Integer::sum);
            }
        }
        Set<Skill> all = EnumSet.copyOf(own);
        all.addAll(items.keySet());
        Fighter bonus = new Fighter(0, 0, 0, 0, 0, 0, Set.copyOf(all), Set.copyOf(own), Map.copyOf(items));
        int hp = BASE_HP + HP_PER_CONSTITUTION * Math.max(0, constitution);
        int attack = BASE_ATTACK + ATTACK_PER_STRENGTH * Math.max(0, strength);
        int defense = Math.max(0, constitution);
        // speed is 100 + 5 a point of agility, in percent of the base speed
        int speed = 100 + 5 * Math.max(0, agility);
        int crit = Math.min(MAX_CRIT, BASE_CRIT + Math.max(0, luck) / 2);
        hp = percent(hp, 100 + bonus.stacked(Skill.TOUGH, TOUGH_HP_PERCENT, TOUGH_HP_PERCENT_ITEM));
        attack = percent(attack, 100 + bonus.stacked(Skill.SHARP, SHARP_ATTACK_PERCENT, SHARP_ATTACK_PERCENT_ITEM));
        defense = percent(defense,
                100 + bonus.stacked(Skill.THICK_SKIN, THICK_SKIN_DEFENSE_PERCENT, THICK_SKIN_DEFENSE_PERCENT_ITEM));
        speed = percent(speed, 100 + bonus.stacked(Skill.SWIFT, SWIFT_SPEED_PERCENT, SWIFT_SPEED_PERCENT_ITEM));
        crit = Math.min(MAX_CRIT, crit + bonus.stacked(Skill.KEEN_EYE, KEEN_EYE_CRIT, KEEN_EYE_CRIT_ITEM));
        int dodge = Math.min(100, bonus.stacked(Skill.DODGE, DODGE_CHANCE, DODGE_CHANCE_ITEM));
        int interval = Math.max(MIN_INTERVAL, Math.round(BASE_INTERVAL * 100f / speed));
        return new Fighter(hp, attack, defense, interval, crit, dodge, bonus.skills, bonus.own, bonus.items);
    }

    public boolean has(Skill skill) {
        return skills.contains(skill);
    }

    /**
     * The value of a passive skill: that of the character, once, plus that of each worn item that carries it.
     * 0 when the fighter does not have the skill.
     */
    public int stacked(Skill skill, int ofCharacter, int ofItem) {
        return (own.contains(skill) ? ofCharacter : 0) + items.getOrDefault(skill, 0) * ofItem;
    }

    /**
     * The value of an active skill: that of the character when it has the skill itself, else that of its items
     * (which do not add up).
     */
    public int active(Skill skill, int ofCharacter, int ofItem) {
        return own.contains(skill) ? ofCharacter : ofItem;
    }

    /** Percent of the highest life recovered at the end of a floor. */
    public int regenerationPercent() {
        return stacked(Skill.REGENERATION, REGENERATION_PERCENT, REGENERATION_PERCENT_ITEM);
    }

    /** Chance, in percent, that a monster beaten adds one item to the chest. */
    public int lootChance() {
        return Math.min(100, stacked(Skill.LOOTER, LOOTER_CHANCE, LOOTER_CHANCE_ITEM));
    }

    /** Percent of the damage received that goes back to the attacker. */
    public int thornsPercent() {
        return stacked(Skill.THORNS, THORNS_PERCENT, THORNS_PERCENT_ITEM);
    }

    /** What the client shows of a character: "hp", "attack", "defense", "interval" (ms), "crit" and "dodge" (%). */
    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("hp", maxHp);
        m.put("attack", attack);
        m.put("defense", defense);
        m.put("interval", interval);
        m.put("crit", critChance);
        m.put("dodge", dodgeChance);
        return m;
    }

    private static int percent(int value, int percent) {
        return Math.round(value * percent / 100f);
    }
}
