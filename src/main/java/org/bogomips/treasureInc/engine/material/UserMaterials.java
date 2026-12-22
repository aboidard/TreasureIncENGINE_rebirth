package org.bogomips.treasureInc.engine.material;

import io.quarkus.hibernate.reactive.panache.PanacheEntityBase;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDateTime;
import java.util.Map;

/** The materials of a player, table user_materials: one row per player, see {@link Materials}. */
@Entity
@Table(name = "user_materials", schema = "public")
public class UserMaterials extends PanacheEntityBase {

    @Id
    @Column(name = "user_id")
    public Integer userId;

    @JdbcTypeCode(SqlTypes.JSON)
    public Map<String, Object> counts;

    @Column(name = "updatedat")
    public LocalDateTime updatedAt;
}
