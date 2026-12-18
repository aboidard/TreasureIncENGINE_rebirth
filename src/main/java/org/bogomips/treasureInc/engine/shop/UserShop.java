package org.bogomips.treasureInc.engine.shop;

import io.quarkus.hibernate.reactive.panache.PanacheEntityBase;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDateTime;
import java.util.Map;

/** The last shop of the day of a player, table user_shops: one row per player, see {@link ShopState}. */
@Entity
@Table(name = "user_shops", schema = "public")
public class UserShop extends PanacheEntityBase {

    @Id
    @Column(name = "user_id")
    public Integer userId;

    @JdbcTypeCode(SqlTypes.JSON)
    public Map<String, Object> state;

    @Column(name = "updatedat")
    public LocalDateTime updatedAt;
}
