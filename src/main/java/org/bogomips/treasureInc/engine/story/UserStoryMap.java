package org.bogomips.treasureInc.engine.story;

import io.quarkus.hibernate.reactive.panache.PanacheEntityBase;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * The map of a region of the story of a player, table user_story_maps: one row per player and region it went to.
 * state is {"revealed": [7, 8, 13], "passes": {"8": 1}} (see {@link StoryMap.State}): a JSON object, as Hibernate
 * Reactive reads every JSON column as a map.
 */
@Entity
@Table(name = "user_story_maps", schema = "public")
public class UserStoryMap extends PanacheEntityBase {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Integer id;

    @Column(name = "user_id")
    public Integer userId;

    public String region;

    @JdbcTypeCode(SqlTypes.JSON)
    public Map<String, Object> state;

    @Column(name = "updatedat")
    public LocalDateTime updatedAt;
}
