package org.bogomips.treasureInc.engine.combat;

import org.bogomips.treasureInc.engine.item.Equipment.Skill;
import org.bogomips.treasureInc.engine.item.Equipment.Skill.Family;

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
 */
public record Fighter(int maxHp, int attack, int defense, int interval, int critChance, int dodgeChance,
                      Set<Skill> skills) {

    static final int BASE_HP = 60;
    static final int HP_PER_CONSTITUTION = 8;
    static final int BASE_ATTACK = 6;
    static final int ATTACK_PER_STRENGTH = 2;
    static final int BASE_INTERVAL = 2000;
    static final int MIN_INTERVAL = 400;
    static final int BASE_CRIT = 5;
    static final int MAX_CRIT = 50;

    /**
     * The skills may hold several levels of a family (a character wears an item of a family it has already): the
     * highest one counts. The numbers of the skills are those of their level, see {@link Skill#value}.
     */
    public static Fighter of(int strength, int constitution, int agility, int luck, Set<Skill> skills) {
        Set<Skill> all = EnumSet.noneOf(Skill.class);
        for (Skill skill : skills) {
            Skill known = null;
            for (Skill s : all) {
                if (s.family() == skill.family()) {
                    known = s;
                }
            }
            if (known == null) {
                all.add(skill);
            } else if (skill.level() > known.level()) {
                all.remove(known);
                all.add(skill);
            }
        }
        int hp = BASE_HP + HP_PER_CONSTITUTION * Math.max(0, constitution);
        int attack = BASE_ATTACK + ATTACK_PER_STRENGTH * Math.max(0, strength);
        int defense = Math.max(0, constitution);
        // speed is 100 + 5 a point of agility, in percent of the base speed
        int speed = 100 + 5 * Math.max(0, agility);
        int crit = Math.min(MAX_CRIT, BASE_CRIT + Math.max(0, luck) / 2);
        Fighter passive = new Fighter(0, 0, 0, 0, 0, 0, all);
        if (passive.has(Family.TOUGH)) {
            hp = percent(hp, 100 + passive.value(Family.TOUGH, "percent"));
        }
        if (passive.has(Family.SHARP)) {
            attack = percent(attack, 100 + passive.value(Family.SHARP, "percent"));
        }
        if (passive.has(Family.THICK_SKIN)) {
            defense = percent(defense, 100 + passive.value(Family.THICK_SKIN, "percent"));
        }
        if (passive.has(Family.SWIFT)) {
            speed = percent(speed, 100 + passive.value(Family.SWIFT, "percent"));
        }
        if (passive.has(Family.KEEN_EYE)) {
            crit += passive.value(Family.KEEN_EYE, "points");
        }
        int interval = Math.max(MIN_INTERVAL, Math.round(BASE_INTERVAL * 100f / speed));
        return new Fighter(hp, attack, defense, interval, crit,
                passive.has(Family.DODGE) ? passive.value(Family.DODGE, "chance") : 0, Set.copyOf(all));
    }

    /** Whether the character has a skill of this family, at whatever level. */
    public boolean has(Family family) {
        return skill(family) != null;
    }

    /** The skill of this family that the character has (its highest level); null when it has none. */
    public Skill skill(Family family) {
        Skill found = null;
        for (Skill skill : skills) {
            if (skill.family() == family && (found == null || skill.level() > found.level())) {
                found = skill;
            }
        }
        return found;
    }

    /** A number of the skill of this family that the character has, see {@link Skill#value}. */
    public int value(Family family, String key) {
        return skill(family).value(key);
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
