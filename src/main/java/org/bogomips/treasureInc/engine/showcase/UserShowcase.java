package org.bogomips.treasureInc.engine.showcase;

import io.quarkus.hibernate.reactive.panache.PanacheEntityBase;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDateTime;
import java.util.Map;

/** What a player shows, table user_showcases: one row per player, places is {"1": 4521} (item id by place). */
@Entity
@Table(name = "user_showcases", schema = "public")
public class UserShowcase extends PanacheEntityBase {

    @Id
    @Column(name = "user_id")
    public Integer userId;

    @JdbcTypeCode(SqlTypes.JSON)
    public Map<String, Object> places;

    @Column(name = "updatedat")
    public LocalDateTime updatedAt;
}
