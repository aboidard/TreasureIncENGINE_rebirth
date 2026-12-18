package org.bogomips.treasureInc.engine.shop;

import com.fasterxml.jackson.annotation.JsonProperty;
import org.bogomips.treasureInc.engine.item.ItemInfo;
import org.bogomips.treasureInc.engine.user.UserService.Currency;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The shop of a player for a day ("2026-12-18"): the equipments drawn for it, and how many treasure maps of each
 * rarity it bought.
 */
public record ShopState(
        @JsonProperty("day") String day,
        @JsonProperty("offers") List<Offer> offers,
        @JsonProperty("maps") Map<String, Integer> maps) {

    public ShopState {
        offers = offers == null ? List.of() : List.copyOf(offers);
        maps = maps == null ? Map.of() : Map.copyOf(maps);
    }

    /** An equipment of the day: its item has no id until it is bought, its price does not change during the day. */
    public record Offer(
            @JsonProperty("item") ItemInfo item,
            @JsonProperty("price") int price,
            @JsonProperty("currency") Currency currency,
            @JsonProperty("sold") boolean sold) {
    }

    public int mapsBought(String rarity) {
        return maps.getOrDefault(rarity, 0);
    }

    /** A copy where the offer at this index is sold. */
    ShopState withSold(int index) {
        List<Offer> all = new ArrayList<>(offers);
        Offer offer = all.get(index);
        all.set(index, new Offer(offer.item(), offer.price(), offer.currency(), true));
        return new ShopState(day, all, maps);
    }

    /** A copy with one more map of this rarity bought. */
    ShopState withMap(String rarity) {
        Map<String, Integer> all = new TreeMap<>(maps);
        all.merge(rarity, 1, Integer::sum);
        return new ShopState(day, offers, all);
    }
}
