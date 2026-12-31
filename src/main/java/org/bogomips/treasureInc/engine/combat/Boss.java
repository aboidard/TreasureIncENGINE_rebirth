package org.bogomips.treasureInc.engine.combat;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The boss of a raid, fought by a party of characters at once (see {@link RaidCombat}). Like a {@link Monster}, its
 * strength comes from the level of the raid; its life also grows with the size of the party, so that a bigger party
 * does not make it easier.
 * <ul>
 * <li>it hits one of the characters still standing, at random;</li>
 * <li>every {@link #smashEvery} attacks, it charges a big blow for {@link #chargeMs} ms, then strikes every
 * character standing at {@link #smashPercent} % of its attack;</li>
 * <li>below {@link #ragePercent} % of its life it gets angry, once: it attacks {@link #rageSpeedPercent} % as fast,
 * {@link #rageAttackPercent} % as hard;</li>
 * <li>every {@link #fetterEvery} ms (the first time after half of it) it fetters a character standing, at random:
 * that character cannot attack for {@link #fetterMs} ms. 0: it never does.</li>
 * </ul>
 *
 * @param kind     which boss it is; the client draws it from this id: never rename one
 * @param interval milliseconds between two attacks, before its rage
 */
public record Boss(String kind, String name, int hp, int attack, int defense, int interval, int smashEvery,
                   int smashPercent, int chargeMs, int ragePercent, int rageSpeedPercent, int rageAttackPercent,
                   int fetterEvery, int fetterMs) {

    /** The party a boss is made for: its life is given for so many characters. */
    public static final int BASE_PARTY = 3;

    /**
     * A kind of boss: its life, attack and defense are in percent of those of an average monster of the first floor
     * of the level of the raid (see {@link Monster#scale}). xpPercent: the experience of its raid, in percent of that
     * of an expedition of the same level that went down every floor.
     */
    record Kind(String id, String name, int hp, int attack, int defense, int interval, int smashEvery,
                int smashPercent, int chargeMs, int ragePercent, int rageSpeedPercent, int rageAttackPercent,
                int fetterEvery, int fetterMs, int xpPercent) {
    }

    /** Fulbubulg the terrible, the cave troll of Gardakan: made for 3 characters of level 20, in a raid of level 3. */
    public static final String FULBUBULG = "fulbubulg";

    /**
     * The poule-phoque, half hen, half seal: the boss of the first level: a close fight for 3 characters
     * of level 5 wearing uncommon equipment everywhere. It never fetters anyone.
     */
    public static final String POULE_PHOQUE = "poule_phoque";

    static final List<Kind> KINDS = List.of(
            new Kind(FULBUBULG, "Fulbubulg le terrible", 1813, 67, 67, 2600, 4, 150, 1500, 30, 140, 125,
                    12_000, 5_000, 100),
            new Kind(POULE_PHOQUE, "Poule-phoque", 13000, 1100, 500, 2600, 4, 150, 1500, 30, 120, 110,
                    0, 0, 200));

    /** Whether a boss of this id exists. */
    public static boolean exists(String kind) {
        return kind != null && KINDS.stream().anyMatch(k -> k.id().equals(kind));
    }

    /**
     * The experience of a raid against this boss, in percent of that of an expedition of the same level that went down
     * every floor; 100 for an unknown boss.
     */
    public static int xpPercent(String kind) {
        return KINDS.stream().filter(k -> k.id().equals(kind)).mapToInt(Kind::xpPercent).findFirst().orElse(100);
    }

    /** The ids of the bosses, in the order they were added. */
    public static List<String> kinds() {
        return KINDS.stream().map(Kind::id).toList();
    }

    /**
     * The boss of this id, for a raid of this level and a party of this size.
     *
     * @throws IllegalArgumentException when there is no such boss
     */
    public static Boss of(String kind, int level, int partySize) {
        Kind found = KINDS.stream().filter(k -> k.id().equals(kind)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("unknown boss: " + kind));
        int scale = Monster.scale(level, 1);
        int party = Math.max(1, partySize);
        long hp = (long) Monster.HP * scale * found.hp() * party / BASE_PARTY;
        long attack = (Monster.ATTACK * 100L + (long) Monster.ATTACK_PER_SCALE * scale) * found.attack();
        return new Boss(found.id(), found.name(),
                (int) Math.max(1, Math.min(Integer.MAX_VALUE, Math.round(hp / 10_000.0))),
                (int) Math.max(1, Math.round(attack / 10_000.0)),
                Math.round(scale * found.defense() / 10_000f),
                found.interval(), found.smashEvery(), found.smashPercent(), found.chargeMs(), found.ragePercent(),
                found.rageSpeedPercent(), found.rageAttackPercent(), found.fetterEvery(), found.fetterMs());
    }

    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("kind", kind);
        m.put("name", name);
        m.put("hp", hp);
        m.put("attack", attack);
        m.put("defense", defense);
        m.put("interval", interval);
        m.put("smashEvery", smashEvery);
        m.put("chargeMs", chargeMs);
        m.put("ragePercent", ragePercent);
        m.put("fetterMs", fetterMs);
        return m;
    }
}
