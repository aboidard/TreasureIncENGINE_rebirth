package org.bogomips.treasureInc.engine.item;

import com.fasterxml.jackson.annotation.JsonProperty;
import org.bogomips.treasureInc.engine.item.ItemCatalog.Rarity;

import java.util.LinkedHashMap;
import java.util.Map;

public record ItemInfo(
        @JsonProperty("id") int id,
        @JsonProperty("name") String name,
        @JsonProperty("description") String description,
        @JsonProperty("graphics") Integer graphics,
        @JsonProperty("price") Integer price,
        @JsonProperty("rarity") String rarity,
        @JsonProperty("createdat") String createdAt,
        @JsonProperty("updatedat") String updatedAt,
        @JsonProperty("descriptionId") Integer descriptionId,
        @JsonProperty("stats") Map<String, Object> stats) {

    /** Item that cannot be equipped (no stats). */
    public ItemInfo(int id, String name, String description, Integer graphics, Integer price, String rarity,
                    String createdAt, String updatedAt, Integer descriptionId) {
        this(id, name, description, graphics, price, rarity, createdAt, updatedAt, descriptionId, null);
    }

    /** Item whose description is plain text (database items). */
    public ItemInfo(int id, String name, String description, Integer graphics, Integer price, String rarity,
                    String createdAt, String updatedAt) {
        this(id, name, description, graphics, price, rarity, createdAt, updatedAt, null, null);
    }

    /** The same item with another id: an item drawn before it had one (see ItemService#roll). */
    public ItemInfo withId(int id) {
        return new ItemInfo(id, name, description, graphics, price, rarity, createdAt, updatedAt, descriptionId, stats);
    }

    /** An item is equipable when it has stats (see {@link Equipment}). */
    public boolean equipable() {
        return stats != null;
    }

    /** Plain text if present, otherwise the catalogue text for the stored description id. */
    public String resolvedDescription() {
        return description != null ? description : ItemCatalog.description(Rarity.fromValue(rarity), descriptionId);
    }

    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("name", name);
        m.put("description", resolvedDescription());
        m.put("graphics", graphics);
        m.put("price", price);
        m.put("rarity", rarity);
        m.put("createdat", createdAt);
        m.put("updatedat", updatedAt);
        m.put("stats", stats);
        return m;
    }
}
