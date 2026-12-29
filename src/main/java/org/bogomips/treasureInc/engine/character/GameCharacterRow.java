package org.bogomips.treasureInc.engine.character;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.hibernate.reactive.panache.PanacheEntityBase;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.bogomips.treasureInc.engine.character.CharacterCatalog.Info;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A row of the table game_characters: a character of the game, as the administration changes it (see
 * {@link CharacterCatalog}). Not to be mixed up with the table characters ({@link GameCharacter}), the characters
 * of each user.
 */
@Entity
@Table(name = "game_characters", schema = "public")
public class GameCharacterRow extends PanacheEntityBase {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Id
    public Integer num;

    public String name;

    /** The English name; null when none. */
    @Column(name = "name_en")
    public String nameEn;

    /** The Portuguese name; null when none. */
    @Column(name = "name_pt")
    public String namePt;

    /** D, C, B, A, S, SS or SSS. */
    public String rank;

    /** public/assets/characters/&lt;sprite&gt;.png in TreasureIncWeb; null: none. */
    public String sprite;

    /** Its stats at level 1 with no duplicate: {"for": 22, "con": 22, "agi": 18, "luk": 26}. */
    @Column(name = "base_stats")
    @JdbcTypeCode(SqlTypes.JSON)
    public Map<String, Object> baseStats;

    /**
     * The skills it has from the start: {"ids": ["last_stand", "riposte"]}. An object, not a bare array: Hibernate
     * Reactive reads and writes every JSON column as a map, and fails on a top-level array ("Cannot deserialize
     * LinkedHashMap from Array value").
     */
    @JdbcTypeCode(SqlTypes.JSON)
    public Map<String, Object> skills;

    /**
     * What its duplicates give: {"tiers": [{"duplicates": 1, "statsPercent": 2}, {"duplicates": 2, "skill":
     * "thorns"}]}.
     */
    @JdbcTypeCode(SqlTypes.JSON)
    public Map<String, Object> duplicates;

    /** UTC; null when never changed. */
    @Column(name = "updatedat")
    public LocalDateTime updatedAt;

    void copy(Info info, Instant at) {
        num = info.num();
        name = info.name();
        nameEn = info.nameEn();
        namePt = info.namePt();
        rank = info.rank().name();
        sprite = info.sprite();
        baseStats = info.stats();
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("ids", info.skillIds());
        skills = s;
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("tiers", info.tiers().stream().map(CharacterCatalog.Tier::toMap).toList());
        duplicates = d;
        updatedAt = at == null ? null : LocalDateTime.ofInstant(at, ZoneOffset.UTC);
    }

    /** Null when the row is not a character this engine can serve (an unknown rank). */
    Info toInfo() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("num", num);
        m.put("name", name);
        m.put("nameEn", nameEn);
        m.put("namePt", namePt);
        m.put("rank", rank);
        m.put("sprite", sprite);
        m.put("stats", baseStats == null ? Map.of() : baseStats);
        m.put("skills", skills == null ? List.of() : skills.getOrDefault("ids", List.of()));
        m.put("tiers", duplicates == null ? List.of() : duplicates.getOrDefault("tiers", List.of()));
        return CharacterCatalog.fromJson(MAPPER.valueToTree(m));
    }
}
