package org.bogomips.treasureInc.engine.stamp;

import io.quarkus.hibernate.reactive.panache.PanacheEntityBase;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.LocalDate;
import java.time.LocalDateTime;

/** The path of stamps of a player, table user_stamps: one row per player (see {@link StampState}). */
@Entity
@Table(name = "user_stamps", schema = "public")
public class UserStamps extends PanacheEntityBase {

    @Id
    @Column(name = "user_id")
    public Integer userId;

    public Integer map;

    public Integer stamps;

    @Column(name = "stampedon")
    public LocalDate stampedOn;

    public Integer won;

    @Column(name = "updatedat")
    public LocalDateTime updatedAt;
}
