package org.bogomips.treasureInc.engine.mine;

import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.bogomips.treasureInc.engine.character.CharacterService;
import org.bogomips.treasureInc.engine.expedition.ExpeditionConfig;
import org.bogomips.treasureInc.engine.item.ItemInfo;
import org.bogomips.treasureInc.engine.item.ItemService;
import org.bogomips.treasureInc.engine.material.MaterialStore;
import org.bogomips.treasureInc.engine.material.Materials;
import org.bogomips.treasureInc.engine.user.UserInfo;
import org.bogomips.treasureInc.engine.user.UserService;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The mine: a match 3 played in the client, for free, by a character that is not on an expedition. The engine notes
 * when a game starts; when the client brings it back, it draws the items of the chests, asks the price of the boat
 * (see {@link MineBill}) and gives what the player can pay for. The game itself is not checked, but for what the time
 * elapsed makes impossible ({@link MineConfig.Limits}).
 * <p>
 * A player has one game at a time: a new one replaces the one before, which is lost. A game is brought back once;
 * asked again (the client did not get the answer), its outcome is told again and nothing more is given.
 * Everything runs under the user's lock.
 */
@ApplicationScoped
class MineService {

    private final Store store;
    private final UserService users;
    private final ItemService items;
    private final MaterialStore materials;
    private final CharacterService characters;
    private final CharacterService.Activity activity;
    private final UserService.Lock lock;
    private final MineConfig.Limits limits;
    private final MineBill bill;
    private final List<Integer> loot;
    private final Clock clock;

    @Inject
    MineService(Store store, UserService users, ItemService items, MaterialStore materials,
                CharacterService characters, CharacterService.Activity activity, UserService.Lock lock,
                MineConfig config, ExpeditionConfig expeditions) {
        this(store, users, items, materials, characters, activity, lock, config,
                expeditions.locations().get(config.location()).loot(), Clock.systemUTC());
    }

    /** @param loot the chances of each rarity in the chests, in per mille from common to legendary */
    MineService(Store store, UserService users, ItemService items, MaterialStore materials,
                CharacterService characters, CharacterService.Activity activity, UserService.Lock lock,
                MineConfig config, List<Integer> loot, Clock clock) {
        this.store = store;
        this.users = users;
        this.items = items;
        this.materials = materials;
        this.characters = characters;
        this.activity = activity;
        this.lock = lock;
        this.limits = config.limits();
        this.bill = new MineBill(config.bill());
        this.loot = loot;
        this.clock = clock;
        if (limits.encounterSeconds() < 1) {
            throw new IllegalArgumentException("engine.mine.limits.encounter-seconds must be at least 1");
        }
    }

    /** Starts a game; the one under way, if any, is lost. */
    Uni<Start> start(String publicKey, String privateKey, int character) {
        return lock.withLock(publicKey, () -> users.openSession(publicKey, privateKey).flatMap(user -> {
            if (user == null) {
                return Uni.createFrom().item(new Start(Status.UNAUTHORIZED, null));
            }
            return characters.ownsLocked(publicKey, character).flatMap(owned -> !owned
                    ? Uni.createFrom().item(new Start(Status.NOT_FOUND, null))
                    : activity.expeditionsByCharacter(publicKey).flatMap(busy -> {
                        if (busy.containsKey(character)) {
                            return Uni.createFrom().item(new Start(Status.BUSY, null));
                        }
                        MineGame game = new MineGame(UUID.randomUUID().toString(), character,
                                clock.instant().toString(), null);
                        return store.put(publicKey, game).replaceWith(new Start(Status.OK, game));
                    }));
        }));
    }

    /** Brings a game back, whether the character died or went home: it keeps everything it found. */
    Uni<Finish> finish(String publicKey, String privateKey, String gameId, Found claimed) {
        return lock.withLock(publicKey, () -> users.openSession(publicKey, privateKey).flatMap(user -> {
            if (user == null) {
                return Uni.createFrom().item(new Finish(Status.UNAUTHORIZED, null));
            }
            return store.get(publicKey).flatMap(game -> {
                if (game == null || !game.id().equals(gameId)) {
                    return Uni.createFrom().item(new Finish(Status.NOT_FOUND, null));
                }
                return game.outcome() != null ? again(user, game) : settle(user, privateKey, game, claimed);
            });
        }));
    }

    /** The outcome already told, with the balances of now. */
    private Uni<Finish> again(UserInfo user, MineGame game) {
        return materials.getLocked(user.publicKey(), user.id()).map(owned -> {
            Map<String, Object> outcome = new LinkedHashMap<>(game.outcome());
            outcome.put("money", user.money());
            outcome.put("materials", owned.toMap());
            return new Finish(Status.OK, outcome);
        });
    }

    private Uni<Finish> settle(UserInfo user, String privateKey, MineGame game, Found claimed) {
        String publicKey = user.publicKey();
        Found found = possible(claimed, Duration.between(Instant.parse(game.startedAt()), clock.instant()));
        List<ItemInfo> drawn = items.roll(found.chests(), loot);
        MineBill.Share share = bill.affordable(drawn, found.ore(), found.plants(), user.money());
        // never more than the balance: it fits in an int
        int cost = (int) share.price().total();
        return users.spendLocked(publicKey, privateKey, cost).flatMap(spent -> switch (spent.status()) {
            case UNAUTHORIZED -> Uni.createFrom().item(new Finish(Status.UNAUTHORIZED, null));
            case NOT_ENOUGH_MONEY -> Uni.createFrom().failure(
                    new IllegalStateException("the bill of the mine is over the balance of " + publicKey));
            case OK -> items.storeLocked(publicKey, privateKey, share.items())
                    .flatMap(given -> materials.addLocked(publicKey, user.id(),
                                    Map.of(Materials.ORE, share.ore(), Materials.PLANT, share.plants()))
                            .flatMap(owned -> {
                                Map<String, Object> outcome = outcome(found, drawn, share, given);
                                outcome.put("money", spent.money());
                                outcome.put("materials", owned.toMap());
                                return store.put(publicKey, game.withOutcome(outcome))
                                        .replaceWith(new Finish(Status.OK, outcome));
                            }));
        });
    }

    private Map<String, Object> outcome(Found found, List<ItemInfo> drawn, MineBill.Share share,
                                        List<ItemInfo> given) {
        Map<String, Object> left = new LinkedHashMap<>();
        left.put("items", share.left().stream().map(ItemInfo::toMap).toList());
        left.put(Materials.ORE, found.ore() - share.ore());
        left.put(Materials.PLANT, found.plants() - share.plants());
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("items", given.stream().map(ItemInfo::toMap).toList());
        m.put(Materials.ORE, share.ore());
        m.put(Materials.PLANT, share.plants());
        m.put("monsters", found.monsters());
        m.put("chests", found.chests());
        m.put("bill", bill.toMap(share));
        // what bringing everything back would have cost
        m.put("fullPrice", bill.price(drawn, found.ore() + found.plants()).total());
        m.put("left", left);
        return m;
    }

    /** What the client says, cut down to what can be found in this time. */
    Found possible(Found claimed, Duration elapsed) {
        long seconds = Math.max(0, elapsed.toSeconds()) + limits.marginSeconds();
        int units = (int) Math.min(MAX_UNITS, seconds * limits.materialsPerSecond() + limits.materialsMargin());
        int meetings = (int) Math.min(MAX_UNITS, seconds / limits.encounterSeconds() + limits.encountersMargin());
        int ore = Math.min(claimed.ore(), units);
        int plants = Math.min(claimed.plants(), units - ore);
        int chests = Math.min(claimed.chests(), meetings);
        return new Found(plants, ore, Math.min(claimed.monsters(), meetings - chests), chests);
    }

    /** Far above what a game kept 24 hours allows: only there to stay within an int. */
    private static final int MAX_UNITS = 100_000_000;

    /** What the player found in the mine, as counted by the client. */
    record Found(int plants, int ore, int monsters, int chests) {
    }

    /** NOT_FOUND: a character the player does not have, or a game that is not its last one. */
    enum Status { OK, UNAUTHORIZED, NOT_FOUND, BUSY }

    record Start(Status status, MineGame game) {
    }

    record Finish(Status status, Map<String, Object> outcome) {
    }

    /** The last game of each player; implemented by the Redis adapter. */
    interface Store {
        /** Null when the player has none. */
        Uni<MineGame> get(String publicKey);

        /** Replaces the game before. */
        Uni<Void> put(String publicKey, MineGame game);
    }
}
