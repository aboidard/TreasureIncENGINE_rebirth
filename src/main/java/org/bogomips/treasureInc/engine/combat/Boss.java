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
 * <li>some shut themselves in their {@link Shell} now and then.</li>
 * </ul>
 *
 * @param kind     which boss it is; the client draws it from this id: never rename one
 * @param interval milliseconds between two attacks, before its rage
 * @param shell    how it shuts itself in; null for a boss that never does
 */
public record Boss(String kind, String name, int hp, int attack, int defense, int interval, int smashEvery,
                   int smashPercent, int chargeMs, int ragePercent, int rageSpeedPercent, int rageAttackPercent,
                   int fetterEvery, int fetterMs, Shell shell) {

    /**
     * The shell a boss shuts itself in: it does not attack meanwhile and hardly feels the hits; when it comes out it is
     * dazed: it does not attack for a while either, and feels them more. It never does while it charges its big blow:
     * it waits until the blow fell.
     *
     * @param firstMs       when it shuts itself in for the first time, since the start of the fight
     * @param everyMs       how long after coming out it shuts itself in again
     * @param closedMs      how long it stays in
     * @param closedPercent what it suffers of any damage meanwhile, in percent (at least 1)
     * @param dazedMs       how long it is dazed when it comes out
     * @param dazedPercent  what it suffers of any damage meanwhile, in percent
     */
    public record Shell(int firstMs, int everyMs, int closedMs, int closedPercent, int dazedMs, int dazedPercent) {
    }

    /** A boss without a shell. */
    public Boss(String kind, String name, int hp, int attack, int defense, int interval, int smashEvery,
                int smashPercent, int chargeMs, int ragePercent, int rageSpeedPercent, int rageAttackPercent,
                int fetterEvery, int fetterMs) {
        this(kind, name, hp, attack, defense, interval, smashEvery, smashPercent, chargeMs, ragePercent,
                rageSpeedPercent, rageAttackPercent, fetterEvery, fetterMs, null);
    }

    /** The party a boss is made for: its life is given for so many characters. */
    public static final int BASE_PARTY = 3;

    /**
     * A kind of boss: its life, attack and defense are in percent of those of an average monster of the first floor
     * of the level of the raid (see {@link Monster#scale}). xpPercent: the experience of its raid, in percent of that
     * of an expedition of the same level that went down every floor. loot: the chances of each rarity of the items of
     * its chest, in per mille from common to legendary; null: those of the level of the raid.
     */
    record Kind(String id, String name, int hp, int attack, int defense, int interval, int smashEvery,
                int smashPercent, int chargeMs, int ragePercent, int rageSpeedPercent, int rageAttackPercent,
                int fetterEvery, int fetterMs, int xpPercent, Shell shell, List<Integer> loot) {

        /** A boss without a shell, whose chest has the usual chances of the level of its raid. */
        Kind(String id, String name, int hp, int attack, int defense, int interval, int smashEvery,
             int smashPercent, int chargeMs, int ragePercent, int rageSpeedPercent, int rageAttackPercent,
             int fetterEvery, int fetterMs, int xpPercent) {
            this(id, name, hp, attack, defense, interval, smashEvery, smashPercent, chargeMs, ragePercent,
                    rageSpeedPercent, rageAttackPercent, fetterEvery, fetterMs, xpPercent, null, null);
        }
    }

    /** Fulbubulg the terrible, the cave troll of Gardakan: made for 3 characters of level 20, in a raid of level 3. */
    public static final String FULBUBULG = "fulbubulg";

    /**
     * The poule-phoque, half hen, half seal: the boss of the first level: a close fight for 3 characters
     * of level 5 wearing uncommon equipment everywhere. It never fetters anyone.
     */
    public static final String POULE_PHOQUE = "poule_phoque";

    /**
     * The crabe-coffre, a crab living in a chest: the boss of the second level, for 3 characters of level 12. It shuts
     * itself in its chest, then comes out dazed: that is when to hit it. Its items are uncommon, one out of ten rare.
     */
    public static final String CRABE_COFFRE = "crabe_coffre";

    static final List<Kind> KINDS = List.of(
            new Kind(FULBUBULG, "Fulbubulg le terrible", 1813, 67, 67, 2600, 4, 150, 1500, 30, 140, 125,
                    12_000, 5_000, 100),
            new Kind(POULE_PHOQUE, "Poule-phoque", 13000, 1100, 500, 2600, 4, 150, 1500, 30, 120, 110,
                    0, 0, 200),
            new Kind(CRABE_COFFRE, "Crabe-coffre", 3077, 241, 188, 2600, 4, 150, 1500, 30, 125, 115,
                    0, 0, 150, new Shell(8_000, 11_000, 4_000, 15, 3_000, 150), List.of(0, 900, 100, 0, 0)));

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

    /**
     * The chances of each rarity of the items of the chest of this boss, in per mille from common to legendary; null
     * when they are those of the level of the raid (or for an unknown boss).
     */
    public static List<Integer> loot(String kind) {
        return KINDS.stream().filter(k -> k.id().equals(kind)).findFirst().map(Kind::loot).orElse(null);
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
                found.rageSpeedPercent(), found.rageAttackPercent(), found.fetterEvery(), found.fetterMs(),
                found.shell());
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
