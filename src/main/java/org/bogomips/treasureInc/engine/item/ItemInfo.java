package org.bogomips.treasureInc.engine.item;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * An item. Its texts are keys of the client's strings.csv, never text: {@code name} is the key of a noun
 * ("noun.babiole") or of a whole name ("item.tutorial.map.name"), {@code adjective} the key of its adjective
 * ("adj.terne"; "adj.insignifiant.f" when it agrees with a feminine noun) or null, {@code description} the key of
 * its description ("item.desc.common.3"). The client composes them in the language of the device.
 */
public record ItemInfo(
        @JsonProperty("id") int id,
        @JsonProperty("name") String name,
        @JsonProperty("adjective") String adjective,
        @JsonProperty("description") String description,
        @JsonProperty("graphics") Integer graphics,
        @JsonProperty("price") Integer price,
        @JsonProperty("rarity") String rarity,
        @JsonProperty("createdat") String createdAt,
        @JsonProperty("updatedat") String updatedAt,
        @JsonProperty("stats") Map<String, Object> stats) {

    /** Item with no adjective and no stats. */
    public ItemInfo(int id, String name, String description, Integer graphics, Integer price, String rarity,
                    String createdAt, String updatedAt) {
        this(id, name, null, description, graphics, price, rarity, createdAt, updatedAt, null);
    }

    /** Item with no adjective. */
    public ItemInfo(int id, String name, String description, Integer graphics, Integer price, String rarity,
                    String createdAt, String updatedAt, Map<String, Object> stats) {
        this(id, name, null, description, graphics, price, rarity, createdAt, updatedAt, stats);
    }

    /** The same item with another id: an item drawn before it had one (see ItemService#roll). */
    public ItemInfo withId(int id) {
        return new ItemInfo(id, name, adjective, description, graphics, price, rarity, createdAt, updatedAt, stats);
    }

    /** An item is equipable when it has stats (see {@link Equipment}). */
    public boolean equipable() {
        return stats != null;
    }

    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("name", name);
        m.put("adjective", adjective);
        m.put("description", description);
        m.put("graphics", graphics);
        m.put("price", price);
        m.put("rarity", rarity);
        m.put("createdat", createdAt);
        m.put("updatedat", updatedAt);
        m.put("stats", stats);
        return m;
    }
}
