package org.bogomips.treasureInc.engine.combat;

import org.bogomips.treasureInc.engine.item.Equipment.Skill.Family;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.random.RandomGenerator;

/**
 * The fight of a raid: a party of characters against a {@link Boss}, played at once from start to end like a
 * {@link Combat}, which it follows for everything a character does (its speed, its critical hits, its active skills).
 * <p>
 * Each character attacks every "interval" milliseconds; the boss hits one of those still standing, at random, and
 * every {@link Boss#smashEvery} attacks charges a blow that strikes them all, and now and then fetters one of them,
 * who cannot attack for a while (see {@link Boss}). A character whose
 * life falls to zero is out of the fight. The party wins when the boss dies; it loses when every character fell, or
 * after {@value #MAX_DURATION} ms.
 * <p>
 * What a skill does to the boss is shared by the party: one war cry weakens the boss for everyone, one shield bash
 * stuns it (and delays the blow it charges).
 */
public final class RaidCombat {

    static final int TICK = Combat.TICK;
    static final int MAX_DURATION = 180_000;

    /** The two sides of a fight, as written in the events. */
    public static final String CHARACTER = Combat.CHARACTER;
    public static final String BOSS = Combat.MONSTER;

    private final Boss boss;
    private final RandomGenerator random;
    private final List<Hero> heroes = new ArrayList<>();
    private final List<Event> events = new ArrayList<>();

    private int time;
    private int bossHp;
    private int nextBossAttack;
    private int bossAttacks;
    /** When the charged blow falls; 0 when the boss charges none. */
    private int smashAt;
    private boolean rage;
    private int warCryUntil;
    /** What the boss attack is worth while a war cry lasts: that of the strongest cry of the party, in percent. */
    private int warCryPercent = 100;
    /** When the boss fetters a character next; 0 when it never does. */
    private int nextFetter;

    private RaidCombat(List<Fighter> party, Boss boss, RandomGenerator random) {
        this.boss = boss;
        this.random = random;
        this.bossHp = boss.hp();
        for (int i = 0; i < party.size(); i++) {
            heroes.add(new Hero(i, party.get(i)));
        }
    }

    /**
     * @param party the characters, in the order the client places them: the events name them by their index there
     */
    public static Result fight(List<Fighter> party, Boss boss, RandomGenerator random) {
        if (party.isEmpty()) {
            throw new IllegalArgumentException("a raid needs a party");
        }
        return new RaidCombat(party, boss, random).run();
    }

    private Result run() {
        start();
        while (bossHp > 0 && standing() > 0 && time < MAX_DURATION) {
            time += TICK;
            for (Hero hero : heroes) {
                if (bossHp > 0 && hero.alive()) {
                    hero.poison();
                }
            }
            for (Hero hero : heroes) {
                if (bossHp > 0 && hero.alive() && hero.nextAura > 0 && time >= hero.nextAura) {
                    hero.aura();
                }
            }
            for (Hero hero : heroes) {
                if (bossHp > 0 && hero.alive() && time >= hero.nextAttack) {
                    hero.attack();
                }
            }
            if (bossHp > 0) {
                anger();
            }
            if (bossHp > 0 && nextFetter > 0 && time >= nextFetter) {
                fetter();
            }
            if (bossHp > 0 && smashAt > 0 && time >= smashAt) {
                smash();
            } else if (bossHp > 0 && smashAt == 0 && time >= nextBossAttack) {
                bossAttack();
            }
            for (Hero hero : heroes) {
                if (bossHp > 0 && hero.alive()) {
                    hero.wounded();
                }
            }
        }
        boolean win = bossHp <= 0 && standing() > 0;
        List<HeroResult> party = heroes.stream().map(h -> new HeroResult(h.fighter.maxHp(), h.hp)).toList();
        return new Result(win, time, bossHp, party, List.copyOf(events));
    }

    private int standing() {
        return (int) heroes.stream().filter(Hero::alive).count();
    }

    private void start() {
        nextBossAttack = boss.interval();
        nextFetter = boss.fetterEvery() > 0 && boss.fetterMs() > 0 ? boss.fetterEvery() / 2 : 0;
        for (Hero hero : heroes) {
            hero.start();
        }
    }

    /** The boss stops attacking for a while; a blow it charges falls later. */
    private void stun(int duration) {
        nextBossAttack = Math.max(nextBossAttack, time) + duration;
        if (smashAt > 0) {
            smashAt = Math.max(smashAt, time) + duration;
        }
    }

    private int bossInterval() {
        return rage ? Math.max(Fighter.MIN_INTERVAL, boss.interval() * 100 / boss.rageSpeedPercent())
                : boss.interval();
    }

    private double bossAttack(int percent) {
        double attack = boss.attack() * percent / 100.0 * (rage ? boss.rageAttackPercent() / 100.0 : 1);
        return attack * (time < warCryUntil ? warCryPercent / 100.0 : 1);
    }

    /** Once, when its life falls low enough: the boss attacks faster and harder until the end. */
    private void anger() {
        if (!rage && bossHp * 100L <= (long) boss.hp() * boss.ragePercent()) {
            rage = true;
            events.add(new Event(time, Event.RAGE, BOSS, -1, null, 0, false, -1, bossHp));
        }
    }

    /** An ordinary attack on one character standing, at random; every few attacks, a blow is charged instead. */
    private void bossAttack() {
        bossAttacks++;
        if (boss.smashEvery() > 0 && bossAttacks % boss.smashEvery() == 0) {
            smashAt = time + boss.chargeMs();
            events.add(new Event(time, Event.CHARGE, BOSS, -1, null, 0, false, -1, bossHp));
            return;
        }
        nextBossAttack = time + bossInterval();
        List<Hero> standing = heroes.stream().filter(Hero::alive).toList();
        Hero target = standing.get(random.nextInt(standing.size()));
        target.receive(bossAttack(100));
    }

    /**
     * A character standing, at random, is fettered: it cannot attack until the fetter falls. One not fettered yet is
     * chosen when there is one.
     */
    private void fetter() {
        nextFetter = time + boss.fetterEvery();
        List<Hero> standing = heroes.stream().filter(Hero::alive).toList();
        List<Hero> free = standing.stream().filter(h -> time >= h.fetteredUntil).toList();
        List<Hero> pool = free.isEmpty() ? standing : free;
        Hero target = pool.get(random.nextInt(pool.size()));
        target.fetteredUntil = time + boss.fetterMs();
        target.nextAttack = Math.max(target.nextAttack, target.fetteredUntil);
        events.add(new Event(time, Event.FETTER, BOSS, target.index, null, boss.fetterMs(), false, target.hp, bossHp));
    }

    /** The charged blow: every character standing is hit. */
    private void smash() {
        smashAt = 0;
        nextBossAttack = time + bossInterval();
        events.add(new Event(time, Event.SMASH, BOSS, -1, null, 0, false, -1, bossHp));
        for (Hero hero : heroes) {
            if (hero.alive() && bossHp > 0) {
                hero.receive(bossAttack(boss.smashPercent()));
            }
        }
    }

    /** A character of the party and what it did in the fight so far: its own part of {@link Combat}. */
    private final class Hero {
        final int index;
        final Fighter fighter;
        int hp;
        int nextAttack;
        int attacks;
        boolean lastStandLeft;
        boolean finishUsed;
        boolean secondWindUsed;
        boolean berserkUsed;
        int engagementUntil;
        int berserkUntil;
        int untouchableUntil;
        int nextShieldBash;
        int nextDrain;
        int nextAura;
        int nextPoison;
        int poisonUntil;
        int nextPoisonTick;
        /** Until when the boss keeps it from attacking. */
        int fetteredUntil;

        Hero(int index, Fighter fighter) {
            this.index = index;
            this.fighter = fighter;
            this.hp = fighter.maxHp();
            this.lastStandLeft = fighter.has(Family.LAST_STAND);
            this.nextAura = fighter.has(Family.HEALING_AURA) ? fighter.value(Family.HEALING_AURA, "everyMs") : 0;
        }

        boolean alive() {
            return hp > 0;
        }

        void start() {
            nextAttack = fighter.interval();
            if (fighter.has(Family.ENGAGEMENT)) {
                engagementUntil = fighter.value(Family.ENGAGEMENT, "durationMs");
                skill(Family.ENGAGEMENT);
            }
            if (fighter.has(Family.WAR_CRY)) {
                warCryUntil = Math.max(warCryUntil, fighter.value(Family.WAR_CRY, "durationMs"));
                warCryPercent = Math.min(warCryPercent, fighter.value(Family.WAR_CRY, "attackPercent"));
                skill(Family.WAR_CRY);
            }
            if (fighter.has(Family.AMBUSH)) {
                hit(fighter.value(Family.AMBUSH, "damagePercent"), Family.AMBUSH, false);
            }
        }

        void attack() {
            attacks++;
            nextAttack = time + (time < berserkUntil ? fighter.interval() * 100 / fighter.value(Family.BERSERK, "speedPercent")
                    : fighter.interval());
            if (fighter.has(Family.FINISH_HIM) && !finishUsed
                    && bossHp * 100L < (long) boss.hp() * fighter.value(Family.FINISH_HIM, "lifePercent")) {
                finishUsed = true;
                hit(fighter.value(Family.FINISH_HIM, "damagePercent"), Family.FINISH_HIM, true);
            } else if (fighter.has(Family.DRAIN) && time >= nextDrain && hp < fighter.maxHp()) {
                nextDrain = time + fighter.value(Family.DRAIN, "everyMs");
                int damage = hit(100, Family.DRAIN, false);
                heal(damage > 0 ? Math.max(1, Math.round(damage * fighter.value(Family.DRAIN, "percent") / 100f)) : 0, Family.DRAIN);
            } else {
                hit(100, null, false);
            }
            if (bossHp > 0 && fighter.has(Family.DOUBLE_STRIKE) && attacks % fighter.value(Family.DOUBLE_STRIKE, "every") == 0) {
                hit(100, Family.DOUBLE_STRIKE, false);
            }
            if (bossHp > 0 && fighter.has(Family.POISON) && time >= nextPoison) {
                nextPoison = time + fighter.value(Family.POISON, "everyMs");
                poisonBoss();
            } else if (bossHp > 0 && fighter.owns(Family.POISON)
                    && random.nextInt(100) < fighter.value(Family.POISON, "chance")) {
                // the character itself, not its items, also poisons on some of its attacks
                poisonBoss();
            }
            if (bossHp > 0 && fighter.has(Family.SHIELD_BASH) && time >= nextShieldBash
                    && random.nextInt(100) < fighter.value(Family.SHIELD_BASH, "chance")) {
                nextShieldBash = time + fighter.value(Family.SHIELD_BASH, "cooldownMs");
                stun(fighter.value(Family.SHIELD_BASH, "stunMs"));
                skill(Family.SHIELD_BASH);
            }
        }

        private void poisonBoss() {
            poisonUntil = time + fighter.value(Family.POISON, "durationMs");
            nextPoisonTick = time + fighter.value(Family.POISON, "tickMs");
            skill(Family.POISON);
        }

        /** A hit of this character on the boss; returns the damage done. */
        int hit(int percent, Family skill, boolean critical) {
            boolean crit = critical || (fighter.critChance() > 0 && random.nextInt(100) < fighter.critChance());
            double attack = fighter.attack() * percent / 100.0 * (crit && !critical ? Combat.CRIT_PERCENT / 100.0 : 1);
            int damage = Math.min(bossHp, Combat.damage(attack, boss.defense()));
            bossHp -= damage;
            events.add(new Event(time, Event.HIT, CHARACTER, index, skill, damage, crit, hp, bossHp));
            return damage;
        }

        /** A blow of the boss on this character, of this attack. */
        void receive(double attack) {
            if (time < untouchableUntil) {
                events.add(new Event(time, Event.DODGE, CHARACTER, index, Family.LAST_STAND, 0, false, hp, bossHp));
                return;
            }
            if (fighter.dodgeChance() > 0 && random.nextInt(100) < fighter.dodgeChance()) {
                events.add(new Event(time, Event.DODGE, CHARACTER, index, Family.DODGE, 0, false, hp, bossHp));
                return;
            }
            double defense = fighter.defense()
                    * (time < engagementUntil ? fighter.value(Family.ENGAGEMENT, "defensePercent") / 100.0 : 1);
            int damage = Math.min(hp, Combat.damage(attack, defense));
            hp -= damage;
            boolean saved = hp <= 0 && lastStandLeft;
            if (saved) {
                hp = 1;
            }
            events.add(new Event(time, Event.HIT, BOSS, index, null, damage, false, hp, bossHp));
            if (saved) {
                lastStandLeft = false;
                untouchableUntil = time + fighter.value(Family.LAST_STAND, "durationMs");
                skill(Family.LAST_STAND);
            }
            if (hp <= 0) {
                events.add(new Event(time, Event.DOWN, CHARACTER, index, null, 0, false, 0, bossHp));
                return;
            }
            if (fighter.thornsPercent() > 0) {
                int back = Math.min(bossHp, Math.max(1, Math.round(damage * fighter.thornsPercent() / 100f)));
                bossHp -= back;
                events.add(new Event(time, Event.HIT, CHARACTER, index, Family.THORNS, back, false, hp, bossHp));
            }
            if (bossHp > 0 && fighter.has(Family.RIPOSTE) && random.nextInt(100) < fighter.value(Family.RIPOSTE, "chance")) {
                hit(fighter.value(Family.RIPOSTE, "percent"), Family.RIPOSTE, false);
            }
        }

        void poison() {
            if (time <= poisonUntil && nextPoisonTick > 0 && time >= nextPoisonTick) {
                nextPoisonTick += fighter.value(Family.POISON, "tickMs");
                int damage = Math.min(bossHp,
                        Math.max(1, Math.round(fighter.attack() * fighter.value(Family.POISON, "percent") / 100f)));
                bossHp -= damage;
                events.add(new Event(time, Event.HIT, CHARACTER, index, Family.POISON, damage, false, hp, bossHp));
            }
        }

        void wounded() {
            if (fighter.has(Family.BERSERK) && !berserkUsed
                    && hp * 100 <= fighter.maxHp() * fighter.value(Family.BERSERK, "lifePercent")) {
                berserkUsed = true;
                berserkUntil = time + fighter.value(Family.BERSERK, "durationMs");
                skill(Family.BERSERK);
            }
            if (fighter.has(Family.SECOND_WIND) && !secondWindUsed
                    && hp * 100 <= fighter.maxHp() * fighter.value(Family.SECOND_WIND, "lifePercent")) {
                secondWindUsed = true;
                heal(Math.round(fighter.maxHp() * fighter.value(Family.SECOND_WIND, "healPercent") / 100f), Family.SECOND_WIND);
            }
        }

        /** The healing aura: each character standing of the party recovers a part of its own highest life. */
        void aura() {
            nextAura = time + fighter.value(Family.HEALING_AURA, "everyMs");
            int percent = fighter.value(Family.HEALING_AURA, "percent");
            for (Hero ally : heroes) {
                if (ally.alive() && ally.hp < ally.fighter.maxHp()) {
                    ally.heal(Math.max(1, Math.round(ally.fighter.maxHp() * percent / 100f)), Family.HEALING_AURA);
                }
            }
        }

        void heal(int amount, Family skill) {
            int healed = Math.min(fighter.maxHp() - hp, Math.max(0, amount));
            hp += healed;
            events.add(new Event(time, Event.HEAL, CHARACTER, index, skill, healed, false, hp, bossHp));
        }

        void skill(Family skill) {
            events.add(new Event(time, Event.SKILL, CHARACTER, index, skill, 0, false, hp, bossHp));
        }
    }

    /**
     * Something that happened in the fight of a raid.
     *
     * @param time   milliseconds since the fight started
     * @param type   {@link #HIT}, {@link #HEAL}, {@link #DODGE}, {@link #SKILL} (a skill used, with no hit),
     *               {@link #DOWN} (a character fell), {@link #CHARGE} (the boss starts charging its blow),
     *               {@link #SMASH} (the blow falls: the hits on each character follow), {@link #RAGE} or
     *               {@link #FETTER} (the character cannot attack for "amount" ms)
     * @param by     who did it: {@link RaidCombat#CHARACTER} or {@link RaidCombat#BOSS}
     * @param hero   the index of the character concerned in the party: the one who acts, or the one the boss hits;
     *               -1 for what concerns the boss alone
     * @param skill  the skill of the character it comes from; null for a plain hit
     * @param amount the damage of a hit, the life of a heal
     * @param hp     the life of that character afterwards; -1 when no character is concerned
     * @param bossHp the life of the boss afterwards
     */
    public record Event(int time, String type, String by, int hero, Family skill, int amount, boolean critical,
                        int hp, int bossHp) {

        public static final String HIT = Combat.Event.HIT;
        public static final String HEAL = Combat.Event.HEAL;
        public static final String DODGE = Combat.Event.DODGE;
        public static final String SKILL = Combat.Event.SKILL;
        public static final String DOWN = "down";
        public static final String CHARGE = "charge";
        public static final String SMASH = "smash";
        public static final String RAGE = "rage";
        /** The boss fetters a character: it cannot attack for "amount" ms. */
        public static final String FETTER = "fetter";

        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("t", time);
            m.put("type", type);
            m.put("by", by);
            if (hero >= 0) {
                m.put("hero", hero);
            }
            if (skill != null) {
                m.put("skill", skill.id());
            }
            if (amount != 0) {
                m.put("amount", amount);
            }
            if (critical) {
                m.put("crit", true);
            }
            if (hp >= 0) {
                m.put("hp", hp);
            }
            m.put("bossHp", bossHp);
            return m;
        }
    }

    /** A character at the end of the fight: the life it started with (all of it) and the life left to it. */
    public record HeroResult(int maxHp, int hpEnd) {

        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("maxHp", maxHp);
            m.put("hpEnd", hpEnd);
            return m;
        }
    }

    /**
     * @param win      true when the boss died while a character still stood
     * @param duration milliseconds
     * @param bossHp   the life left to the boss: 0 when it died
     * @param party    each character, in the order of the party
     */
    public record Result(boolean win, int duration, int bossHp, List<HeroResult> party, List<Event> events) {

        /** How many characters of the party are still standing at the end. */
        public int standing() {
            return (int) party.stream().filter(h -> h.hpEnd() > 0).count();
        }

        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("win", win);
            m.put("duration", duration);
            m.put("bossHp", bossHp);
            m.put("party", party.stream().map(HeroResult::toMap).toList());
            m.put("events", events.stream().map(Event::toMap).toList());
            return m;
        }
    }
}
