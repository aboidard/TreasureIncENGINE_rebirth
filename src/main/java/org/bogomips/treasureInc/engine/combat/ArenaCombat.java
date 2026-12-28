package org.bogomips.treasureInc.engine.combat;

import org.bogomips.treasureInc.engine.item.Equipment.Skill.Family;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.random.RandomGenerator;

/**
 * The fight of two teams of the arena, played at once from start to end like a {@link RaidCombat}: everyone attacks at
 * its own speed, with its own skills and their numbers against players.
 * <p>
 * The first {@value #FRONT} of a team stand in front of the others: hits go to one of those still standing there, at
 * random, then to those behind once the front is empty (an ambush does the opposite). Neither a side nor a place gives an
 * advantage: the ten act in an order drawn again at each step.
 * <p>
 * The fight ends when a team is out, or when the time is up: the team that lost the smallest share of its life wins. The
 * defender wins a tie.
 */
public final class ArenaCombat extends Fight {

    /** How many characters a team has. */
    public static final int TEAM = 5;
    /** How many of them stand in front: the first ones. */
    public static final int FRONT = 2;

    /**
     * @param lifePercent the life of everyone, in percent of that of an expedition: a fight lasts longer
     * @param maxDuration milliseconds before the time is up
     */
    public record Rules(int lifePercent, int maxDuration) {
    }

    private final Rules rules;
    /** The five who attack, then the five who defend: the events name them by their index here. */
    private final List<Hero> heroes = new ArrayList<>();
    /** The war cries each side hears: those of the other one. */
    private final WarCry[] warCries = {new WarCry(), new WarCry()};
    /** Null for a fight nobody will watch. */
    private final List<Event> events;

    private ArenaCombat(List<Fighter> attackers, List<Fighter> defenders, Rules rules, RandomGenerator random,
                        boolean told) {
        super(random);
        this.rules = rules;
        this.events = told ? new ArrayList<>() : null;
        for (List<Fighter> team : List.of(attackers, defenders)) {
            if (team.size() != TEAM) {
                throw new IllegalArgumentException("a team of the arena has " + TEAM + " characters");
            }
            for (Fighter fighter : team) {
                int life = Math.max(1, Math.round(fighter.maxHp() * rules.lifePercent() / 100f));
                heroes.add(new Hero(this, fighter, heroes.size(), life, life));
            }
        }
    }

    /** The fight and all that happened in it. */
    public static Result fight(List<Fighter> attackers, List<Fighter> defenders, Rules rules, RandomGenerator random) {
        return new ArenaCombat(attackers, defenders, rules, random, true).run();
    }

    /** Only whether the attackers win: for the fights played to know how strong an opponent is. */
    public static boolean attackersWin(List<Fighter> attackers, List<Fighter> defenders, Rules rules,
                                       RandomGenerator random) {
        return new ArenaCombat(attackers, defenders, rules, random, false).run().win();
    }

    private Result run() {
        List<Hero> order = new ArrayList<>(heroes);
        heroes.forEach(Hero::prepare);
        shuffle(order);
        for (Hero hero : order) {
            if (hero.alive() && bothStand()) {
                hero.strikeFirst();
            }
        }
        while (bothStand() && time < rules.maxDuration()) {
            time += TICK;
            shuffle(order);
            for (Hero hero : order) {
                if (bothStand()) {
                    act(hero);
                }
            }
            for (Hero hero : heroes) {
                if (hero.alive() && bothStand()) {
                    hero.checkWounds();
                }
            }
        }
        return new Result(attackersWin(), time, bothStand(), ends(0), ends(1),
                events == null ? List.of() : List.copyOf(events));
    }

    /** The poison of a character goes on without it. */
    private void act(Hero hero) {
        hero.harmOverTime();
        if (hero.alive() && bothStand()) {
            hero.healOverTime();
            if (hero.readyToAttack()) {
                hero.attack();
            }
        }
    }

    /** Fisher-Yates, with the luck of the fight: the same seed gives the same fight. */
    private void shuffle(List<Hero> order) {
        for (int i = order.size() - 1; i > 0; i--) {
            int j = random.nextInt(i + 1);
            Hero hero = order.get(i);
            order.set(i, order.get(j));
            order.set(j, hero);
        }
    }

    private boolean bothStand() {
        return stands(0) && stands(1);
    }

    private boolean stands(int side) {
        for (Hero hero : side(side)) {
            if (hero.alive()) {
                return true;
            }
        }
        return false;
    }

    /** Those who attack (0) or who defend (1). */
    private List<Hero> side(int side) {
        return heroes.subList(side * TEAM, (side + 1) * TEAM);
    }

    private static int sideOf(Hero hero) {
        return hero.index() / TEAM;
    }

    /** Whether the attackers keep a greater share of their life than the defenders: never on a tie. */
    private boolean attackersWin() {
        return life(0, false) * life(1, true) > life(1, false) * life(0, true);
    }

    private long life(int side, boolean highest) {
        return side(side).stream().mapToLong(hero -> highest ? hero.maxHp() : hero.hp()).sum();
    }

    private List<HeroEnd> ends(int side) {
        return side(side).stream().map(hero -> new HeroEnd(hero.maxHp(), hero.hp())).toList();
    }

    // ---- what the skills see of the fight

    @Override
    public Combatant target(Hero hero, boolean behind) {
        List<Hero> enemies = side(1 - sideOf(hero));
        List<Hero> front = enemies.subList(0, FRONT);
        List<Hero> back = enemies.subList(FRONT, TEAM);
        Hero found = oneOf(behind ? back : front);
        return found != null ? found : oneOf(behind ? front : back);
    }

    /** One of those still standing, at random; null when none is. */
    private Hero oneOf(List<Hero> row) {
        List<Hero> standing = new ArrayList<>(row.size());
        for (Hero hero : row) {
            if (hero.alive()) {
                standing.add(hero);
            }
        }
        return standing.isEmpty() ? null : standing.get(random.nextInt(standing.size()));
    }

    @Override
    public List<Hero> allies(Hero hero) {
        return side(sideOf(hero));
    }

    @Override
    public void weakenEnemies(Hero by, int attackPercent, int until) {
        warCries[1 - sideOf(by)].heard(attackPercent, until);
    }

    @Override
    protected double weakness(Hero hero) {
        return warCries[sideOf(hero)].share(time);
    }

    // ---- what happened

    @Override
    protected void hit(Combatant by, Combatant target, Family skill, int damage, boolean critical) {
        event(Event.HIT, (Hero) by, (Hero) target, skill, damage, critical);
    }

    @Override
    protected void healed(Hero hero, Family skill, int amount) {
        event(Event.HEAL, hero, hero, skill, amount, false);
    }

    @Override
    protected void dodged(Hero hero, Family skill) {
        event(Event.DODGE, hero, hero, skill, 0, false);
    }

    @Override
    public void used(Hero hero, Family skill) {
        event(Event.SKILL, hero, hero, skill, 0, false);
    }

    @Override
    protected void fell(Hero hero) {
        event(Event.DOWN, hero, hero, null, 0, false);
    }

    private void event(String type, Hero by, Hero target, Family skill, int amount, boolean critical) {
        if (events != null) {
            events.add(new Event(time, type, by.index(), target.index(), skill, amount, critical, target.hp()));
        }
    }

    /**
     * Something that happened in the fight.
     *
     * @param time   milliseconds since the fight started
     * @param type   {@link #HIT}, {@link #HEAL}, {@link #DODGE}, {@link #SKILL} (a skill used, with no hit) or
     *               {@link #DOWN} (a character fell)
     * @param by     who did it: 0 to 4 for those who attack, 5 to 9 for those who defend
     * @param target who it happened to; the same one unless it is a hit
     * @param skill  the skill it comes from; null for a plain hit
     * @param amount the damage of a hit, the life of a heal
     * @param hp     the life of the target afterwards
     */
    public record Event(int time, String type, int by, int target, Family skill, int amount, boolean critical, int hp) {

        public static final String HIT = Combat.Event.HIT;
        public static final String HEAL = Combat.Event.HEAL;
        public static final String DODGE = Combat.Event.DODGE;
        public static final String SKILL = Combat.Event.SKILL;
        public static final String DOWN = RaidCombat.Event.DOWN;

        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("t", time);
            m.put("type", type);
            m.put("by", by);
            m.put("target", target);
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
            return m;
        }
    }

    /** A character of the fight: the life it started with (all of it) and the life left to it. */
    public record HeroEnd(int maxHp, int hpEnd) {
    }

    /**
     * @param win       whether those who attack won
     * @param duration  milliseconds
     * @param timeUp    whether both teams still stood at the end
     * @param attackers in the order of their team
     */
    public record Result(boolean win, int duration, boolean timeUp, List<HeroEnd> attackers, List<HeroEnd> defenders,
                         List<Event> events) {
    }
}
