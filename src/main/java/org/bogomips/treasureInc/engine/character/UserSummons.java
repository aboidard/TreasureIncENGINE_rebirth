package org.bogomips.treasureInc.engine.character;

import io.quarkus.hibernate.reactive.panache.PanacheEntityBase;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDateTime;
import java.util.Map;

/** The tokens, the guarantees and the daily discounts of a player, table user_summons: one row per player, see {@link CrewStore.Summons}. */
@Entity
@Table(name = "user_summons", schema = "public")
public class UserSummons extends PanacheEntityBase {

    @Id
    @Column(name = "user_id")
    public Integer userId;

    public Integer tokens;

    /** The draws since the last character of the guaranteed rank or better, by code of portal. */
    @JdbcTypeCode(SqlTypes.JSON)
    public Map<String, Integer> pity;

    /** The day of the last draw at the daily discount, by code of portal. */
    @JdbcTypeCode(SqlTypes.JSON)
    public Map<String, String> discounts;

    @Column(name = "updatedat")
    public LocalDateTime updatedAt;
}
