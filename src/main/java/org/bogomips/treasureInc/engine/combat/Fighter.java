package org.bogomips.treasureInc.engine.combat;

import org.bogomips.treasureInc.engine.combat.skill.SkillEffect;
import org.bogomips.treasureInc.engine.item.Equipment.Skill;
import org.bogomips.treasureInc.engine.item.Equipment.Skill.Family;
import org.bogomips.treasureInc.engine.item.SkillValues.Mode;
import org.bogomips.treasureInc.engine.item.SkillValues.Source;

import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A character as it fights: what its stats (its own at its level, plus those of its equipment) and its passive
 * skills make of it for a whole expedition. What its skills do is in {@link SkillEffect}.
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
 * @param mode        against monsters or players: its skills have numbers for each
 * @param skills      every skill of the character and of its equipment
 * @param own         the skills of the character itself (a skill of both the character and an item works with the
 *                    numbers of the character)
 * @param items       for each skill (a level of a family), how many worn items carry it
 */
public record Fighter(int maxHp, int attack, int defense, int interval, int critChance, int dodgeChance,
                      Mode mode, Set<Skill> skills, Set<Skill> own, Map<Skill, Integer> items) {

    static final int BASE_HP = 60;
    static final int HP_PER_CONSTITUTION = 8;
    static final int BASE_ATTACK = 6;
    static final int ATTACK_PER_STRENGTH = 2;
    static final int BASE_INTERVAL = 2000;
    static final int MIN_INTERVAL = 400;
    static final int BASE_CRIT = 5;
    static final int MAX_CRIT = 50;
    /** The limit that the skills may reach against players; that of the stats alone stays {@value #MAX_CRIT}. */
    static final int MAX_CRIT_PVP = 75;

    /** A character with skills of its own and no equipment. */
    public static Fighter of(int strength, int constitution, int agility, int luck, Set<Skill> skills) {
        return of(strength, constitution, agility, luck, skills, List.of());
    }

    /**
     * The numbers of a skill depend on where it comes from, the character or an item (see skills.csv). A character or
     * an item may hold several levels of a family: the highest one counts, for each source.
     *
     * @param skills the skills of the character itself
     * @param worn   the skills of each worn item
     */
    public static Fighter of(int strength, int constitution, int agility, int luck, Set<Skill> skills,
                             Collection<? extends Collection<Skill>> worn) {
        return of(FighterStats.of(strength, constitution, agility, luck), skills, worn, Mode.PVE);
    }

    /** @param stats what the stats alone make of the character; its skills strengthen them */
    static Fighter of(FighterStats stats, Set<Skill> skills, Collection<? extends Collection<Skill>> worn, Mode mode) {
        Set<Skill> own = skills.isEmpty() ? EnumSet.noneOf(Skill.class) : EnumSet.copyOf(skills);
        Map<Skill, Integer> items = new EnumMap<>(Skill.class);
        for (Collection<Skill> item : worn) {
            for (Skill skill : item.isEmpty() ? EnumSet.noneOf(Skill.class) : EnumSet.copyOf(item)) {
                items.merge(skill, 1, Integer::sum);
            }
        }
        Set<Skill> all = EnumSet.copyOf(own);
        all.addAll(items.keySet());
        stats.maxCrit = mode == Mode.PVP ? MAX_CRIT_PVP : MAX_CRIT;
        Fighter bonus = new Fighter(0, 0, 0, 0, 0, 0, mode, Set.copyOf(all), Set.copyOf(own), Map.copyOf(items));
        bonus.effects().forEach(effect -> effect.prepare(stats));
        // the speed is in percent of the base speed
        int interval = Math.max(MIN_INTERVAL, Math.round(BASE_INTERVAL * 100f / stats.speed));
        return new Fighter(stats.hp, stats.attack, stats.defense, interval, stats.crit, stats.dodge, mode,
                bonus.skills, bonus.own, bonus.items);
    }

    /**
     * A character as it fights other players, with the skills chosen for it only.
     *
     * @param scale  makes it stronger or weaker than its stats: its power ({@link #power}) is multiplied by this
     * @param chosen where each skill comes from, one skill for each family at most
     */
    public static Fighter pvp(int strength, int constitution, int agility, int luck, double scale,
                              Map<Skill, Source> chosen) {
        FighterStats stats = FighterStats.of(strength, constitution, agility, luck);
        if (scale != 1) {
            // the attack is a small whole number: the life makes up for its rounding, so the power is exact
            int attack = Math.max(1, (int) Math.round(stats.attack * scale));
            stats.hp = Math.max(1, (int) Math.round(stats.hp * scale * scale * stats.attack / attack));
            stats.attack = attack;
        }
        Set<Skill> own = EnumSet.noneOf(Skill.class);
        List<Set<Skill>> worn = new ArrayList<>();
        chosen.forEach((skill, source) -> {
            if (source == Source.CHARACTER) {
                own.add(skill);
            } else {
                worn.add(EnumSet.of(skill));
            }
        });
        return of(stats, own, worn, Mode.PVP);
    }

    /**
     * What the character is worth against another one, whatever its skills. It never leaves the engine: neither the
     * API nor the client may show it.
     */
    public double power() {
        return Math.sqrt(maxHp * (1 + 0.03 * defense) * attack * 1000 / interval * (1 + critChance / 200.0));
    }

    /** What its skills do, ready for one fight (they remember what they did in it). */
    public List<SkillEffect> effects() {
        return SkillEffect.of(this);
    }

    /** Whether the character or one of its items has a skill of this family, at whatever level. */
    public boolean has(Family family) {
        return skill(family) != null;
    }

    /** The skill of this family that the character or its items have (the highest level); null when none. */
    public Skill skill(Family family) {
        return highest(skills, family);
    }

    private static Skill highest(Set<Skill> from, Family family) {
        Skill found = null;
        for (Skill skill : from) {
            if (skill.family() == family && (found == null || skill.level() > found.level())) {
                found = skill;
            }
        }
        return found;
    }

    /**
     * A number of an active skill: that of the character when it has the skill itself, else that of its items (which
     * do not add up). 0 is never returned for a skill that is not there: ask {@link #has} first.
     */
    public int value(Family family, String key) {
        Skill mine = highest(own, family);
        if (mine != null) {
            return mine.value(mode, Source.CHARACTER, key);
        }
        Skill carried = null;
        for (Skill skill : items.keySet()) {
            if (skill.family() == family && (carried == null || skill.level() > carried.level())) {
                carried = skill;
            }
        }
        return carried.value(mode, Source.ITEM, key);
    }

    /**
     * A number of a passive skill: that of the character, once, plus that of each worn item that carries it.
     * 0 when the fighter does not have the skill.
     */
    public int stacked(Family family, String key) {
        Skill mine = highest(own, family);
        int total = mine == null ? 0 : mine.value(mode, Source.CHARACTER, key);
        for (Map.Entry<Skill, Integer> item : items.entrySet()) {
            if (item.getKey().family() == family) {
                total += item.getValue() * item.getKey().value(mode, Source.ITEM, key);
            }
        }
        return total;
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
}
