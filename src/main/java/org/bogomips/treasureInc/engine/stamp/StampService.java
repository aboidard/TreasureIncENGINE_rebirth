package org.bogomips.treasureInc.engine.stamp;

import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.bogomips.treasureInc.engine.item.ItemInfo;
import org.bogomips.treasureInc.engine.item.ItemService;
import org.bogomips.treasureInc.engine.item.TreasureMaps;
import org.bogomips.treasureInc.engine.item.XpPotion;
import org.bogomips.treasureInc.engine.material.MaterialStore;
import org.bogomips.treasureInc.engine.material.Materials;
import org.bogomips.treasureInc.engine.mine.MineConfig;
import org.bogomips.treasureInc.engine.mine.MineDrops;
import org.bogomips.treasureInc.engine.stamp.StampConfig.Kind;
import org.bogomips.treasureInc.engine.stamp.StampConfig.Lot;
import org.bogomips.treasureInc.engine.stamp.StampConfig.Part;
import org.bogomips.treasureInc.engine.user.UserInfo;
import org.bogomips.treasureInc.engine.user.UserService;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.Supplier;
import java.util.random.RandomGenerator;
import java.util.stream.Stream;

/**
 * The daily reward: a path of stamps, one a day, each with its lot, the last one being a draw of the big wheel. The day
 * is that of the engine, never that of the phone. A stamp is noted before its lot is given, under the user's lock: it
 * can never give twice.
 */
@ApplicationScoped
public class StampService {

    private static final List<String> RARITIES = List.of("common", "uncommon", "rare", "epic", "legendary");

    private final StampStore store;
    private final UserService users;
    private final ItemService items;
    private final MaterialStore materials;
    private final UserService.Lock lock;
    private final StampConfig config;
    private final MineDrops drops;
    private final Clock clock;
    private final RandomGenerator random;

    /** @param zone the time zone whose midnight starts a new day, the same as the quests */
    @Inject
    public StampService(StampStore store, UserService users, ItemService items, MaterialStore materials,
                        UserService.Lock lock, StampConfig config, MineConfig mine,
                        @ConfigProperty(name = "engine.quests.zone", defaultValue = "Europe/Paris") String zone) {
        // one Random for all the requests: unlike the default generator, it may be shared between threads
        this(store, users, items, materials, lock, config, mine.drops(), Clock.system(ZoneId.of(zone)), new Random());
    }

    /** @param clock gives the time and the zone of the days */
    StampService(StampStore store, UserService users, ItemService items, MaterialStore materials,
                 UserService.Lock lock, StampConfig config, MineConfig.Drops drops, Clock clock,
                 RandomGenerator random) {
        check(config);
        this.store = store;
        this.users = users;
        this.items = items;
        this.materials = materials;
        this.lock = lock;
        this.config = config;
        this.drops = new MineDrops(drops.ore(), drops.plants(), random);
        this.clock = clock;
        this.random = random;
    }

    /** The path of the player today; null on bad credentials. Moving to the next path is computed, never written. */
    public Uni<View> view(String publicKey, String privateKey) {
        return lock.withLock(publicKey, () -> users.openSession(publicKey, privateKey).flatMap(user -> user == null
                ? Uni.createFrom().nullItem()
                : store.getLocked(publicKey, user.id()).map(state -> view(state, now()))));
    }

    /**
     * Takes the stamp of the day and gives its lot.
     *
     * @param map   the path the player sees ({@link StampState#map})
     * @param stamp the stamp it takes, from 1: STALE when it is not the next one of this path
     */
    public Uni<Stamped> stamp(String publicKey, String privateKey, int map, int stamp) {
        return lock.withLock(publicKey, () -> users.openSession(publicKey, privateKey).flatMap(user -> {
            if (user == null) {
                return Uni.createFrom().item(Stamped.refused(Status.UNAUTHORIZED, null));
            }
            return store.getLocked(publicKey, user.id()).flatMap(stored -> {
                // read once: midnight cannot pass between the check and the stamp
                ZonedDateTime now = now();
                LocalDate today = now.toLocalDate();
                StampState state = stored.on(today);
                if (state.isStamped(today)) {
                    return Uni.createFrom().item(Stamped.refused(Status.ALREADY_STAMPED, view(state, now)));
                }
                if (state.map() != map || state.stamps() + 1 != stamp) {
                    return Uni.createFrom().item(Stamped.refused(Status.STALE, view(state, now)));
                }
                Integer won = stamp == StampState.PATH ? part(config.wheel(), random.nextInt(100)) : null;
                Lot lot = won == null ? config.lots().get(stamp - 1) : config.wheel().get(won);
                StampState after = state.stamped(today, won);
                // noted first: a failure afterwards cannot give the lot twice
                return store.saveLocked(publicKey, after)
                        .flatMap(v -> give(user, privateKey, lot))
                        .map(given -> new Stamped(Status.OK, given, view(after, now)));
            });
        }));
    }

    private Uni<Given> give(UserInfo user, String privateKey, Lot lot) {
        String publicKey = user.publicKey();
        int money = lot.kind() == Kind.MONEY ? lot.amount() : 0;
        int gems = lot.kind() == Kind.GEMS ? lot.amount() : 0;
        Map<String, Integer> ore = lot.kind() == Kind.ORE ? drops.roll(lot.amount(), 0) : Map.of();
        List<ItemInfo> drawn = switch (lot.kind()) {
            case MONEY, GEMS, ORE -> List.of();
            case XP_POTION -> draw(lot, () -> XpPotion.of(Instant.now().toString()));
            case TREASURE_MAP -> draw(lot, () -> TreasureMaps.of(lot.rarity().orElseThrow(), Instant.now().toString()));
            case EQUIPMENT -> draw(lot, () -> items.rollEquipment(lot.rarity().orElseThrow()));
        };
        return users.credit(publicKey, money, gems, true)
                .flatMap(paid -> materials.addLocked(publicKey, user.id(), ore)
                        .flatMap(owned -> items.storeLocked(publicKey, privateKey, drawn)
                                .map(stored -> new Given(money, gems, ore, stored, paid.money(), paid.gems(), owned))));
    }

    private static List<ItemInfo> draw(Lot lot, Supplier<ItemInfo> item) {
        return Stream.generate(item).limit(lot.amount()).toList();
    }

    /** The part of the wheel (from 0) of a roll from 0 to 99. */
    static int part(List<? extends Part> wheel, int roll) {
        int left = roll;
        for (int i = 0; i < wheel.size(); i++) {
            left -= wheel.get(i).chance();
            if (left < 0) {
                return i;
            }
        }
        throw new IllegalArgumentException("no part of the wheel for " + roll);
    }

    private ZonedDateTime now() {
        return ZonedDateTime.now(clock);
    }

    private View view(StampState stored, ZonedDateTime now) {
        LocalDate today = now.toLocalDate();
        StampState state = stored.on(today);
        ZonedDateTime midnight = today.plusDays(1).atStartOfDay(now.getZone());
        // the wheel may have fewer parts than when it was turned
        boolean wheelShown = state.stamps() >= StampState.PATH && state.won() != null
                && state.won() < config.wheel().size();
        return new View(state.map(), config.maps().get(state.map() % config.maps().size()), state.stamps(),
                !state.isStamped(today), Math.max(1, Duration.between(now, midnight).getSeconds()),
                wheelShown ? state.won() : null);
    }

    StampConfig config() {
        return config;
    }

    // ---- configuration checks, when the engine starts

    static void check(StampConfig config) {
        if (config.maps().isEmpty()) {
            throw new IllegalArgumentException("engine.stamps.maps: at least one map");
        }
        if (config.lots().size() != StampState.PATH - 1) {
            throw new IllegalArgumentException("engine.stamps.lots: " + (StampState.PATH - 1)
                    + " lots, the last stamp turns the wheel");
        }
        config.lots().forEach(lot -> check("lots", lot));
        config.wheel().forEach(part -> check("wheel", part));
        if (config.wheel().stream().anyMatch(part -> part.chance() < 1)
                || config.wheel().stream().mapToInt(Part::chance).sum() != 100) {
            throw new IllegalArgumentException("engine.stamps.wheel: chances of at least 1, adding up to 100");
        }
    }

    private static void check(String list, Lot lot) {
        boolean rarityFits = switch (lot.kind()) {
            case TREASURE_MAP -> lot.rarity().filter(TreasureMaps::isRarity).isPresent();
            case EQUIPMENT -> lot.rarity().filter(RARITIES::contains).isPresent();
            default -> lot.rarity().isEmpty();
        };
        if (lot.amount() < 1 || !rarityFits) {
            throw new IllegalArgumentException("engine.stamps." + list + ": wrong amount or rarity for "
                    + lot.kind() + ": " + lot.amount() + " " + lot.rarity().orElse("-"));
        }
    }

    // ---- values

    /**
     * The path today.
     *
     * @param map       the number of the path, to send back with a stamp; location: the map it is drawn on
     * @param available whether the stamp of the day can be taken
     * @param resetIn   the seconds before midnight
     * @param won       the part of the wheel won, while a finished path is shown; null otherwise
     */
    public record View(int map, String location, int stamps, boolean available, long resetIn, Integer won) {
    }

    /** STALE: the player saw another path or another stamp. */
    public enum Status { OK, UNAUTHORIZED, STALE, ALREADY_STAMPED }

    /** What a stamp gave, then the balances and the materials of the player afterwards. */
    public record Given(int money, int gems, Map<String, Integer> ore, List<ItemInfo> items, int moneyAfter,
                        int gemsAfter, Materials materialsAfter) {
    }

    /** @param given null unless OK; view: the path afterwards, null when UNAUTHORIZED */
    public record Stamped(Status status, Given given, View view) {

        static Stamped refused(Status status, View view) {
            return new Stamped(status, null, view);
        }
    }
}
