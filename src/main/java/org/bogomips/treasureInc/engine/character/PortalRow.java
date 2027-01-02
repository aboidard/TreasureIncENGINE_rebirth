package org.bogomips.treasureInc.engine.character;

import io.quarkus.hibernate.reactive.panache.PanacheEntityBase;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.bogomips.treasureInc.engine.user.UserService.Currency;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

/** A row of the table game_portals; its characters are in game_portal_characters ({@link PortalCharacterRow}). */
@Entity
@Table(name = "game_portals", schema = "public")
public class PortalRow extends PanacheEntityBase {

    @Id
    public String code;

    public String name;

    @Column(name = "name_en")
    public String nameEn;

    @Column(name = "name_pt")
    public String namePt;

    public String image;

    public Integer cost;

    /** "gems" or "money". */
    public String currency;

    public Boolean enabled;

    @Column(name = "sortorder")
    public Integer sortOrder;

    /** Null: no guarantee, like pityDraws. */
    @Column(name = "pity_rank")
    public String pityRank;

    @Column(name = "pity_draws")
    public Integer pityDraws;

    /** What each draw brings. */
    public Integer tokens;

    /** One single draw a day at a tenth of the price. */
    @Column(name = "daily_discount")
    public Boolean dailyDiscount;

    /** UTC. */
    @Column(name = "updatedat")
    public LocalDateTime updatedAt;

    void copy(Portal p) {
        code = p.code();
        name = p.name();
        nameEn = p.nameEn();
        namePt = p.namePt();
        image = p.image();
        cost = p.cost();
        currency = Portal.currencyName(p.currency());
        enabled = p.enabled();
        sortOrder = p.sortOrder();
        pityRank = p.pity() == null ? null : p.pity().rank().name();
        pityDraws = p.pity() == null ? null : p.pity().draws();
        tokens = p.tokens();
        dailyDiscount = p.dailyDiscount();
        updatedAt = p.updatedAt() == null ? null : LocalDateTime.ofInstant(p.updatedAt(), ZoneOffset.UTC);
    }

    /** The characters unknown to the catalog are left out. */
    Portal toPortal(List<PortalCharacterRow> characters) {
        Currency c = Portal.currencyOf(currency);
        List<Portal.Entry> entries = characters.stream()
                .filter(row -> CharacterCatalog.exists(row.num) && row.weight != null && row.weight > 0)
                .map(row -> new Portal.Entry(row.num, row.weight, Boolean.TRUE.equals(row.featured),
                        row.exchangeFrom == null ? null : row.exchangeFrom.toInstant(ZoneOffset.UTC)))
                .toList();
        Instant at = updatedAt == null ? null : updatedAt.toInstant(ZoneOffset.UTC);
        return new Portal(code, name, image, cost == null ? 0 : cost, c == null ? Currency.GEMS : c,
                Boolean.TRUE.equals(enabled), sortOrder == null ? 0 : sortOrder, entries, at, nameEn, namePt,
                Portal.Pity.of(CharacterCatalog.Rank.of(pityRank), pityDraws), tokens == null ? 0 : tokens,
                Boolean.TRUE.equals(dailyDiscount));
    }
}
