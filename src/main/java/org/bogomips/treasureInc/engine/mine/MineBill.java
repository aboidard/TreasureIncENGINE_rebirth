package org.bogomips.treasureInc.engine.mine;

import org.bogomips.treasureInc.engine.item.ItemInfo;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What the boat that brings the loot of the mine home costs: a price for each item (by rarity) and each unit of
 * material, times the rate of the boat it takes to carry them all. More loot asks for a bigger boat, which makes
 * everything dearer.
 */
class MineBill {

    /** The rarities, from the best to the worst. */
    static final List<String> RARITIES = List.of("legendary", "epic", "rare", "uncommon", "common");

    private final MineConfig.Bill config;

    MineBill(MineConfig.Bill config) {
        int load = 0;
        int rate = 0;
        List<MineConfig.Boat> boats = config.boats();
        for (int i = 0; i < boats.size(); i++) {
            MineConfig.Boat boat = boats.get(i);
            boolean last = i == boats.size() - 1;
            if (boat.maxLoad().isPresent() == last || !last && boat.maxLoad().get() <= load || boat.rate() < rate
                    || boat.rate() < 1) {
                throw new IllegalArgumentException("engine.mine.bill.boats: from the smallest to the biggest, dearer "
                        + "and dearer, only the last one without max-load; wrong: " + boat.name());
            }
            load = boat.maxLoad().orElse(load);
            rate = boat.rate();
        }
        if (boats.isEmpty() || config.material() < 0 || config.itemLoad() < 0
                || !RARITIES.stream().allMatch(r -> config.items().getOrDefault(r, -1) >= 0)) {
            throw new IllegalArgumentException("engine.mine.bill: a price is needed for each rarity and for the "
                    + "materials, and at least one boat");
        }
        this.config = config;
    }

    /** What the client needs to show, during the game, the boat it would take: the boats and the room of an item. */
    Map<String, Object> cargo() {
        List<Object> boats = new ArrayList<>();
        for (MineConfig.Boat boat : config.boats()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", boat.name());
            // the last one has none
            boat.maxLoad().ifPresent(max -> m.put("maxLoad", max));
            m.put("rate", boat.rate());
            boats.add(m);
        }
        Map<String, Object> cargo = new LinkedHashMap<>();
        cargo.put("itemLoad", config.itemLoad());
        cargo.put("boats", boats);
        return cargo;
    }

    /** The price of bringing back these items and so many units of material. */
    Price price(List<ItemInfo> items, int materials) {
        long load = (long) items.size() * config.itemLoad() + materials;
        MineConfig.Boat boat = config.boats().stream()
                .filter(b -> b.maxLoad().isEmpty() || load <= b.maxLoad().get()).findFirst().orElseThrow();
        long plain = (long) materials * config.material();
        for (ItemInfo item : items) {
            plain += config.items().get(item.rarity());
        }
        return new Price(boat.name(), boat.rate(), plain, plain * boat.rate() / 100);
    }

    /**
     * The part of the loot the player can pay for: the items from the best to the most common, each one taken if it
     * still can be paid with those before, then as many materials as possible, ore and plants in the same proportion.
     */
    Share affordable(List<ItemInfo> items, int ore, int plants, int money) {
        List<ItemInfo> taken = new ArrayList<>();
        List<ItemInfo> left = new ArrayList<>();
        List<ItemInfo> sorted = items.stream()
                .sorted(Comparator.comparingInt(item -> RARITIES.indexOf(item.rarity()))).toList();
        for (ItemInfo item : sorted) {
            taken.add(item);
            if (price(taken, 0).total() > money) {
                taken.remove(taken.size() - 1);
                left.add(item);
            }
        }
        int all = ore + plants;
        int low = 0;
        int high = all;
        while (low < high) {
            int middle = low + (high - low + 1) / 2;
            if (price(taken, middle).total() <= money) {
                low = middle;
            } else {
                high = middle - 1;
            }
        }
        int oreTaken = all == 0 ? 0 : (int) Math.min(ore, Math.round((double) low * ore / all));
        int plantsTaken = Math.min(plants, low - oreTaken);
        return new Share(List.copyOf(taken), List.copyOf(left), oreTaken, plantsTaken,
                price(taken, oreTaken + plantsTaken));
    }

    /** The bill as the client shows it: its lines before the rate of the boat, then the total. */
    Map<String, Object> toMap(Share share) {
        List<Object> lines = new ArrayList<>();
        for (String rarity : RARITIES) {
            int count = (int) share.items().stream().filter(item -> rarity.equals(item.rarity())).count();
            if (count > 0) {
                lines.add(line("rarity", rarity, count, config.items().get(rarity)));
            }
        }
        if (share.materials() > 0) {
            lines.add(line("material", "all", share.materials(), config.material()));
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("lines", lines);
        m.put("subtotal", share.price().plain());
        m.put("boat", share.price().boat());
        m.put("rate", share.price().rate());
        m.put("total", share.price().total());
        return m;
    }

    private static Map<String, Object> line(String kind, String value, int count, int price) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("kind", kind);
        m.put("value", value);
        m.put("count", count);
        m.put("price", price);
        m.put("total", (long) count * price);
        return m;
    }

    /** @param plain the prices added up; total is what is paid, plain times the rate (in percent) of the boat */
    record Price(String boat, int rate, long plain, long total) {
    }

    /** What the player brings home and what stays behind; price is that of what it brings home. */
    record Share(List<ItemInfo> items, List<ItemInfo> left, int ore, int plants, Price price) {

        int materials() {
            return ore + plants;
        }
    }
}
