package org.bogomips.treasureInc.engine.combat;

import org.bogomips.treasureInc.engine.item.Equipment.Skill.Family;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.random.RandomGenerator;

/**
 * The fight of a raid: a party of characters against a {@link Boss}, played at once from start to end like a
 * {@link Combat}, which it follows for everything a character does (its speed, its critical hits, its active skills).
 * <p>
 * Each character attacks every "interval" milliseconds; the boss hits one of those still standing, at random, and
 * every {@link Boss#smashEvery} attacks charges a blow that strikes them all, and now and then fetters one of them,
 * who cannot attack for a while, or shuts itself in its shell (see {@link Boss}). A character whose
 * life falls to zero is out of the fight. The party wins when the boss dies; it loses when every character fell, or
 * after {@value #MAX_DURATION} ms.
 * <p>
 * What a skill does to the boss is shared by the party: one war cry weakens the boss for everyone, one shield bash
 * stuns it (and delays the blow it charges).
 */
public final class RaidCombat extends Fight {

    static final int MAX_DURATION = 180_000;

    /** The two sides of a fight, as written in the events. */
    public static final String CHARACTER = Combat.CHARACTER;
    public static final String BOSS = Combat.MONSTER;

    private final List<Hero> heroes = new ArrayList<>();
    private final BossSide boss;
    private final List<Event> events = new ArrayList<>();
    /** One war cry weakens the boss for the whole party. */
    private final WarCry warCry = new WarCry();
    /** Until when the boss keeps each character from attacking. */
    private final int[] fetteredUntil;

    private RaidCombat(List<Fighter> party, Boss boss, RandomGenerator random) {
        super(random);
        this.boss = new BossSide(boss);
        this.fetteredUntil = new int[party.size()];
        for (int i = 0; i < party.size(); i++) {
            Fighter fighter = party.get(i);
            heroes.add(new Hero(this, fighter, i, fighter.maxHp(), fighter.maxHp()));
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
        heroes.forEach(Hero::start);
        while (boss.alive() && !standing().isEmpty() && time < MAX_DURATION) {
            time += TICK;
            eachStanding(Hero::harmOverTime);
            eachStanding(Hero::healOverTime);
            eachStanding(hero -> {
                if (hero.readyToAttack()) {
                    hero.attack();
                }
            });
            boss.act();
            eachStanding(Hero::checkWounds);
        }
        boolean win = !boss.alive() && !standing().isEmpty();
        List<HeroResult> party = heroes.stream().map(h -> new HeroResult(h.maxHp(), h.hp())).toList();
        return new Result(win, time, boss.hp(), party, List.copyOf(events));
    }

    /** Each character in turn, those standing as long as the boss does. */
    private void eachStanding(Consumer<Hero> action) {
        for (Hero hero : heroes) {
            if (boss.alive() && hero.alive()) {
                action.accept(hero);
            }
        }
    }

    private List<Hero> standing() {
        return heroes.stream().filter(Hero::alive).toList();
    }

    /** The boss, and what it does by itself. */
    private final class BossSide implements Combatant {
        private final Boss boss;
        private int hp;
        private int nextAttack;
        private int attacks;
        /** When the charged blow falls; 0 when the boss charges none. */
        private int smashAt;
        private boolean rage;
        /** When the boss fetters a character next; 0 when it never does. */
        private int nextFetter;
        /** When the boss shuts itself in its shell next; 0 when it never does, or while it is in. */
        private int nextShell;
        /** When the boss comes out of its shell; 0 when it is not in. */
        private int shellUntil;
        /** Until when the boss is dazed, once out of its shell. */
        private int dazedUntil;

        BossSide(Boss boss) {
            this.boss = boss;
            this.hp = boss.hp();
            this.nextAttack = boss.interval();
            this.nextFetter = boss.fetterEvery() > 0 && boss.fetterMs() > 0 ? boss.fetterEvery() / 2 : 0;
            this.nextShell = boss.shell() == null ? 0 : boss.shell().firstMs();
        }

        @Override
        public int hp() {
            return hp;
        }

        @Override
        public int maxHp() {
            return boss.hp();
        }

        void act() {
            if (alive()) {
                anger();
            }
            if (alive() && nextFetter > 0 && time >= nextFetter) {
                fetter();
            }
            if (shellUntil > 0 && time >= shellUntil) {
                comeOut();
            } else if (nextShell > 0 && time >= nextShell && smashAt == 0) {
                shutIn();
            }
            if (shellUntil > 0) {
                return;
            }
            if (alive() && smashAt > 0 && time >= smashAt) {
                smash();
            } else if (alive() && smashAt == 0 && time >= nextAttack) {
                attack();
            }
        }

        private int interval() {
            return rage ? Math.max(Fighter.MIN_INTERVAL, boss.interval() * 100 / boss.rageSpeedPercent())
                    : boss.interval();
        }

        private void strike(Hero hero, int percent) {
            double attack = boss.attack() * percent / 100.0 * (rage ? boss.rageAttackPercent() / 100.0 : 1);
            hero.struck(Blow.plain(this, attack * warCry.share(time)));
        }

        /** Once, when its life falls low enough: the boss attacks faster and harder until the end. */
        private void anger() {
            if (!rage && hp * 100L <= (long) boss.hp() * boss.ragePercent()) {
                rage = true;
                alone(Event.RAGE);
            }
        }

        /** An ordinary attack on one character standing, at random; every few attacks, a blow is charged instead. */
        private void attack() {
            attacks++;
            if (boss.smashEvery() > 0 && attacks % boss.smashEvery() == 0) {
                smashAt = time + boss.chargeMs();
                alone(Event.CHARGE);
                return;
            }
            nextAttack = time + interval();
            List<Hero> standing = standing();
            strike(standing.get(random.nextInt(standing.size())), 100);
        }

        /**
         * A character standing, at random, is fettered: it cannot attack until the fetter falls. One not fettered yet
         * is chosen when there is one.
         */
        private void fetter() {
            nextFetter = time + boss.fetterEvery();
            List<Hero> standing = standing();
            List<Hero> free = standing.stream().filter(h -> time >= fetteredUntil[h.index()]).toList();
            List<Hero> pool = free.isEmpty() ? standing : free;
            Hero target = pool.get(random.nextInt(pool.size()));
            fetteredUntil[target.index()] = time + boss.fetterMs();
            target.holdUntil(fetteredUntil[target.index()]);
            events.add(new Event(time, Event.FETTER, BOSS, target.index(), null, boss.fetterMs(), false, target.hp(), hp));
        }

        /** The charged blow: every character standing is hit. */
        private void smash() {
            smashAt = 0;
            nextAttack = time + interval();
            alone(Event.SMASH);
            eachStanding(hero -> strike(hero, boss.smashPercent()));
        }

        /** The boss shuts itself in its shell: it does not attack until it comes out. */
        private void shutIn() {
            nextShell = 0;
            shellUntil = time + boss.shell().closedMs();
            alone(Event.SHELL, boss.shell().closedMs());
        }

        /** The boss comes out of its shell, dazed: its next attack waits until it recovers. */
        private void comeOut() {
            shellUntil = 0;
            dazedUntil = time + boss.shell().dazedMs();
            nextShell = time + boss.shell().everyMs();
            nextAttack = Math.max(nextAttack, dazedUntil);
            alone(Event.UNSHELL, boss.shell().dazedMs());
        }

        /** What the boss suffers of this damage: hardly any in its shell, more while it is dazed. */
        private int felt(int damage) {
            int percent = shellUntil > 0 ? boss.shell().closedPercent()
                    : time < dazedUntil ? boss.shell().dazedPercent() : 100;
            return percent == 100 || damage <= 0 ? damage : (int) Math.max(1, Math.round(damage * percent / 100.0));
        }

        /** An event that concerns no character. */
        private void alone(String type) {
            alone(type, 0);
        }

        private void alone(String type, int amount) {
            events.add(new Event(time, type, BOSS, -1, null, amount, false, -1, hp));
        }

        @Override
        public int struck(Blow blow) {
            int damage = Math.min(hp, felt(blow.damage(boss.defense())));
            hp -= damage;
            hit(blow.by(), this, blow.skill(), damage, blow.critical());
            return damage;
        }

        @Override
        public void suffer(int damage, Hero by, Family skill) {
            int done = Math.min(hp, felt(damage));
            hp -= done;
            hit(by, this, skill, done, false);
        }

        /** The boss stops attacking for a while; a blow it charges falls later. */
        @Override
        public void stun(int durationMs) {
            nextAttack = Math.max(nextAttack, time) + durationMs;
            if (smashAt > 0) {
                smashAt = Math.max(smashAt, time) + durationMs;
            }
        }
    }

    // ---- what the skills see of the fight

    @Override
    public Combatant target(Hero hero, boolean behind) {
        return boss;
    }

    @Override
    public List<Hero> allies(Hero hero) {
        return heroes;
    }

    @Override
    public void weakenEnemies(Hero by, int attackPercent, int until) {
        warCry.heard(attackPercent, until);
    }

    // ---- what happened

    @Override
    protected void hit(Combatant by, Combatant target, Family skill, int damage, boolean critical) {
        event(Event.HIT, by == boss ? BOSS : CHARACTER, (Hero) (by == boss ? target : by), skill, damage, critical);
    }

    @Override
    protected void healed(Hero hero, Family skill, int amount) {
        event(Event.HEAL, CHARACTER, hero, skill, amount, false);
    }

    @Override
    protected void dodged(Hero hero, Family skill) {
        event(Event.DODGE, CHARACTER, hero, skill, 0, false);
    }

    @Override
    public void used(Hero hero, Family skill) {
        event(Event.SKILL, CHARACTER, hero, skill, 0, false);
    }

    @Override
    protected void fell(Hero hero) {
        event(Event.DOWN, CHARACTER, hero, null, 0, false);
    }

    private void event(String type, String by, Hero hero, Family skill, int amount, boolean critical) {
        events.add(new Event(time, type, by, hero.index(), skill, amount, critical, hero.hp(), boss.hp()));
    }

    /**
     * Something that happened in the fight of a raid.
     *
     * @param time   milliseconds since the fight started
     * @param type   {@link #HIT}, {@link #HEAL}, {@link #DODGE}, {@link #SKILL} (a skill used, with no hit),
     *               {@link #DOWN} (a character fell), {@link #CHARGE} (the boss starts charging its blow),
     *               {@link #SMASH} (the blow falls: the hits on each character follow), {@link #RAGE},
     *               {@link #FETTER} (the character cannot attack for "amount" ms), {@link #SHELL} (the boss shuts
     *               itself in for "amount" ms) or {@link #UNSHELL} (it comes out, dazed for "amount" ms)
     * @param by     who did it: {@link RaidCombat#CHARACTER} or {@link RaidCombat#BOSS}
     * @param hero   the index of the character concerned in the party: the one who acts, or the one the boss hits;
     *               -1 for what concerns the boss alone
     * @param skill  the skill of the character it comes from; null for a plain hit
     * @param amount the damage of a hit, the life of a heal, the milliseconds of a fetter or of a shell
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
        /** The boss shuts itself in its shell for "amount" ms: it does not attack and hardly feels the hits. */
        public static final String SHELL = "shell";
        /** The boss comes out of its shell, dazed for "amount" ms: it does not attack and feels the hits more. */
        public static final String UNSHELL = "unshell";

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
