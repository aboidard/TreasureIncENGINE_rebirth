package org.bogomips.treasureInc.engine.tutorial;

import io.quarkus.hibernate.reactive.panache.PanacheEntityBase;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.LocalDateTime;
import java.time.ZoneOffset;

/**
 * The step of the tutorial a player reached (see {@link Tutorial}), table user_tutorials. A player without a row has
 * finished it: the accounts created before the tutorial get none.
 */
@Entity
@Table(name = "user_tutorials", schema = "public")
public class UserTutorial extends PanacheEntityBase {

    /** The id of the player (users.id). */
    @Id
    @Column(name = "user_id")
    public Integer userId;

    public Integer step;

    @Column(name = "updatedat")
    public LocalDateTime updatedAt;

    /** The row of a new player, at the first step: written with the player (see PanacheUserRepository#create). */
    public static UserTutorial start(int userId) {
        UserTutorial row = new UserTutorial();
        row.userId = userId;
        row.step = Tutorial.WELCOME;
        row.updatedAt = LocalDateTime.now(ZoneOffset.UTC);
        return row;
    }
}
