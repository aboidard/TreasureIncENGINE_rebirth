package org.bogomips.treasureInc.engine.item;

import java.util.List;

/**
 * The treasure maps of the story mode: one of each rarity from uncommon to legendary (there is no common one). Found
 * in the chests of the expeditions of the story, a map is given when an expedition is sent (and used up then): the
 * chest of that expedition holds one more item, of the rarity of the map.
 * <p>
 * A map is an ordinary item (no stats: it is not equipable) whose sprite is one of the four after those of the
 * client's sheet and skins: {@link #FIRST_GRAPHICS} + the index of its rarity. These sprites are no equipment, so
 * the forge refuses them (see {@link Equipment#forgeable(Integer)}), and the random items never get them (they are
 * past engine.items.graphics-count). Never renumber them: the client (ItemManager, TreasureMapArt) knows them.
 */
public final class TreasureMaps {

    /** The sprite of the uncommon map; the rare, epic and legendary ones follow. */
    public static final int FIRST_GRAPHICS = 325;
    /** The rarities of the maps, in the order of their sprites. */
    public static final List<String> RARITIES = List.of("uncommon", "rare", "epic", "legendary");
    /** What a map sells for, times the coefficient of its rarity (2, 5, 20, 100). */
    private static final int BASE_PRICE = 1500;
    private static final String KEY_PREFIX = "item.treasure_map.";

    private TreasureMaps() {
    }

    /** Whether there is a map of this rarity ("uncommon"... "legendary"). */
    public static boolean isRarity(String rarity) {
        return RARITIES.contains(rarity);
    }

    /** The sprite of the map of this rarity. */
    public static int graphics(String rarity) {
        int index = RARITIES.indexOf(rarity);
        if (index < 0) {
            throw new IllegalArgumentException("no treasure map of rarity " + rarity);
        }
        return FIRST_GRAPHICS + index;
    }

    /** Whether the item is a treasure map: not an equipment, with the sprite and the name of one. */
    public static boolean isMap(ItemInfo item) {
        return item != null && !item.equipable() && item.graphics() != null
                && item.graphics() >= FIRST_GRAPHICS && item.graphics() < FIRST_GRAPHICS + RARITIES.size()
                && item.name() != null && item.name().startsWith(KEY_PREFIX);
    }

    /** The map of this rarity, without an id (drawn in a chest: see ItemService#roll). */
    public static ItemInfo of(String rarity, String now) {
        int price = BASE_PRICE * ItemCatalog.Rarity.fromValue(rarity).coef();
        return new ItemInfo(0, KEY_PREFIX + rarity + ".name", null, KEY_PREFIX + rarity + ".desc", graphics(rarity),
                price, rarity, now, now, null);
    }
}
