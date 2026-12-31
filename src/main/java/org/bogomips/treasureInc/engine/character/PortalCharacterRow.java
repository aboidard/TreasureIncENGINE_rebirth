package org.bogomips.treasureInc.engine.character;

import io.quarkus.hibernate.reactive.panache.PanacheEntityBase;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;

import java.io.Serializable;
import java.util.Objects;

/**
 * A row of the table game_portal_characters: a character of a portal and its chance of being drawn, its weight in
 * thousandths of a percent, and whether the portal features it (see {@link Portal}).
 */
@Entity
@Table(name = "game_portal_characters", schema = "public")
@IdClass(PortalCharacterRow.Key.class)
public class PortalCharacterRow extends PanacheEntityBase {

    @Id
    public String portal;

    @Id
    public Integer num;

    public Integer weight;

    public Boolean featured;

    static PortalCharacterRow of(String portal, Portal.Entry entry) {
        PortalCharacterRow row = new PortalCharacterRow();
        row.portal = portal;
        row.num = entry.num();
        row.weight = entry.weight();
        row.featured = entry.featured();
        return row;
    }

    public static class Key implements Serializable {
        public String portal;
        public Integer num;

        public Key() {
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Key k && Objects.equals(portal, k.portal) && Objects.equals(num, k.num);
        }

        @Override
        public int hashCode() {
            return Objects.hash(portal, num);
        }
    }
}
