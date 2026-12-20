package org.bogomips.treasureInc.engine.shop;

import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.bogomips.treasureInc.engine.item.ItemInfo;
import org.bogomips.treasureInc.engine.item.ItemService;
import org.bogomips.treasureInc.engine.item.TreasureMaps;
import org.bogomips.treasureInc.engine.item.XpPotion;
import org.bogomips.treasureInc.engine.user.UserInfo;
import org.bogomips.treasureInc.engine.user.UserService;
import org.bogomips.treasureInc.engine.user.UserService.Currency;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * The shop: mystery chests (an equipment of a known rarity, as many as wanted), a few equipments drawn for each player
 * every day, each sold once, treasure maps, so many of each rarity a day, and the potion of experience. The first look at the shop of a new day
 * draws its equipments; those of the day before are lost. Everything runs under the user's lock.
 */
@ApplicationScoped
public class ShopService {

    static final List<String> RARITIES = List.of("common", "uncommon", "rare", "epic", "legendary");

    private final ShopStore store;
    private final ItemService items;
    private final UserService users;
    private final UserService.Lock lock;
    private final ShopConfig config;
    private final Clock clock;

    /** @param zone the time zone whose midnight starts a new day, the same as the quests */
    @Inject
    public ShopService(ShopStore store, ItemService items, UserService users, UserService.Lock lock, ShopConfig config,
                       @ConfigProperty(name = "engine.quests.zone", defaultValue = "Europe/Paris") String zone) {
        this(store, items, users, lock, config, Clock.system(ZoneId.of(zone)));
    }

    /** @param clock gives the time and the zone of the days */
    ShopService(ShopStore store, ItemService items, UserService users, UserService.Lock lock, ShopConfig config,
                Clock clock) {
        check(config);
        this.store = store;
        this.items = items;
        this.users = users;
        this.lock = lock;
        this.config = config;
        this.clock = clock;
    }

    /** The shop of the player today; emits null on bad credentials. */
    public Uni<View> view(String publicKey, String privateKey) {
        return lock.withLock(publicKey, () -> users.openSession(publicKey, privateKey).flatMap(user -> user == null
                ? Uni.createFrom().nullItem()
                : currentLocked(user).flatMap(state -> view(user, state))));
    }

    /** Buys a mystery chest of this rarity. */
    public Uni<Purchase> buyMystery(String publicKey, String privateKey, String rarity) {
        Integer price = config.mystery().prices().get(rarity);
        return buy(publicKey, privateKey, state -> price == null ? Order.refused(Status.NOT_FOUND)
                : Order.of(price, config.mystery().currency(), () -> items.rollEquipment(rarity), state));
    }

    /**
     * Buys an equipment of the day.
     *
     * @param day  the day of the shop the player looks at: STALE when it is over, so it never pays for another item
     * @param slot the index of the equipment among those of the day
     */
    public Uni<Purchase> buyDaily(String publicKey, String privateKey, String day, int slot) {
        return buy(publicKey, privateKey, state -> {
            if (!state.day().equals(day)) {
                return Order.refused(Status.STALE);
            }
            if (slot < 0 || slot >= state.offers().size()) {
                return Order.refused(Status.NOT_FOUND);
            }
            ShopState.Offer offer = state.offers().get(slot);
            return offer.sold() ? Order.refused(Status.SOLD_OUT)
                    : Order.of(offer.price(), offer.currency(), offer::item, state.withSold(slot));
        });
    }

    /** Buys a treasure map of this rarity. */
    public Uni<Purchase> buyMap(String publicKey, String privateKey, String rarity) {
        Integer price = config.maps().prices().get(rarity);
        return buy(publicKey, privateKey, state -> {
            if (price == null) {
                return Order.refused(Status.NOT_FOUND);
            }
            return state.mapsBought(rarity) >= config.maps().maxPerDay() ? Order.refused(Status.SOLD_OUT)
                    : Order.of(price, config.maps().currency(),
                            () -> TreasureMaps.of(rarity, Instant.now().toString()), state.withMap(rarity));
        });
    }

    /** Buys a potion of experience: it goes to the inventory, where it is used. */
    public Uni<Purchase> buyPotion(String publicKey, String privateKey) {
        return buy(publicKey, privateKey, state -> Order.of(config.potion().price(), config.potion().currency(),
                () -> XpPotion.of(Instant.now().toString()), state));
    }

    private Uni<Purchase> buy(String publicKey, String privateKey, Function<ShopState, Order> choice) {
        return lock.withLock(publicKey, () -> users.openSession(publicKey, privateKey).flatMap(user -> {
            if (user == null) {
                return Uni.createFrom().item(Purchase.of(Status.UNAUTHORIZED));
            }
            return currentLocked(user).flatMap(state -> {
                Order order = choice.apply(state);
                if (order.status() != Status.OK) {
                    return Uni.createFrom().item(Purchase.of(order.status()));
                }
                return users.spendLocked(publicKey, privateKey, order.currency(), order.price())
                        .flatMap(spent -> switch (spent.status()) {
                            case UNAUTHORIZED -> Uni.createFrom().item(Purchase.of(Status.UNAUTHORIZED));
                            case NOT_ENOUGH_MONEY -> Uni.createFrom().item(new Purchase(Status.NOT_ENOUGH_MONEY, null,
                                    order.price(), order.currency(), spent.money(), null));
                            case OK -> deliver(publicKey, privateKey, state, order, spent.money());
                        });
            });
        }));
    }

    /** Gives the item once it is paid, then notes the sale. */
    private Uni<Purchase> deliver(String publicKey, String privateKey, ShopState before, Order order, int balance) {
        return items.storeLocked(publicKey, privateKey, List.of(order.item().get()))
                .flatMap(given -> (order.after().equals(before) ? Uni.createFrom().voidItem()
                        : store.save(publicKey, order.after())).replaceWith(given.get(0)))
                .flatMap(item -> users.openSession(publicKey, privateKey)
                        .flatMap(user -> view(user, order.after()))
                        .map(view -> new Purchase(Status.OK, item, order.price(), order.currency(), balance, view)));
    }

    /** The shop of today, its equipments drawn now when the last one is of another day. */
    private Uni<ShopState> currentLocked(UserInfo user) {
        String today = LocalDate.now(clock).toString();
        return store.get(user.publicKey(), user.id()).flatMap(stored -> {
            if (stored != null && today.equals(stored.day())) {
                return Uni.createFrom().item(stored);
            }
            ShopState drawn = new ShopState(today, draw(), Map.of());
            return store.save(user.publicKey(), drawn).flatMap(v -> users.markDirty(user.publicKey()))
                    .replaceWith(drawn);
        });
    }

    private List<ShopState.Offer> draw() {
        ShopConfig.Daily daily = config.daily();
        return items.rollEquipments(daily.count(), daily.weights(), daily.guaranteed()).stream()
                .map(item -> new ShopState.Offer(item, daily.prices().get(item.rarity()), daily.currency(), false))
                .toList();
    }

    private Uni<View> view(UserInfo user, ShopState state) {
        return items.list(user.publicKey()).map(list -> {
            Map<String, Integer> owned = new HashMap<>();
            list.items().stream().filter(TreasureMaps::isMap)
                    .forEach(map -> owned.merge(map.rarity(), 1, Integer::sum));
            return new View(state, resetIn(), owned, user.money(), user.gems());
        });
    }

    /** How many seconds are left before the equipments of the day are replaced. */
    private long resetIn() {
        ZonedDateTime now = ZonedDateTime.now(clock);
        ZonedDateTime midnight = now.toLocalDate().plusDays(1).atStartOfDay(now.getZone());
        return Math.max(1, Duration.between(now, midnight).getSeconds());
    }

    ShopConfig config() {
        return config;
    }

    // ---- configuration checks, when the engine starts

    private static void check(ShopConfig config) {
        checkPrices("mystery", config.mystery().prices());
        checkPrices("daily", config.daily().prices());
        checkPrices("maps", config.maps().prices());
        config.maps().prices().keySet().forEach(rarity -> {
            if (!TreasureMaps.isRarity(rarity)) {
                throw new IllegalArgumentException("engine.shop.maps: there is no treasure map of rarity " + rarity);
            }
        });
        if (config.potion().price() < 1) {
            throw new IllegalArgumentException("engine.shop.potion.price: wrong price " + config.potion().price());
        }
        ShopConfig.Daily daily = config.daily();
        List<Integer> weights = daily.weights();
        if (weights.size() != RARITIES.size() || weights.stream().anyMatch(w -> w < 0)
                || weights.stream().mapToInt(w -> w).sum() != 1000) {
            throw new IllegalArgumentException("engine.shop.daily.weights must be 5 chances adding up to 1000");
        }
        if (daily.count() < 0 || config.maps().maxPerDay() < 0) {
            throw new IllegalArgumentException("engine.shop: count and max-per-day cannot be negative");
        }
        if (!RARITIES.contains(daily.guaranteed())) {
            throw new IllegalArgumentException("engine.shop.daily.guaranteed: unknown rarity " + daily.guaranteed());
        }
        for (int i = 0; i < RARITIES.size(); i++) {
            String rarity = RARITIES.get(i);
            // the guaranteed rarity can come out even when it has no chance of its own
            if ((weights.get(i) > 0 || rarity.equals(daily.guaranteed())) && !daily.prices().containsKey(rarity)) {
                throw new IllegalArgumentException("engine.shop.daily.prices: no price for " + rarity);
            }
        }
    }

    private static void checkPrices(String shelf, Map<String, Integer> prices) {
        prices.forEach((rarity, price) -> {
            if (!RARITIES.contains(rarity) || price == null || price < 1) {
                throw new IllegalArgumentException("engine.shop." + shelf + ".prices: wrong price " + rarity + ": "
                        + price);
            }
        });
    }

    // ---- values

    /** @param ownedMaps how many treasure maps of each rarity the player has */
    public record View(ShopState state, long resetIn, Map<String, Integer> ownedMaps, int money, int gems) {
    }

    /** STALE: the equipments of the day are no longer those the player saw. SOLD_OUT: already bought today. */
    public enum Status { OK, UNAUTHORIZED, NOT_FOUND, STALE, SOLD_OUT, NOT_ENOUGH_MONEY }

    /** Outcome of a purchase; balance is what is left of the currency; view is the shop afterwards (null unless OK). */
    public record Purchase(Status status, ItemInfo item, int price, Currency currency, int balance, View view) {

        static Purchase of(Status status) {
            return new Purchase(status, null, 0, null, 0, null);
        }
    }

    /** What a player wants to buy, and the shop once it is sold. */
    private record Order(Status status, int price, Currency currency, Supplier<ItemInfo> item, ShopState after) {

        static Order of(int price, Currency currency, Supplier<ItemInfo> item, ShopState after) {
            return new Order(Status.OK, price, currency, item, after);
        }

        static Order refused(Status status) {
            return new Order(status, 0, null, null, null);
        }
    }
}
