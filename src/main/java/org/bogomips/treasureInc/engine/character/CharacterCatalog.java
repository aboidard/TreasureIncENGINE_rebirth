package org.bogomips.treasureInc.engine.character;

import com.fasterxml.jackson.databind.JsonNode;
import org.bogomips.treasureInc.engine.item.Equipment;
import org.bogomips.treasureInc.engine.item.Equipment.Skill;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

/**
 * Every character of the game. They are kept in the database (table game_characters), changed from Maestro and
 * mirrored in Redis (see {@link CharacterTemplateService}): the engine serves the characters it last read there.
 * Until then, and when the table is empty (it is then filled with them), they are the {@link #defaults}.
 * The number of a character is stored with the characters of the users and known by the client, which has its
 * portrait: never renumber a character. The administration changes the characters, it neither adds nor removes any.
 */
public final class CharacterCatalog {

    /**
     * The ranks from the weakest to the strongest, with their usual chance out of {@link #TOTAL_WEIGHT}: D 40 %,
     * C 30 %, B 17 %, A 9 %, S 3 %, SS 0.9 %, SSS 0.1 %. A portal sets the chance of each of its characters itself:
     * these are what the administration offers to share out between the characters of each rank.
     */
    public enum Rank {
        D(400), C(300), B(170), A(90), S(30), SS(9), SSS(1);

        public static final int TOTAL_WEIGHT = Arrays.stream(values()).mapToInt(Rank::weight).sum();

        private final int weight;

        Rank(int weight) {
            this.weight = weight;
        }

        public int weight() {
            return weight;
        }

        /** Chance of drawing this rank, in percent. */
        public double percent() {
            return weight * 100.0 / TOTAL_WEIGHT;
        }

        /** Null when it is not a rank. */
        public static Rank of(String name) {
            if (name == null) {
                return null;
            }
            try {
                return valueOf(name.strip().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                return null;
            }
        }
    }

    /**
     * What a number of duplicates gives a character: either a bonus on all its stats, in percent (statsPercent), or
     * one more skill (skill), the other one null. The duplicates of a character are the copies it was obtained
     * beyond the first one: the tier is reached once the user has that many.
     */
    public record Tier(int duplicates, Double statsPercent, Skill skill) {

        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("duplicates", duplicates);
            if (skill != null) {
                m.put("skill", skill.id());
            } else {
                m.put("statsPercent", statsPercent);
            }
            return m;
        }

        static Tier stats(int duplicates, double percent) {
            return new Tier(duplicates, percent, null);
        }

        static Tier skill(int duplicates, Skill skill) {
            return new Tier(duplicates, null, skill);
        }
    }

    /**
     * A character: strength, constitution, agility and luck are its own stats at level 1, to which its level (see
     * {@link Leveling}), its duplicates (tiers) and its equipment add. skills are the skills it has from the start,
     * whatever it wears; its tiers may give it more. sprite is the name of its picture for the administration
     * (TreasureIncWeb, public/assets/characters/&lt;sprite&gt;.png): the client has its own portraits, by number.
     *
     * nameEn is the English name written by the administration; null when none (the client translates by itself).
     * namePt is the same in Portuguese (Brazil).
     */
    public record Info(int num, String name, Rank rank, String sprite, int strength, int constitution, int agility,
                       int luck, List<Skill> skills, List<Tier> tiers, String nameEn, String namePt) {

        /** A character with its French name only. */
        public Info(int num, String name, Rank rank, String sprite, int strength, int constitution, int agility,
                    int luck, List<Skill> skills, List<Tier> tiers) {
            this(num, name, rank, sprite, strength, constitution, agility, luck, skills, tiers, null, null);
        }

        public Info {
            skills = List.copyOf(skills);
            tiers = tiers.stream().sorted(Comparator.comparingInt(Tier::duplicates)).toList();
        }

        /**
         * {num, name, rank, sprite, stats: its stats at level 1, skills: those it has from the start, tiers:
         * [{duplicates, statsPercent} or {duplicates, skill}]}: the JSON mirrored in Redis, sent to the client
         * and to Maestro.
         */
        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("num", num);
            m.put("name", name);
            m.put("nameEn", nameEn);
            m.put("namePt", namePt);
            m.put("rank", rank.name());
            m.put("sprite", sprite);
            m.put("stats", stats());
            m.put("skills", skillIds());
            m.put("tiers", tiers.stream().map(Tier::toMap).toList());
            return m;
        }

        /** Same keys as the stats of an item. */
        public Map<String, Object> stats() {
            Map<String, Object> stats = new LinkedHashMap<>();
            stats.put(Equipment.STRENGTH, strength);
            stats.put(Equipment.CONSTITUTION, constitution);
            stats.put(Equipment.AGILITY, agility);
            stats.put(Equipment.LUCK, luck);
            return stats;
        }

        public List<String> skillIds() {
            return skills.stream().map(Skill::id).toList();
        }

        /** The tiers reached with this many duplicates. */
        public List<Tier> reached(int duplicates) {
            return tiers.stream().filter(t -> t.duplicates() <= duplicates).toList();
        }

        /** The tiers reached exactly at this number of duplicates: what the last duplicate obtained gave. */
        public List<Tier> reachedAt(int duplicates) {
            return tiers.stream().filter(t -> t.duplicates() == duplicates).toList();
        }

        /**
         * The duplicates that light each star of the character, {@link CharacterCatalog#MAX_STARS} at most, the last one
         * being its last tier: with n tiers and m = min(4, n) stars, star k is on the tier number ceil(k * n / m). Tiers
         * reached at the same number of duplicates count as one. Empty without tiers: no star.
         */
        public List<Integer> starsAt() {
            int[] at = tiers.stream().mapToInt(Tier::duplicates).distinct().toArray();
            int stars = Math.min(MAX_STARS, at.length);
            return IntStream.rangeClosed(1, stars).mapToObj(k -> at[(k * at.length + stars - 1) / stars - 1]).toList();
        }

        /** The stars lit with this many duplicates. */
        public int stars(int duplicates) {
            return (int) starsAt().stream().filter(at -> at <= duplicates).count();
        }

        /** The copies that reach the last tier of its duplicates: one more would bring nothing. 1 without tiers. */
        public int maxCopies() {
            return 1 + tiers.stream().mapToInt(Tier::duplicates).max().orElse(0);
        }

        /**
         * {stars: those lit, starsAt: [the duplicates that light each one], nextStarIn: the duplicates left before the next
         * one, null when they are all lit}.
         */
        public Map<String, Object> starsMap(int duplicates) {
            List<Integer> at = starsAt();
            int stars = stars(duplicates);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("stars", stars);
            m.put("starsAt", at);
            m.put("nextStarIn", stars == at.size() ? null : at.get(stars) - duplicates);
            return m;
        }

        /** The bonus on all the stats with this many duplicates, in percent: the sum of the tiers reached. */
        public double statsPercent(int duplicates) {
            return reached(duplicates).stream().filter(t -> t.statsPercent() != null)
                    .mapToDouble(Tier::statsPercent).sum();
        }

        /** Its skills with this many duplicates: those it has from the start, then those of the tiers reached. */
        public List<Skill> skills(int duplicates) {
            Set<Skill> all = new LinkedHashSet<>(skills);
            reached(duplicates).stream().map(Tier::skill).filter(s -> s != null).forEach(all::add);
            return List.copyOf(all);
        }
    }

    /** The stars of a character at most, lit by its duplicates; they only show its tiers and give nothing themselves. */
    public static final int MAX_STARS = 4;

    // ---- the characters the engine serves

    private static final List<Info> DEFAULTS = List.of(
            character(1, "Kentucky Johanes", "Kentucky Johanes", Rank.C,
                    "blordrough_storm_trooper", 4, 3, 3, 3, List.of(),
                    Skill.LOOTER_1),
            character(2, "Brok le quartier-maître", "Brok, o intendente", Rank.D,
                    "blordrough_quartermaster", 2, 3, 1, 1, List.of(),
                    Skill.TOUGH_1),
            character(3, "Vax le caporal", "Vax, o cabo", Rank.D,
                    "blordrough_corporal", 3, 2, 2, 1, List.of(), Skill.WAR_CRY_1),
            character(4, "Gnik le gobelin", "Gnik, o goblin", Rank.D,
                    "crew_goblin", 1, 1, 2, 4, List.of(), Skill.LOOTER_1),
            character(5, "Maëlle l'écuyère", "Maëlle, a escudeira", Rank.D,
                    "expedition_knight", 1, 2, 1, 3, List.of(), Skill.ENGAGEMENT_1),
            character(6, "Durgan le nain porteur", "Durgan, o anão carregador", Rank.D,
                    "expedition_dwarf", 2, 4, 1, 0, List.of(),
                    Skill.THICK_SKIN_1),
            character(7, "Samir l'explorateur des sables", "Samir, o explorador das areias", Rank.C,
                    "crew_desert_explorer", 2, 3, 3, 5, List.of(),
                    Skill.DODGE_1),
            character(8, "Grokk l'orque", "Grokk, o orc", Rank.C, "crew_orc", 5, 4, 2, 1, List.of(), Skill.BERSERK_1),
            character(9, "Pattes-de-Velours la féline", "Patas-de-Veludo, a felina", Rank.C,
                    "crew_catfolk", 3, 2, 5, 5, List.of(), Skill.SWIFT_1),
            character(10, "Brann Cuivrebarbe", "Brann Barba-de-Cobre", Rank.C,
                    "crew_copper_dwarf", 2, 2, 2, 6, List.of(), Skill.KEEN_EYE_1),
            character(11, "Dame Aurore la chevalière", "Dama Aurore, a cavaleira", Rank.B,
                    "crew_blonde_knight", 7, 5, 4, 4,
                    List.of(Skill.WAR_CRY_1), Skill.TOUGH_1),
            character(12, "Rouage le chevalier mécanique", "Engrenagem, o cavaleiro mecânico", Rank.B,
                    "crew_clockwork_knight", 9, 3, 3, 4,
                    List.of(Skill.DEMOLISHER_1), Skill.SHIELD_BASH_1),
            character(13, "Tariq le gardien turquoise", "Tariq, o guardião turquesa", Rank.B,
                    "crew_turquoise_guardian", 3, 8, 2, 5,
                    List.of(Skill.REGENERATION_1), Skill.THORNS_1),
            character(14, "Brunhilde la Nordique", "Brunhilde, a Nórdica", Rank.B, "crew_northern_warrior", 5, 9, 2, 2,
                    List.of(Skill.THICK_SKIN_1), Skill.BERSERK_1),
            character(15, "Sylvaëlle l'elfe écarlate", "Sylvaëlle, a elfa escarlate", Rank.A,
                    "crew_crimson_elf", 13, 7, 8, 4,
                    List.of(Skill.DOUBLE_STRIKE_1, Skill.SHARP_1), Skill.SWIFT_1, Skill.KEEN_EYE_1),
            character(16, "Elwyn l'elfe d'argent", "Elwyn, o elfo de prata", Rank.A, "crew_white_elf", 5, 6, 5, 13,
                    List.of(Skill.LOOTER_1, Skill.KEEN_EYE_1), Skill.DODGE_1, Skill.HEALING_AURA_1),
            character(17, "Rakham le vieux paladin", "Rakham, o velho paladino", Rank.A,
                    "crew_veteran_paladin", 8, 11, 4, 5,
                    List.of(Skill.ENGAGEMENT_1, Skill.TOUGH_1), Skill.SHIELD_BASH_1, Skill.HEALING_AURA_1),
            character(18, "Aurélio le guerrier d'or", "Aurélio, o guerreiro de ouro", Rank.S,
                    "crew_golden_warrior", 15, 10, 14, 11,
                    List.of(Skill.AMBUSH_1, Skill.SWIFT_1, Skill.DODGE_1), Skill.DOUBLE_STRIKE_1, Skill.FINISH_HIM_1),
            character(19, "Baron Minuit le chevalier pourpre", "Barão Meia-Noite, o cavaleiro púrpura", Rank.SS,
                    "crew_plumed_knight", 18, 16, 12, 16,
                    List.of(Skill.DRAIN_1, Skill.POISON_1, Skill.FINISH_HIM_1, Skill.KEEN_EYE_1), Skill.RIPOSTE_1,
                    Skill.LAST_STAND_1),
            character(20, "Malphas le Cornu", "Malphas, a Chifruda", Rank.SSS, "crew_horned_adventurer", 22, 22, 18, 26,
                    List.of(Skill.LAST_STAND_1, Skill.SECOND_WIND_1, Skill.RIPOSTE_1, Skill.REGENERATION_1, Skill.LOOTER_1),
                    Skill.THORNS_1, Skill.BERSERK_1),
            character(21, "Corvina la comtesse corbeau", "Corvina, a condessa corvo", Rank.SS,
                    "crew_raven_countess", 16, 14, 16, 16,
                    List.of(Skill.DOUBLE_STRIKE_1, Skill.DODGE_1, Skill.POISON_1, Skill.WAR_CRY_1), Skill.SWIFT_1,
                    Skill.AMBUSH_1));

    /** Never empty, numbered from 1 without a gap. */
    private static volatile List<Info> current = DEFAULTS;

    private CharacterCatalog() {
    }

    /**
     * The characters until they are read from the database: those of the game before the administration of the
     * characters, with the tiers of their rank ({@link #defaultTiers}). Written to the table when it is empty.
     */
    public static List<Info> defaults() {
        return DEFAULTS;
    }

    /** Null when no character has this number. */
    public static Info get(int num) {
        List<Info> all = current;
        return num >= 1 && num <= all.size() ? all.get(num - 1) : null;
    }

    public static boolean exists(int num) {
        return get(num) != null;
    }

    public static List<Info> all() {
        return current;
    }

    /**
     * Serves these characters from now on. A character missing from them (or a list with a gap) keeps the one known
     * until now: the characters of the users and the portals refer to every number.
     */
    static List<Info> replace(List<Info> characters) {
        Map<Integer, Info> byNum = new LinkedHashMap<>();
        current.forEach(c -> byNum.put(c.num(), c));
        characters.forEach(c -> byNum.put(c.num(), c));
        List<Info> merged = new ArrayList<>();
        for (int num = 1; byNum.containsKey(num); num++) {
            merged.add(byNum.get(num));
        }
        current = List.copyOf(merged);
        return current;
    }

    /** Back to {@link #defaults}: for the tests. */
    static void reset() {
        current = DEFAULTS;
    }

    // ---- the tiers of the duplicates

    /**
     * The tiers a character of this rank gets by default, the skills given in the order of the tiers: the rarer the
     * rank, the fewer duplicates a tier takes. SSS and SS: 1 +2 %, 2 a skill, 3 +3 %, 4 a skill. S: 2 +2 %, 4 a skill,
     * 6 and 8 +1.5 %, 10 a skill. A: 4 and 8 +1.5 %, 12 a skill, 16 and 20 +1 %, 24 a skill. B: every 5 up to 40
     * +0.6 %, 45 a skill. C: every 7 up to 63 +0.5 %, 70 a skill. D: every 10 up to 90 +0.5 %, 100 a skill.
     * A rank that has fewer skills to give than skill tiers gets only the first ones.
     */
    public static List<Tier> defaultTiers(Rank rank, List<Skill> unlocked) {
        List<Tier> tiers = new ArrayList<>(statTiers(rank));
        int[] skillAt = skillTiers(rank);
        for (int i = 0; i < skillAt.length && i < unlocked.size(); i++) {
            tiers.add(Tier.skill(skillAt[i], unlocked.get(i)));
        }
        tiers.sort(Comparator.comparingInt(Tier::duplicates));
        return tiers;
    }

    /**
     * The tiers of {@link #defaultTiers} for the administration, the skills to choose: [{duplicates, statsPercent}
     * or {duplicates, skill: null}].
     */
    public static List<Map<String, Object>> rankTiers(Rank rank) {
        List<Map<String, Object>> tiers = new ArrayList<>(statTiers(rank).stream().map(Tier::toMap).toList());
        for (int duplicates : skillTiers(rank)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("duplicates", duplicates);
            m.put("skill", null);
            tiers.add(m);
        }
        tiers.sort(Comparator.comparingInt(m -> (int) m.get("duplicates")));
        return tiers;
    }

    /** The duplicates at which {@link #defaultTiers} gives a skill. */
    private static int[] skillTiers(Rank rank) {
        return switch (rank) {
            case SSS, SS -> new int[]{2, 4};
            case S -> new int[]{4, 10};
            case A -> new int[]{12, 24};
            case B -> new int[]{45};
            case C -> new int[]{70};
            case D -> new int[]{100};
        };
    }

    private static List<Tier> statTiers(Rank rank) {
        List<Tier> tiers = new ArrayList<>();
        switch (rank) {
            case SSS, SS -> {
                tiers.add(Tier.stats(1, 2));
                tiers.add(Tier.stats(3, 3));
            }
            case S -> {
                tiers.add(Tier.stats(2, 2));
                tiers.add(Tier.stats(6, 1.5));
                tiers.add(Tier.stats(8, 1.5));
            }
            case A -> {
                tiers.add(Tier.stats(4, 1.5));
                tiers.add(Tier.stats(8, 1.5));
                tiers.add(Tier.stats(16, 1));
                tiers.add(Tier.stats(20, 1));
            }
            case B -> {
                for (int d = 5; d <= 40; d += 5) {
                    tiers.add(Tier.stats(d, 0.6));
                }
            }
            case C -> {
                for (int d = 7; d <= 63; d += 7) {
                    tiers.add(Tier.stats(d, 0.5));
                }
            }
            case D -> {
                for (int d = 10; d <= 90; d += 10) {
                    tiers.add(Tier.stats(d, 0.5));
                }
            }
        }
        return tiers;
    }

    /** namePt: the Portuguese (Brazil) name, that of the client (strings.csv, character.num.name). */
    private static Info character(int num, String name, String namePt, Rank rank, String sprite, int strength,
                                  int constitution, int agility, int luck, List<Skill> skills, Skill... unlocked) {
        return new Info(num, name, rank, sprite, strength, constitution, agility, luck, skills,
                defaultTiers(rank, List.of(unlocked)), null, namePt);
    }

    /** Fails at startup rather than at the first draw if the list above is edited wrongly. */
    static {
        for (int i = 0; i < DEFAULTS.size(); i++) {
            if (DEFAULTS.get(i).num() != i + 1) {
                throw new IllegalStateException("Characters must be numbered from 1 without a gap: see number "
                        + DEFAULTS.get(i).num());
            }
            check(DEFAULTS.get(i));
        }
    }

    // ---- reading a character

    public static final int MAX_NAME = 100;
    public static final Pattern SPRITE = Pattern.compile("[A-Za-z0-9_-]{1,100}");
    public static final int MAX_STAT = 999;
    public static final int MAX_DUPLICATES = 1000;
    public static final int MAX_TIERS = 50;
    public static final double MAX_TIER_PERCENT = 100;

    /** The skills a character may have: the fight skills (an item may also be breakable or bring luck). */
    public static boolean isCharacterSkill(Skill skill) {
        return skill != null && skill.type() != Skill.Type.OTHER;
    }

    /**
     * Reads a character sent by Maestro: {num, name, rank, sprite, stats: {for, con, agi, luk}, skills: [id],
     * tiers: [{duplicates, statsPercent} or {duplicates, skill}]}; statsPercent above 0, two decimals at most.
     *
     * @throws IllegalArgumentException with what is wrong
     */
    public static Info parse(JsonNode node) {
        if (node == null || !node.isObject()) {
            throw new IllegalArgumentException("a character is required");
        }
        JsonNode num = node.get("num");
        if (num == null || !num.isIntegralNumber() || !num.canConvertToInt() || num.asInt() < 1) {
            throw new IllegalArgumentException("num is a whole number from 1");
        }
        String name = text(node, "name", MAX_NAME, true);
        String nameEn = text(node, "nameEn", MAX_NAME, false);
        String namePt = text(node, "namePt", MAX_NAME, false);
        Rank rank = Rank.of(text(node, "rank", 3, true));
        if (rank == null) {
            throw new IllegalArgumentException("rank is one of " + Arrays.toString(Rank.values()));
        }
        String sprite = text(node, "sprite", 100, false);
        if (sprite != null && !SPRITE.matcher(sprite).matches()) {
            throw new IllegalArgumentException("sprite is letters, digits, - or _");
        }
        JsonNode stats = node.get("stats");
        if (stats == null || !stats.isObject()) {
            throw new IllegalArgumentException("stats is {for, con, agi, luk}");
        }
        Info info = new Info(num.asInt(), name, rank, sprite, stat(stats, Equipment.STRENGTH),
                stat(stats, Equipment.CONSTITUTION), stat(stats, Equipment.AGILITY), stat(stats, Equipment.LUCK),
                skills(node.get("skills")), tiers(node.get("tiers")), nameEn, namePt);
        check(info);
        return info;
    }

    /**
     * Reads {@link Info#toMap} (the JSON of Redis, or the columns of the database); null when it is not a character.
     * A skill unknown to this engine is left out.
     */
    public static Info fromJson(JsonNode node) {
        if (node == null || !node.path("num").isIntegralNumber()) {
            return null;
        }
        Rank rank = Rank.of(node.path("rank").asText(null));
        if (rank == null) {
            return null;
        }
        JsonNode stats = node.path("stats");
        List<Skill> skills = new ArrayList<>();
        node.path("skills").forEach(s -> {
            Skill skill = Skill.fromId(s.asText());
            if (skill != null && !skills.contains(skill)) {
                skills.add(skill);
            }
        });
        return new Info(node.path("num").asInt(), node.path("name").asText(""), rank,
                node.hasNonNull("sprite") ? node.path("sprite").asText() : null,
                stats.path(Equipment.STRENGTH).asInt(0), stats.path(Equipment.CONSTITUTION).asInt(0),
                stats.path(Equipment.AGILITY).asInt(0), stats.path(Equipment.LUCK).asInt(0), skills,
                tiersFromJson(node.path("tiers")),
                node.hasNonNull("nameEn") ? node.path("nameEn").asText() : null,
                node.hasNonNull("namePt") ? node.path("namePt").asText() : null);
    }

    /** The tiers of {@link Tier#toMap}; those that are not tiers, or give a skill unknown to this engine, are left out. */
    static List<Tier> tiersFromJson(JsonNode tiers) {
        List<Tier> list = new ArrayList<>();
        if (tiers == null) {
            return list;
        }
        tiers.forEach(t -> {
            int duplicates = t.path("duplicates").asInt(0);
            if (duplicates < 1) {
                return;
            }
            if (t.hasNonNull("skill")) {
                Skill skill = Skill.fromId(t.path("skill").asText());
                if (skill != null) {
                    list.add(Tier.skill(duplicates, skill));
                }
            } else if (t.path("statsPercent").isNumber() && t.path("statsPercent").asDouble() > 0) {
                list.add(Tier.stats(duplicates, t.path("statsPercent").asDouble()));
            }
        });
        return list;
    }

    /** What every character must be, whoever wrote it. */
    private static void check(Info info) {
        if (info.name() == null || info.name().isBlank()) {
            throw new IllegalArgumentException("name is required");
        }
        for (Skill skill : info.skills()) {
            if (!isCharacterSkill(skill)) {
                throw new IllegalArgumentException(skill.id() + " is not a skill of a character");
            }
        }
        if (info.tiers().size() > MAX_TIERS) {
            throw new IllegalArgumentException("a character has " + MAX_TIERS + " tiers at most");
        }
        Set<Skill> seen = new HashSet<>(info.skills());
        if (seen.size() != info.skills().size()) {
            throw new IllegalArgumentException("a skill is given twice");
        }
        for (Tier tier : info.tiers()) {
            if (tier.duplicates() < 1 || tier.duplicates() > MAX_DUPLICATES) {
                throw new IllegalArgumentException("the duplicates of a tier go from 1 to " + MAX_DUPLICATES);
            }
            if ((tier.skill() == null) == (tier.statsPercent() == null)) {
                throw new IllegalArgumentException("a tier gives either statsPercent or a skill");
            }
            if (tier.skill() != null) {
                if (!isCharacterSkill(tier.skill())) {
                    throw new IllegalArgumentException(tier.skill().id() + " is not a skill of a character");
                }
                if (!seen.add(tier.skill())) {
                    throw new IllegalArgumentException("the skill " + tier.skill().id() + " is given twice");
                }
            } else {
                double p = tier.statsPercent();
                if (!(p > 0) || p > MAX_TIER_PERCENT || Math.abs(p * 100 - Math.round(p * 100)) > 1e-6) {
                    throw new IllegalArgumentException("the statsPercent of a tier is above 0, " + MAX_TIER_PERCENT
                            + " at most, with two decimals at most");
                }
            }
        }
    }

    private static int stat(JsonNode stats, String key) {
        JsonNode v = stats.get(key);
        if (v == null || !v.isIntegralNumber() || v.asInt() < 0 || v.asInt() > MAX_STAT) {
            throw new IllegalArgumentException("stats." + key + " is a whole number from 0 to " + MAX_STAT);
        }
        return v.asInt();
    }

    private static List<Skill> skills(JsonNode node) {
        if (node == null || node.isNull()) {
            return List.of();
        }
        if (!node.isArray()) {
            throw new IllegalArgumentException("skills is a list of skill ids");
        }
        List<Skill> skills = new ArrayList<>();
        for (JsonNode s : node) {
            Skill skill = Skill.fromId(s.asText());
            if (skill == null) {
                throw new IllegalArgumentException("unknown skill " + s.asText());
            }
            skills.add(skill);
        }
        return skills;
    }

    private static List<Tier> tiers(JsonNode node) {
        if (node == null || node.isNull()) {
            return List.of();
        }
        if (!node.isArray()) {
            throw new IllegalArgumentException("tiers is a list of {duplicates, statsPercent} or {duplicates, skill}");
        }
        List<Tier> tiers = new ArrayList<>();
        for (JsonNode t : node) {
            JsonNode duplicates = t.get("duplicates");
            if (duplicates == null || !duplicates.isIntegralNumber() || !duplicates.canConvertToInt()) {
                throw new IllegalArgumentException("the duplicates of a tier is a whole number");
            }
            JsonNode skill = t.get("skill");
            JsonNode percent = t.get("statsPercent");
            boolean hasSkill = skill != null && !skill.isNull();
            boolean hasPercent = percent != null && !percent.isNull();
            if (hasSkill == hasPercent) {
                throw new IllegalArgumentException("a tier gives either statsPercent or a skill");
            }
            if (hasSkill) {
                Skill s = Skill.fromId(skill.asText());
                if (s == null) {
                    throw new IllegalArgumentException("unknown skill " + skill.asText());
                }
                tiers.add(Tier.skill(duplicates.asInt(), s));
            } else {
                if (!percent.isNumber()) {
                    throw new IllegalArgumentException("the statsPercent of a tier is a number");
                }
                tiers.add(Tier.stats(duplicates.asInt(), percent.asDouble()));
            }
        }
        return tiers;
    }

    private static String text(JsonNode node, String field, int max, boolean required) {
        JsonNode v = node.get(field);
        if (v == null || v.isNull() || (v.isTextual() && v.asText().isBlank())) {
            if (required) {
                throw new IllegalArgumentException(field + " is required");
            }
            return null;
        }
        if (!v.isTextual()) {
            throw new IllegalArgumentException(field + " is a text");
        }
        String text = v.asText().strip();
        if (text.length() > max) {
            throw new IllegalArgumentException(field + " is " + max + " characters at most");
        }
        return text;
    }
}
