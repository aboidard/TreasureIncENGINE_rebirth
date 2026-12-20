package org.bogomips.treasureInc.engine.item;

/**
 * The potion of experience: used from the inventory ("useItem"), it gives an experience bonus for a while (see
 * XpBoostService). It is an ordinary item (no stats: it is not equipable) known by its name; its sprite is the gold
 * potion of the client's sheet, which the random items may get too, with another name. That sprite shows no
 * equipment: the forge refuses it (see {@link Equipment#forgeable(Integer)}).
 */
public final class XpPotion {

    /** The gold potion of the sheet (roguelikeitems_74). Never renumber: the client knows the sprites by number. */
    public static final int GRAPHICS = 74;
    public static final String NAME = "item.xp_potion.name";
    public static final String DESCRIPTION = "item.xp_potion.desc";
    public static final String RARITY = "rare";
    /** What a potion sells for. */
    public static final int PRICE = 5000;

    private XpPotion() {
    }

    /** Whether the item is a potion of experience: not an equipment, with its name. */
    public static boolean isPotion(ItemInfo item) {
        return item != null && !item.equipable() && NAME.equals(item.name());
    }

    /** A potion without an id (drawn in a chest, or given: see ItemService#storeLocked). */
    public static ItemInfo of(String now) {
        return new ItemInfo(0, NAME, null, DESCRIPTION, GRAPHICS, PRICE, RARITY, now, now, null);
    }
}
