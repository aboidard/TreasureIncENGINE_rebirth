package org.bogomips.treasureInc.engine.tutorial;

import org.bogomips.treasureInc.engine.item.Equipment;
import org.bogomips.treasureInc.engine.item.ItemInfo;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The tutorial of a new player, led by Marius in the client. The engine only keeps the step the player reached and
 * gives what is always the same in it: the expedition of Kentucky Johanes (2 floors, a barricade then a rat, always
 * won) and its chest (one equipment and four trinkets), then one summon paid with exactly what the trinkets sell for.
 * <p>
 * The steps only go forward. A player who has no step (an account older than the tutorial) has finished it.
 * The numbers are known by the client (TutorialManager): never renumber them.
 */
public final class Tutorial {

    /** Marius tells who he is and why the player runs Treasure Inc. */
    public static final int WELCOME = 0;
    /** The player sends Kentucky Johanes on the expedition of the tutorial. */
    public static final int EXPEDITION = 1;
    /** The expedition is sent: the player follows it and opens its chest. Set by the engine when it is sent. */
    public static final int CHEST = 2;
    /** The player equips Kentucky Johanes with the equipment of the chest. */
    public static final int EQUIP = 3;
    /** The player sells the trinkets of the chest. */
    public static final int SELL = 4;
    /** The player summons a character with the money of the sale. */
    public static final int SUMMON = 5;
    /** The summon is made: Marius says goodbye. Set by the engine when the summon is made. */
    public static final int FAREWELL = 6;
    /** The tutorial is over. */
    public static final int DONE = 7;

    /** The character of the expedition of the tutorial, Kentucky Johanes: one of the characters of every new player. */
    public static final int CHARACTER = 1;
    /** How many floors the expedition of the tutorial goes down. */
    public static final int FLOORS = 2;

    private Tutorial() {
    }

    /** Whether a step exists. */
    public static boolean isStep(int step) {
        return step >= WELCOME && step <= DONE;
    }

    /**
     * The chests of the floors of the expedition of the tutorial, without ids: two trinkets on the first floor, the
     * equipment and two trinkets on the second one.
     *
     * @param now when the items are found (ISO-8601)
     */
    public static List<List<ItemInfo>> chests(String now) {
        return List.of(
                List.of(
                        trinket("Pièces de monnaie très anciennes",
                                "Au moins 2003. Un numismate a pleuré en les voyant ; personne ne sait si c'était de joie.",
                                46, "common", 1500, now),
                        trinket("Carte au trésor du parking",
                                "La croix rouge indique l'emplacement exact d'un trésor. Ou d'une Twingo, les avis divergent.",
                                48, "uncommon", 3200, now)),
                List.of(
                        new ItemInfo(0, "Machette émoussée de Kentucky",
                                "Elle coupe surtout le beurre, mais avec une conviction rare. Kentucky la cherchait depuis 1987.",
                                98, 6500, "rare", now, now, null, machete()),
                        trinket("Gérard, ver de terre sacré",
                                "Vénéré par une civilisation disparue. Lui, en revanche, est toujours là, et il a faim.",
                                153, "common", 1100, now),
                        trinket("Parchemin maudit",
                                "Malédiction ancestrale ou conditions générales de vente : les experts hésitent encore.",
                                142, "common", 1200, now)));
    }

    /** The price of the summon of the tutorial, in gold: what the trinkets of the chest sell for together. */
    public static int recruitCost() {
        return chests("").stream().flatMap(List::stream)
                .filter(item -> !item.equipable())
                .mapToInt(ItemInfo::price)
                .sum();
    }

    private static ItemInfo trinket(String name, String description, int graphics, String rarity, int price,
                                    String now) {
        return new ItemInfo(0, name, description, graphics, price, rarity, now, now, null, null);
    }

    /** A weapon (sprite 98, a cleaver of the sheet): a little strength and luck, and the finishing blow. */
    private static Map<String, Object> machete() {
        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put(Equipment.SLOT, Equipment.Slot.WEAPON.number());
        stats.put(Equipment.STRENGTH, 4);
        stats.put(Equipment.LUCK, 1);
        stats.put(Equipment.SKILL_PREFIX + "1", Equipment.Skill.FINISH_HIM.id());
        return stats;
    }
}
