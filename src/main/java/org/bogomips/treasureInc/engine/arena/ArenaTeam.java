package org.bogomips.treasureInc.engine.arena;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.bogomips.treasureInc.engine.character.CharacterCatalog;
import org.bogomips.treasureInc.engine.character.CharacterService.Contender;
import org.bogomips.treasureInc.engine.combat.ArenaCombat;
import org.bogomips.treasureInc.engine.combat.Fighter;
import org.bogomips.treasureInc.engine.item.Equipment.Skill;
import org.bogomips.treasureInc.engine.item.SkillValues.Source;

import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * A team of the arena as the database keeps it (jsonb): its characters, the two in front first, with a copy of their
 * stats, so that it defends itself while its player is away. The copy is renewed when the player comes back; the
 * characters, their places and their skills are not (see {@link ArenaService#enrol}).
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ArenaTeam(@JsonProperty("heroes") List<Member> heroes) {

    /** How hard an opponent is; the only thing said of its power. */
    public enum Level {
        EASY, BALANCED, HARD;

        public String id() {
            return name().toLowerCase(Locale.ROOT);
        }

        /** Null when there is no such level. */
        public static Level of(String id) {
            for (Level level : values()) {
                if (level.id().equals(id)) {
                    return level;
                }
            }
            return null;
        }
    }

    /**
     * A character of a team.
     *
     * @param scale  makes a character of Marius or a dummy stronger or weaker than its stats
     * @param skills the ones chosen, two at most
     * @param stars    those its duplicates lit, out of maxStars; both null for a character of Marius, a dummy, and a team
     *                 enrolled before the stars whose player did not come back
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Member(@JsonProperty("num") int num, @JsonProperty("level") int level,
                         @JsonProperty("strength") int strength, @JsonProperty("constitution") int constitution,
                         @JsonProperty("agility") int agility, @JsonProperty("luck") int luck,
                         @JsonProperty("scale") double scale, @JsonProperty("skills") List<Chosen> skills,
                         @JsonProperty("stars") Integer stars, @JsonProperty("maxStars") Integer maxStars) {

        /** A character without stars to show. */
        Member(int num, int level, int strength, int constitution, int agility, int luck, double scale,
               List<Chosen> skills) {
            this(num, level, strength, constitution, agility, luck, scale, skills, null, null);
        }

        Fighter fighter() {
            Map<Skill, Source> chosen = new EnumMap<>(Skill.class);
            for (Chosen skill : skills) {
                Skill known = Skill.fromId(skill.id());
                // one that a later version dropped is ignored
                if (known != null) {
                    chosen.put(known, skill.source());
                }
            }
            return Fighter.pvp(strength, constitution, agility, luck, scale, chosen);
        }

        /** What it is worth without its skills. */
        double power() {
            return Fighter.pvp(strength, constitution, agility, luck, scale, Map.of()).power();
        }

        Member scaled(double by) {
            return new Member(num, level, strength, constitution, agility, luck, scale * by, skills, stars,
                    maxStars);
        }

        /** Who it is, for any player. */
        Map<String, Object> toMap() {
            CharacterCatalog.Info info = CharacterCatalog.get(num);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("num", num);
            m.put("name", info == null ? null : info.name());
            m.put("nameEn", info == null ? null : info.nameEn());
            m.put("namePt", info == null ? null : info.namePt());
            m.put("level", level);
            m.put("stars", stars);
            m.put("maxStars", maxStars);
            return m;
        }
    }

    /** A skill chosen for a character, and where it came from then: its numbers depend on it. */
    public record Chosen(@JsonProperty("id") String id, @JsonProperty("source") Source source) {

        Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", id);
            m.put("source", source.name().toLowerCase(Locale.ROOT));
            return m;
        }
    }

    public ArenaTeam {
        heroes = List.copyOf(heroes);
        if (heroes.size() != ArenaCombat.TEAM) {
            throw new IllegalArgumentException("a team of the arena has " + ArenaCombat.TEAM + " characters");
        }
    }

    static Member member(Contender contender, List<Chosen> skills) {
        return new Member(contender.num(), contender.level(), contender.strength(), contender.constitution(),
                contender.agility(), contender.luck(), 1, List.copyOf(skills), contender.stars(), contender.maxStars());
    }

    List<Fighter> fighters() {
        return heroes.stream().map(Member::fighter).toList();
    }

    /** What the team is worth. It stays in the engine: never in a reply, nor in the logs. */
    double power() {
        return heroes.stream().mapToDouble(Member::power).sum();
    }

    ArenaTeam scaled(double by) {
        return new ArenaTeam(heroes.stream().map(m -> m.scaled(by)).toList());
    }

    /** The same characters, places and skills with the stats of today; a character that is gone keeps its last ones. */
    ArenaTeam refreshed(Map<Integer, Contender> contenders) {
        return new ArenaTeam(heroes.stream().map(m -> {
            Contender now = contenders.get(m.num());
            return now == null ? m : member(now, m.skills());
        }).toList());
    }

    // ---- what the client receives

    /** The team of the player itself. */
    List<Map<String, Object>> toOwnMap() {
        return heroes.stream().map(m -> {
            Map<String, Object> map = m.toMap();
            map.put("skills", m.skills().stream().map(Chosen::toMap).toList());
            return map;
        }).toList();
    }

    /** Who is in the team, for its opponents. */
    List<Map<String, Object>> toMap() {
        return heroes.stream().map(Member::toMap).toList();
    }

    /** The same with their skills. */
    List<Map<String, Object>> toMapWithSkills() {
        return heroes.stream().map(m -> {
            Map<String, Object> map = m.toMap();
            map.put("skills", m.skills().stream().map(Chosen::id).toList());
            return map;
        }).toList();
    }
}
