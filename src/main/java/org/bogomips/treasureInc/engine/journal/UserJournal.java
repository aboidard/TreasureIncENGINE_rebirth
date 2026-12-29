package org.bogomips.treasureInc.engine.journal;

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
 * Where a player is in a journal, table user_journals: one row per player and journal. state is {"progress":
 * {"explore": 2}, "claimed": ["chest"], "presented": true} (see {@link JournalState}).
 */
@Entity
@Table(name = "user_journals", schema = "public")
public class UserJournal extends PanacheEntityBase {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Integer id;

    @Column(name = "user_id")
    public Integer userId;

    public String journal;

    @JdbcTypeCode(SqlTypes.JSON)
    public Map<String, Object> state;

    @Column(name = "updatedat")
    public LocalDateTime updatedAt;
}
