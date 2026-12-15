package org.bogomips.treasureInc.engine.item;

import org.bogomips.treasureInc.engine.item.ItemCatalog.Rarity;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.random.RandomGenerator;
import java.util.stream.IntStream;

/**
 * What makes an item equipable: its stats, kept as one JSON object (the "stats" column of the items table).
 * <pre>{"slot": 3, "for": 5, "luk": 2, "spe1": "thorns_1"}</pre>
 * "slot" is the number of the character slot the item fits in; "for", "con", "agi" and "luk" are added to the
 * character's strength, constitution, agility and luck; "spe1", "spe2"... are {@link Skill} ids. An item without
 * stats is not equipable.
 * The numbers and keys are stored in the database and known by the client: never renumber or rename them.
 */
public final class Equipment {

    public static final String SLOT = "slot";
    public static final String STRENGTH = "for";
    public static final String CONSTITUTION = "con";
    public static final String AGILITY = "agi";
    public static final String LUCK = "luk";
    /** Prefix of the skill keys: "spe1", "spe2"... */
    public static final String SKILL_PREFIX = "spe";

    /** Number of sprites of the sheet of items of the client: an item that is not an equipment gets one of them. */
    static final int SHEET_SPRITES = 181;
    /** Number of skins the client draws itself for each kind of equipment, after the sprites of the sheet. */
    static final int SKINS_PER_KIND = 16;

    /** The slots of a character, by number. */
    public enum Slot {
        HEAD(1),
        ARMOR(2),
        WEAPON(3),
        SHIELD(4),
        BOOTS(5),
        GLOVES(6),
        RING(7),
        AMULET(8),
        TALISMAN(9);

        private final int number;

        Slot(int number) {
            this.number = number;
        }

        public int number() {
            return number;
        }

        public static boolean isValid(int number) {
            return number >= 1 && number <= values().length;
        }
    }

    /**
     * The skills of the game: a character has those of its own (see CharacterCatalog) and those of the items it
     * wears. The client only receives the id and shows its own description of it. A skill counts once, however
     * many times a character has it (at the highest level it has), except the luck charm, which works for each item
     * carrying it. A skill is a {@link Skill.Family} and a level: the id "riposte_1" is the first level of the riposte.
     * What the fight skills do is in the combat package (Fighter for the passive ones, Combat for the active ones).
     */
    public enum Skill {
        // ---- other: nothing to do with the fights
        /** Each equipped item with this skill has 25 % of chance to add one item to the chest. */
        LUCK_CHARM_1(Family.LUCK_CHARM, 1, 25),

        // ---- active: used by the character during a fight, when the circumstances call for them
        /** The enemy has less than 20 % (items: 10 %) of its life: a critical hit doing 2x (items: 1.5x) the damage. Once a fight. */
        FINISH_HIM_1(Family.FINISH_HIM, 1, 20, 10, 200, 150),
        /** When the fight starts: defense +10 % (items: +5 %) for 5 seconds. */
        ENGAGEMENT_1(Family.ENGAGEMENT, 1, 110, 105, 5000),
        /** Life at 30 % or less: recovers 25 % (items: 10 %) of the highest life. Once a fight. */
        SECOND_WIND_1(Family.SECOND_WIND, 1, 30, 25, 10),
        /** Life at 50 % or less: attacks 30 % (items: 10 %) faster for 6 seconds. Once a fight. */
        BERSERK_1(Family.BERSERK, 1, 50, 130, 110, 6000),
        /** After a hit received: 10 % of chance to strike back at once, with 50 % (items: 20 %) of the damage. */
        RIPOSTE_1(Family.RIPOSTE, 1, 10, 50, 20),
        /** Each attack has 25 % of chance to stun the enemy for 1.5 second; not again before 8 seconds. */
        SHIELD_BASH_1(Family.SHIELD_BASH, 1, 25, 8000, 1500),
        /** Every fourth (items: tenth) attack hits twice. */
        DOUBLE_STRIKE_1(Family.DOUBLE_STRIKE, 1, 4, 10),
        /** When the fight starts: an attack doing 150 % of the damage. */
        AMBUSH_1(Family.AMBUSH, 1, 150),
        /** Every 10 seconds, an attack poisons the enemy: 30 % of the attack each second for 5 seconds. The character itself also poisons on 25 % of its attacks. */
        POISON_1(Family.POISON, 1, 10_000, 5000, 1000, 30, 25),
        /** The first deadly hit of the expedition leaves 1 point of life, and nothing hurts for 6 seconds. */
        LAST_STAND_1(Family.LAST_STAND, 1, 6000),
        /** When the fight starts: the attack of the enemy -10 % for 6 seconds. */
        WAR_CRY_1(Family.WAR_CRY, 1, 90, 6000),
        /** Every 6 seconds, when wounded: an attack that gives back 2 % of the damage it does as life (1 at least). */
        DRAIN_1(Family.DRAIN, 1, 6000, 2),
        /** Every 15 seconds: heals the whole party (the character alone when it fights alone) by 3 % of its highest life. */
        HEALING_AURA_1(Family.HEALING_AURA, 1, 15_000, 3),

        // ---- passive: they last for the whole expedition
        /** Life +2 % (+1 % for each item). */
        TOUGH_1(Family.TOUGH, 1, 2, 1),
        /** Attack +2 % (+1 % for each item). */
        SHARP_1(Family.SHARP, 1, 2, 1),
        /** Attacks 2 % faster (1 % for each item). */
        SWIFT_1(Family.SWIFT, 1, 2, 1),
        /** Defense +2 % (+1 % for each item). */
        THICK_SKIN_1(Family.THICK_SKIN, 1, 2, 1),
        /** Chance of a critical hit +5 points (+1 for each item). */
        KEEN_EYE_1(Family.KEEN_EYE, 1, 5, 1),
        /** Barricades are destroyed twice as fast. */
        DEMOLISHER_1(Family.DEMOLISHER, 1, 2),
        /** Recovers 10 % (items: 2 % each) of the highest life at the end of each floor. */
        REGENERATION_1(Family.REGENERATION, 1, 10, 2),
        /** Gives 5 % (items: 2 % each) of the damage received back to the attacker. */
        THORNS_1(Family.THORNS, 1, 5, 2),
        /** Each monster beaten has 20 % (items: 5 % each) of chance to add one item to the chest. */
        LOOTER_1(Family.LOOTER, 1, 20, 5),
        /** 10 % (items: 2 % each) of chance to dodge an attack. */
        DODGE_1(Family.DODGE, 1, 10, 2);

        /** ACTIVE and PASSIVE are the fight skills; OTHER has nothing to do with the fights. */
        public enum Type { OTHER, ACTIVE, PASSIVE }

        /**
         * What a skill is, whatever its level: its id (sent to the client in the events of the fights), its type, the
         * kinds of items that can carry it and the names of the numbers that a level sets (see {@link Skill#value}).
         * A stronger version of a skill is a new level of its family: a line more in {@link Skill}, with its own numbers
         * (RIPOSTE_2 with 30 % of chance, say). The rules of the fights ask for the family and read the numbers of the
         * level a character has, so they never change.
         */
        public enum Family {
            LUCK_CHARM("luck_charm", Type.OTHER, keys("chance"), "RING", "AMULET", "TALISMAN"),
            FINISH_HIM("finish_him", Type.ACTIVE, keys("lifePercent", "lifePercentItem", "damagePercent", "damagePercentItem"), "SWORD"),
            ENGAGEMENT("engagement", Type.ACTIVE, keys("defensePercent", "defensePercentItem", "durationMs"), "SHIELD", "ARMOR"),
            SECOND_WIND("second_wind", Type.ACTIVE, keys("lifePercent", "healPercent", "healPercentItem"), "AMULET", "ARMOR"),
            BERSERK("berserk", Type.ACTIVE, keys("lifePercent", "speedPercent", "speedPercentItem", "durationMs"), "GLOVES", "SWORD"),
            RIPOSTE("riposte", Type.ACTIVE, keys("chance", "percent", "percentItem"), "SHIELD", "SWORD"),
            SHIELD_BASH("shield_bash", Type.ACTIVE, keys("chance", "cooldownMs", "stunMs"), "SHIELD"),
            DOUBLE_STRIKE("double_strike", Type.ACTIVE, keys("every", "everyItem"), "GLOVES", "SWORD"),
            AMBUSH("ambush", Type.ACTIVE, keys("damagePercent"), "SWORD"),
            POISON("poison", Type.ACTIVE, keys("everyMs", "durationMs", "tickMs", "percent", "chance"), "SWORD"),
            LAST_STAND("last_stand", Type.ACTIVE, keys("durationMs"), "TALISMAN", "HELMET"),
            WAR_CRY("war_cry", Type.ACTIVE, keys("attackPercent", "durationMs"), "HELMET"),
            DRAIN("drain", Type.ACTIVE, keys("everyMs", "percent"), "AMULET", "SWORD"),
            /** Of the characters only: no kind of item carries it ("CHARACTER" is not a kind). */
            HEALING_AURA("healing_aura", Type.ACTIVE, keys("everyMs", "percent"), "CHARACTER"),
            TOUGH("tough", Type.PASSIVE, keys("percent", "percentItem"), "ARMOR", "HELMET"),
            SHARP("sharp", Type.PASSIVE, keys("percent", "percentItem"), "SWORD", "GLOVES"),
            SWIFT("swift", Type.PASSIVE, keys("percent", "percentItem"), "BOOTS"),
            THICK_SKIN("thick_skin", Type.PASSIVE, keys("percent", "percentItem"), "ARMOR", "SHIELD"),
            KEEN_EYE("keen_eye", Type.PASSIVE, keys("points", "pointsItem"), "HELMET", "RING"),
            DEMOLISHER("demolisher", Type.PASSIVE, keys("factor"), "GLOVES"),
            REGENERATION("regeneration", Type.PASSIVE, keys("percent", "percentItem"), "AMULET", "RING"),
            THORNS("thorns", Type.PASSIVE, keys("percent", "percentItem"), "ARMOR", "SHIELD"),
            LOOTER("looter", Type.PASSIVE, keys("chance", "chanceItem"), "TALISMAN", "GLOVES"),
            DODGE("dodge", Type.PASSIVE, keys("chance", "chanceItem"), "BOOTS");

            private final String id;
            private final Type type;
            private final List<String> keys;
            /** Names of the kinds of items that can carry the skill; empty: every kind. */
            private final Set<String> kinds;

            Family(String id, Type type, List<String> keys, String... kinds) {
                this.id = id;
                this.type = type;
                this.keys = keys;
                this.kinds = Set.of(kinds);
            }

            private static List<String> keys(String... keys) {
                return List.of(keys);
            }

            /** The id of the family ("riposte"): the one the events of the fights carry. */
            public String id() {
                return id;
            }

            public Type type() {
                return type;
            }

            /** Whether an item of this kind can carry the skill. */
            boolean fits(Kind kind) {
                return kinds.isEmpty() || kinds.contains(kind.name());
            }

            /** The first level of the skill: the one that items are given. */
            public Skill first() {
                return Skill.of(this, 1);
            }

            /** The levels of the skill, from the first one. */
            public List<Skill> levels() {
                return Arrays.stream(Skill.values()).filter(s -> s.family == this).toList();
            }
        }

        private final Family family;
        private final int level;
        private final int[] values;

        Skill(Family family, int level, int... values) {
            if (values.length != family.keys.size()) {
                throw new IllegalStateException(name() + " must set " + family.keys);
            }
            this.family = family;
            this.level = level;
            this.values = values;
        }

        public Family family() {
            return family;
        }

        /** 1 for the first version of the skill, 2 for the stronger one, if there is one... */
        public int level() {
            return level;
        }

        /**
         * The id of this level ("riposte_1"): what the items, the characters and their templates store and the client
         * is given. The events of the fights carry the id of the family instead.
         */
        public String id() {
            return family.id + "_" + level;
        }

        public Type type() {
            return family.type;
        }

        /** Whether an item of this kind can carry the skill. */
        boolean fits(Kind kind) {
            return family.fits(kind);
        }

        /** A number of this level (the keys are those of its {@link Family}): "chance" of the riposte, say. */
        public int value(String key) {
            int index = family.keys.indexOf(key);
            if (index < 0) {
                throw new IllegalArgumentException(family.id + " has no " + key);
            }
            return values[index];
        }

        /**
         * A number of this level for a skill that comes from an item: the key followed by "Item" ("percentItem") when
         * the family has one, else the number of the character.
         */
        public int itemValue(String key) {
            return family.keys.contains(key + "Item") ? value(key + "Item") : value(key);
        }

        /** The level of a family; null when there is none. */
        public static Skill of(Family family, int level) {
            for (Skill skill : values()) {
                if (skill.family == family && skill.level == level) {
                    return skill;
                }
            }
            return null;
        }

        /**
         * The skill of an id: "riposte_1", or "riposte", which is the first level (the ids were not numbered at the
         * beginning, and an old client or database may still say so). Null when no skill has this id, so a skill that
         * the game dropped ("breakable") or one of a newer version is ignored instead of failing.
         */
        public static Skill fromId(Object id) {
            if (!(id instanceof String text)) {
                return null;
            }
            for (Skill skill : values()) {
                if (skill.id().equals(text) || (skill.level == 1 && skill.family.id.equals(text))) {
                    return skill;
                }
            }
            return null;
        }
    }

    /**
     * A family of equipable items: its slot, the stat it gives, its sprites in the client (ItemManager.sprites)
     * and its nouns ("noun,gender"), used instead of the usual item nouns.
     * The sprites below {@link #SHEET_SPRITES} are those of the sprite sheet of the client; the others are the
     * skins the client draws itself (ItemArt.cs): {@link #SKINS_PER_KIND} for each kind, in the order of the kinds.
     * The lookalikes are sprites of the sheet that the nouns of the kind do not name (a crown is not a "casque", an
     * axe not an "épée"): never given to a generated equipment, they only tell the forge the kind of an ordinary
     * item that shows one of them.
     */
    enum Kind {
        SWORD(Slot.WEAPON, STRENGTH, ids(range(91, 94), range(98, 108), range(114, 116), skins(0)),
                // spears, pickaxe, hammer, axes, maces, bow and staves
                ids(range(86, 90), range(95, 97), range(109, 113), range(128, 128), range(143, 147)),
                "épée,F", "lame,F", "glaive,M"),
        SHIELD(Slot.SHIELD, CONSTITUTION, ids(range(148, 152), skins(1)), List.of(), "bouclier,M", "écu,M", "targe,F"),
        // 130, 133 and 134 are helmets and 132 a pair of boots, though they sit among the armors of the sprite sheet
        ARMOR(Slot.ARMOR, CONSTITUTION, ids(range(126, 126), range(131, 131), skins(2)), List.of(),
                "armure,F", "cuirasse,F", "plastron,M"),
        HELMET(Slot.HEAD, CONSTITUTION, ids(range(117, 125), range(130, 130), range(133, 134), skins(3)),
                // crowns and circlets
                ids(range(33, 37)),
                "casque,M", "heaume,M"),
        BOOTS(Slot.BOOTS, AGILITY, ids(range(132, 132), range(135, 139), skins(4)), List.of(), "paire de bottes,F"),
        GLOVES(Slot.GLOVES, STRENGTH, ids(range(127, 127), range(140, 140), skins(5)), List.of(),
                "paire de gants,F", "gantelet,M"),
        RING(Slot.RING, LUCK, ids(range(0, 6), range(13, 19), range(26, 32), skins(6)), List.of(), "anneau,M", "bague,F"),
        AMULET(Slot.AMULET, LUCK, ids(range(7, 12), range(20, 25), skins(7)), List.of(),
                "amulette,F", "pendentif,M", "collier,M"),
        TALISMAN(Slot.TALISMAN, LUCK, ids(range(39, 45), range(129, 129), range(154, 154), skins(8)), List.of(),
                "talisman,M", "gri-gri,M");

        final Slot slot;
        final String stat;
        final List<Integer> graphics;
        final List<Integer> lookalikes;
        final List<String> nouns;

        Kind(Slot slot, String stat, List<Integer> graphics, List<Integer> lookalikes, String... nouns) {
            this.slot = slot;
            this.stat = stat;
            this.graphics = graphics;
            this.lookalikes = lookalikes;
            this.nouns = List.of(nouns);
        }

        /** The kind whose own sprites include this one; null if none. */
        static Kind ofSprite(int sprite) {
            for (Kind kind : values()) {
                if (kind.graphics.contains(sprite)) {
                    return kind;
                }
            }
            return null;
        }

        /** The kind this sprite looks like without being one of its own sprites; null if none. */
        static Kind ofLookalike(int sprite) {
            for (Kind kind : values()) {
                if (kind.lookalikes.contains(sprite)) {
                    return kind;
                }
            }
            return null;
        }

        /** The kind an item showing this sprite becomes at the forge; null when it looks like no equipment. */
        static Kind ofLook(int sprite) {
            Kind kind = ofSprite(sprite);
            return kind != null ? kind : ofLookalike(sprite);
        }

        /** The skills (their families) an item of this kind can carry. */
        List<Skill.Family> skills() {
            return Arrays.stream(Skill.Family.values()).filter(family -> family.fits(this)).toList();
        }

        private static IntStream range(int first, int last) {
            return IntStream.rangeClosed(first, last);
        }

        /** The skins the client draws for the kind at this place in ItemArt.cs. */
        private static IntStream skins(int kindIndex) {
            int first = SHEET_SPRITES + kindIndex * SKINS_PER_KIND;
            return IntStream.range(first, first + SKINS_PER_KIND);
        }

        private static List<Integer> ids(IntStream... ranges) {
            return Arrays.stream(ranges).flatMapToInt(r -> r).boxed().toList();
        }
    }

    /**
     * What the forge can make of an icon of the sprite sheet: the kind of equipment it shows and the nouns of the
     * item it becomes. Potions, books, herbs, ores, ingots, keys, tools... show no equipment: they cannot be forged.
     */
    record Forgeable(Kind kind, List<String> nouns) {
    }

    /** The icons that show an equipment, by sprite id: those of the kinds, then the ones generation does not use. */
    private static final Map<Integer, Forgeable> FORGEABLE = forgeable();

    private static Map<Integer, Forgeable> forgeable() {
        Map<Integer, Forgeable> icons = new LinkedHashMap<>();
        for (Kind kind : Kind.values()) {
            kind.graphics.forEach(sprite -> icons.put(sprite, new Forgeable(kind, kind.nouns)));
        }
        // crowns and circlets are helmets
        also(icons, Kind.HELMET, List.of("couronne,F"), 33, 34, 35);
        also(icons, Kind.HELMET, List.of("diadème,M"), 36, 37);
        // the other weapons go in the slot of the swords
        also(icons, Kind.SWORD, List.of("hache,F", "hache de guerre,F"), 86, 87, 88, 89, 95, 112, 113);
        also(icons, Kind.SWORD, List.of("faux,F"), 90);
        also(icons, Kind.SWORD, List.of("lance,F", "pique,F"), 96, 109);
        also(icons, Kind.SWORD, List.of("masse,F", "fléau,M"), 97, 110);
        also(icons, Kind.SWORD, List.of("marteau de guerre,M"), 111);
        also(icons, Kind.SWORD, List.of("arc,M"), 128);
        also(icons, Kind.SWORD, List.of("bâton,M", "sceptre,M"), 143, 144, 145, 146, 147);
        for (Kind kind : Kind.values()) {
            kind.lookalikes.forEach(sprite -> icons.putIfAbsent(sprite, new Forgeable(kind, kind.nouns)));
        }
        return Map.copyOf(icons);
    }

    private static void also(Map<Integer, Forgeable> icons, Kind kind, List<String> nouns, int... sprites) {
        for (int sprite : sprites) {
            if (icons.putIfAbsent(sprite, new Forgeable(kind, nouns)) != null) {
                throw new IllegalStateException("sprite " + sprite + " is already an equipment");
            }
        }
    }

    /** What the forge makes of an item with this icon; null when the icon shows no equipment. */
    static Forgeable forgeable(Integer graphics) {
        return graphics == null ? null : FORGEABLE.get(graphics);
    }

    // chances, in percent, of the optional stats of a generated equipment
    private static final int EXTRA_LUCK_CHANCE = 20;
    private static final int SECOND_SKILL_CHANCE = 20;

    private Equipment() {
    }

    /** The sprites of each kind the client can show: a sprite id must be below {@code graphicsCount}. */
    static Map<Kind, List<Integer>> sprites(int graphicsCount) {
        Map<Kind, List<Integer>> sprites = new LinkedHashMap<>();
        for (Kind kind : Kind.values()) {
            List<Integer> shown = kind.graphics.stream().filter(g -> g < graphicsCount).toList();
            if (!shown.isEmpty()) {
                sprites.put(kind, shown);
            }
        }
        return sprites;
    }

    /** Whether the forge accepts an item showing this sprite: it must look like some kind of equipment. */
    public static boolean forgeable(int sprite) {
        return Kind.ofLook(sprite) != null;
    }

    /** The sprites the forge accepts (see {@link #forgeable(int)}), in increasing order. */
    public static List<Integer> forgeableSprites() {
        return Arrays.stream(Kind.values())
                .flatMap(kind -> java.util.stream.Stream.concat(kind.graphics.stream(), kind.lookalikes.stream()))
                .sorted().distinct().toList();
    }

    /** Chance, in percent, that an equipment of this rarity carries a skill: the rarer, the more often. */
    static int skillChance(Rarity rarity) {
        return switch (rarity) {
            case COMMON -> 10;
            case UNCOMMON -> 20;
            case RARE -> 35;
            case EPIC -> 60;
            case LEGENDARY -> 100;
        };
    }

    /**
     * Random stats for an item of this kind: the kind's stat, whose value grows with the rarity, and sometimes
     * some luck and one or two of the skills its kind can carry.
     */
    static Map<String, Object> randomStats(Kind kind, Rarity rarity, RandomGenerator random) {
        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put(SLOT, kind.slot.number());
        int value = mainValue(rarity, random);
        stats.put(kind.stat, value);
        if (!LUCK.equals(kind.stat) && random.nextInt(100) < EXTRA_LUCK_CHANCE) {
            stats.put(LUCK, 1 + random.nextInt(Math.max(1, value / 3)));
        }
        if (random.nextInt(100) < skillChance(rarity)) {
            // an item is given the first level of its skills
            List<Skill.Family> skills = kind.skills();
            int first = random.nextInt(skills.size());
            stats.put(SKILL_PREFIX + 1, skills.get(first).first().id());
            if (skills.size() > 1 && random.nextInt(100) < SECOND_SKILL_CHANCE) {
                stats.put(SKILL_PREFIX + 2,
                        skills.get((first + 1 + random.nextInt(skills.size() - 1)) % skills.size()).first().id());
            }
        }
        return stats;
    }

    private static int mainValue(Rarity rarity, RandomGenerator random) {
        return switch (rarity) {
            case COMMON -> between(1, 5, random);
            case UNCOMMON -> between(4, 10, random);
            case RARE -> between(8, 18, random);
            case EPIC -> between(15, 30, random);
            case LEGENDARY -> between(30, 50, random);
        };
    }

    private static int between(int min, int max, RandomGenerator random) {
        return min + random.nextInt(max - min + 1);
    }

    /** The slot number of an item's stats; null when the item is not equipable. */
    public static Integer slot(Map<String, Object> stats) {
        return stats != null && stats.get(SLOT) instanceof Number n ? n.intValue() : null;
    }

    /** The highest level of this skill that the "spe" keys of the stats name; null when none does. */
    public static Skill skill(Map<String, Object> stats, Skill.Family family) {
        Skill found = null;
        if (stats != null) {
            for (Map.Entry<String, Object> e : stats.entrySet()) {
                Skill skill = e.getKey().startsWith(SKILL_PREFIX) ? Skill.fromId(e.getValue()) : null;
                if (skill != null && skill.family() == family && (found == null || skill.level() > found.level())) {
                    found = skill;
                }
            }
        }
        return found;
    }

    /** True when one of the "spe" keys of the stats is a level of this skill. */
    public static boolean hasSkill(Map<String, Object> stats, Skill.Family family) {
        return stats != null && stats.entrySet().stream().anyMatch(e -> e.getKey().startsWith(SKILL_PREFIX)
                && Skill.fromId(e.getValue()) != null && Skill.fromId(e.getValue()).family() == family);
    }

    /** The value of a stat ("for", "con", "agi", "luk") in the stats of an item or of a character; 0 when absent. */
    public static int stat(Map<String, Object> stats, String key) {
        return stats != null && stats.get(key) instanceof Number n ? n.intValue() : 0;
    }

    /** The skills named by the "spe" keys of the stats of an item; one that the game does not know is left out. */
    public static Set<Skill> skills(Map<String, Object> stats) {
        Set<Skill> skills = EnumSet.noneOf(Skill.class);
        if (stats != null) {
            stats.forEach((key, value) -> {
                Skill skill = key.startsWith(SKILL_PREFIX) ? Skill.fromId(value) : null;
                if (skill != null) {
                    skills.add(skill);
                }
            });
        }
        return skills;
    }
}
