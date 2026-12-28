package org.bogomips.treasureInc.engine.combat;

import org.bogomips.treasureInc.engine.item.Equipment.Skill.Family;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.random.RandomGenerator;

/**
 * An automatic fight between a character and a monster, played at once from start to end: the client receives what
 * happened, with the time of each event, and shows it.
 * <p>
 * Each side attacks every "interval" milliseconds. The character uses its active skills by itself, when the
 * circumstances call for them (see {@link Hero}); its passive skills are already in its {@link Fighter}.
 * The time moves by steps of {@value #TICK} ms; a fight that lasts more than {@value #MAX_DURATION} ms is lost.
 */
public final class Combat extends Fight {

    static final int MAX_DURATION = 120_000;

    static final int CRIT_PERCENT = 150;
    /** Each point of defense makes a hit this much weaker, in percent of the defense-less damage it leaves. */
    static final int DEFENSE_WEIGHT = 3;

    /** The two sides of a fight, as written in the events. */
    public static final String CHARACTER = "c";
    public static final String MONSTER = "m";

    private final Hero hero;
    private final Foe foe;
    private final WarCry warCry = new WarCry();
    private final List<Event> events = new ArrayList<>();
    private boolean lastStandUsed;

    private Combat(Fighter fighter, int hp, Monster monster, boolean lastStandLeft, RandomGenerator random) {
        super(random);
        this.hero = new Hero(this, fighter, 0, fighter.maxHp(), Math.max(1, Math.min(fighter.maxHp(), hp)));
        this.foe = new Foe(monster);
        if (!lastStandLeft) {
            hero.without(Family.LAST_STAND);
        }
    }

    /**
     * @param hp            the life the character starts the fight with
     * @param lastStandLeft false when the character already used its last stand in this expedition
     */
    public static Result fight(Fighter fighter, int hp, Monster monster, boolean lastStandLeft, RandomGenerator random) {
        return new Combat(fighter, hp, monster, lastStandLeft, random).run();
    }

    /** The damage of a hit of this attack on this defense: at least 1. */
    static int damage(double attack, double defense) {
        return (int) Math.max(1, Math.round(attack * 100 / (100 + DEFENSE_WEIGHT * defense)));
    }

    private Result run() {
        int startHp = hero.hp();
        hero.start();
        while (hero.alive() && foe.alive() && time < MAX_DURATION) {
            time += TICK;
            hero.harmOverTime();
            if (foe.alive()) {
                hero.healOverTime();
            }
            if (foe.alive() && hero.readyToAttack()) {
                hero.attack();
            }
            if (foe.alive() && time >= foe.nextAttack) {
                foe.attack();
            }
            if (hero.alive() && foe.alive()) {
                hero.checkWounds();
            }
        }
        boolean win = !foe.alive() && hero.alive();
        return new Result(win, startHp, win ? hero.hp() : 0, time, lastStandUsed, List.copyOf(events));
    }

    /** The monster. */
    private final class Foe implements Combatant {
        private final Monster monster;
        private int hp;
        private int nextAttack;

        Foe(Monster monster) {
            this.monster = monster;
            this.hp = monster.hp();
            this.nextAttack = monster.interval();
        }

        @Override
        public int hp() {
            return hp;
        }

        @Override
        public int maxHp() {
            return monster.hp();
        }

        void attack() {
            nextAttack = time + monster.interval();
            hero.struck(Blow.plain(this, monster.attack() * warCry.share(time)));
        }

        @Override
        public int struck(Blow blow) {
            int damage = Math.min(hp, blow.damage(monster.defense()));
            hp -= damage;
            hit(blow.by(), this, blow.skill(), damage, blow.critical());
            return damage;
        }

        @Override
        public void suffer(int damage, Hero by, Family skill) {
            int done = Math.min(hp, damage);
            hp -= done;
            hit(by, this, skill, done, false);
        }

        @Override
        public void stun(int durationMs) {
            nextAttack = Math.max(nextAttack, time) + durationMs;
        }
    }

    // ---- what the skills see of the fight

    @Override
    public Combatant target(Hero hero, boolean behind) {
        return foe;
    }

    @Override
    public List<Hero> allies(Hero hero) {
        return List.of(hero);
    }

    @Override
    public void weakenEnemies(Hero by, int attackPercent, int until) {
        warCry.heard(attackPercent, until);
    }

    // ---- what happened

    @Override
    protected void hit(Combatant by, Combatant target, Family skill, int damage, boolean critical) {
        event(Event.HIT, by == foe ? MONSTER : CHARACTER, skill, damage, critical);
    }

    @Override
    protected void healed(Hero hero, Family skill, int amount) {
        event(Event.HEAL, CHARACTER, skill, amount, false);
    }

    @Override
    protected void dodged(Hero hero, Family skill) {
        event(Event.DODGE, CHARACTER, skill, 0, false);
    }

    @Override
    public void used(Hero hero, Family skill) {
        lastStandUsed |= skill == Family.LAST_STAND;
        event(Event.SKILL, CHARACTER, skill, 0, false);
    }

    @Override
    protected void fell(Hero hero) {
        // the end of the fight says it
    }

    private void event(String type, String by, Family skill, int amount, boolean critical) {
        events.add(new Event(time, type, by, skill, amount, critical, hero.hp(), foe.hp()));
    }

    /**
     * Something that happened in a fight.
     *
     * @param time      milliseconds since the fight started
     * @param type      {@link #HIT}, {@link #HEAL}, {@link #DODGE} or {@link #SKILL} (a skill used, with no hit)
     * @param by        who did it: {@link Combat#CHARACTER} or {@link Combat#MONSTER}
     * @param skill     the skill of the character it comes from; null for a plain hit
     * @param amount    the damage of a hit, the life of a heal
     * @param hp        the life of the character afterwards
     * @param monsterHp the life of the monster afterwards
     */
    public record Event(int time, String type, String by, Family skill, int amount, boolean critical, int hp,
                        int monsterHp) {

        public static final String HIT = "hit";
        public static final String HEAL = "heal";
        public static final String DODGE = "dodge";
        public static final String SKILL = "skill";

        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("t", time);
            m.put("type", type);
            m.put("by", by);
            if (skill != null) {
                m.put("skill", skill.id());
            }
            if (amount != 0) {
                m.put("amount", amount);
            }
            if (critical) {
                m.put("crit", true);
            }
            m.put("hp", hp);
            m.put("monsterHp", monsterHp);
            return m;
        }
    }

    /**
     * @param win           false when the character died, or when the fight lasted too long
     * @param hpStart       the life of the character when the fight started
     * @param hpEnd         its life at the end: 0 when the fight is lost
     * @param duration      milliseconds
     * @param lastStandUsed true when the character used its last stand in this fight
     */
    public record Result(boolean win, int hpStart, int hpEnd, int duration, boolean lastStandUsed, List<Event> events) {

        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("win", win);
            m.put("duration", duration);
            m.put("hpStart", hpStart);
            m.put("hpEnd", hpEnd);
            m.put("events", events.stream().map(Event::toMap).toList());
            return m;
        }
    }
}
