package org.bogomips.treasureInc.engine.item;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.bogomips.treasureInc.engine.quest.QuestCatalog.Metric;
import org.bogomips.treasureInc.engine.quest.QuestTracker;
import org.bogomips.treasureInc.engine.user.UserInfo;
import org.bogomips.treasureInc.engine.user.UserService;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.random.RandomGenerator;
import java.util.stream.Collectors;

@ApplicationScoped
public class ItemService {

    private final Repository repository;
    private final Cache itemCache;
    private final UserService users;
    private final UserService.Lock lock;
    private final Equipped equipped;
    private final ItemCatalog catalog;
    private final int idBlockSize;
    private final QuestTracker quests;
    private final Shown shown;

    /** An item service that counts nothing for the quests. */
    public ItemService(Repository repository, Cache itemCache, UserService users, UserService.Lock lock,
                       Equipped equipped, int graphicsCount, int idBlockSize, double equipableChance) {
        this(repository, itemCache, users, lock, equipped, graphicsCount, idBlockSize, equipableChance,
                QuestTracker.NONE);
    }

    /** An item service for players who show nothing. */
    public ItemService(Repository repository, Cache itemCache, UserService users, UserService.Lock lock,
                       Equipped equipped, int graphicsCount, int idBlockSize, double equipableChance,
                       QuestTracker quests) {
        this(repository, itemCache, users, lock, equipped, graphicsCount, idBlockSize, equipableChance, quests,
                Shown.NONE);
    }

    /**
     * @param graphicsCount number of item sprites in the client (ItemManager.sprites); a graphics id is below it
     * @param idBlockSize   how many ids are reserved from the database sequence at once
     * @param equipableChance chance, in percent, that a generated item is an equipment
     * @param quests        where the items sold and forged are counted
     * @param shown         the items of the showcase, which are out of the inventory like the equipped ones
     */
    @Inject
    public ItemService(Repository repository, Cache itemCache, UserService users, UserService.Lock lock,
                       Equipped equipped,
                       @ConfigProperty(name = "engine.items.graphics-count") int graphicsCount,
                       @ConfigProperty(name = "engine.items.id-block-size", defaultValue = "100") int idBlockSize,
                       @ConfigProperty(name = "engine.items.equipable-chance", defaultValue = "5") double equipableChance,
                       QuestTracker quests, Shown shown) {
        this.quests = quests;
        this.shown = shown;
        if (idBlockSize < 1) {
            throw new IllegalArgumentException("engine.items.id-block-size must be at least 1, got " + idBlockSize);
        }
        this.repository = repository;
        this.itemCache = itemCache;
        this.users = users;
        this.lock = lock;
        this.equipped = equipped;
        this.catalog = new ItemCatalog(RandomGenerator.getDefault(), graphicsCount, equipableChance);
        this.idBlockSize = idBlockSize;
    }

    /** Served from Redis when present (including the "unknown user" marker); the database is only hit on a miss. */
    public Uni<ItemList> list(String publicKey) {
        return itemCache.get(publicKey).flatMap(cached -> {
            if (cached != null) {
                return Uni.createFrom().item(cached);
            }
            return repository.findByPublicKey(publicKey)
                    .flatMap(list -> itemCache.put(publicKey, list).replaceWith(list));
        });
    }

    /**
     * 1-based page of the inventory, which leaves out the items equipped on a character and those of the showcase;
     * emits null when the public key is unknown.
     */
    public Uni<Page> page(String publicKey, int page, int limit) {
        return list(publicKey).flatMap(list -> !list.userFound() ? Uni.createFrom().nullItem()
                : outIds(publicKey).map(out -> page(inventory(list, out), page, limit)));
    }

    /** Ids of the items of the user that are not in the inventory: equipped on a character, or in the showcase. */
    private Uni<Set<Integer>> outIds(String publicKey) {
        return equipped.ids(publicKey).flatMap(worn -> shown.shownIds(publicKey).map(exposed -> {
            if (exposed.isEmpty()) {
                return worn;
            }
            Set<Integer> out = new HashSet<>(worn);
            out.addAll(exposed);
            return out;
        }));
    }

    /** Whether the item is in the showcase: it must be taken back first. Call it inside the user's lock. */
    public Uni<Boolean> isShownLocked(String publicKey, int id) {
        return shown.shownIds(publicKey).map(exposed -> exposed.contains(id));
    }

    private static List<ItemInfo> inventory(ItemList list, Set<Integer> out) {
        return out.isEmpty() ? list.items() : list.items().stream().filter(i -> !out.contains(i.id())).toList();
    }

    private static Page page(List<ItemInfo> all, int page, int limit) {
        long from = (long) (page - 1) * limit;
        List<ItemInfo> slice = from >= all.size() ? List.of()
                : all.subList((int) from, (int) Math.min(all.size(), from + limit));
        return new Page(slice, page, limit, all.size());
    }

    /**
     * Generates items straight into the user's Redis list (no database write), with their final ids, pending until
     * the next synchronization inserts them; emits null on bad credentials.
     * The list is kept without expiry since Redis is then its only copy.
     * Call it inside the user's {@link UserService.Lock}.
     */
    public Uni<List<ItemInfo>> generateLocked(String publicKey, String privateKey, int count) {
        return generateLocked(publicKey, privateKey, count, (String) null);
    }

    /**
     * Like {@link #generateLocked(String, String, int)}, every item having this rarity ("common"... "legendary",
     * see {@link #isRarity}); a null rarity is drawn for each item as usual.
     */
    public Uni<List<ItemInfo>> generateLocked(String publicKey, String privateKey, int count, String rarityValue) {
        ItemCatalog.Rarity rarity = rarityValue == null ? null : ItemCatalog.Rarity.fromValue(rarityValue);
        return generateLocked(publicKey, privateKey, count,
                (index, id) -> rarity == null ? catalog.generate(id) : catalog.generate(id, rarity));
    }

    /**
     * Like {@link #generateLocked(String, String, int)}, the rarity of each item being drawn from these chances, in
     * per mille from common to legendary (an expedition's chest: see {@link ItemCatalog.Rarity#fromRoll(int, List)}).
     */
    public Uni<List<ItemInfo>> generateLocked(String publicKey, String privateKey, int count,
                                              List<Integer> rarityWeights) {
        return generateLocked(publicKey, privateKey, count, (index, id) -> catalog.generate(id, rarityWeights));
    }

    /**
     * Items drawn now from these chances (see {@link #generateLocked(String, String, int, List)}), without an id and
     * kept nowhere: the chests of an expedition, drawn when it is sent and given when it is opened (see
     * {@link #storeLocked}).
     */
    public List<ItemInfo> roll(int count, List<Integer> rarityWeights) {
        List<ItemInfo> rolled = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            rolled.add(catalog.generate(0, rarityWeights));
        }
        return rolled;
    }

    /** These items with keys for texts, those drawn by an older engine included (see ItemCatalog#withKeys). */
    public List<ItemInfo> withKeys(List<ItemInfo> rolled) {
        return rolled.stream().map(catalog::withKeys).toList();
    }

    /**
     * An item drawn now like those of {@link #roll}, but of at least this rarity ("common"... "legendary"): the reward
     * of an event that promises one (see ItemCatalog#generateAtLeast).
     */
    public ItemInfo rollAtLeast(List<Integer> rarityWeights, String minRarity) {
        return catalog.generateAtLeast(0, rarityWeights, ItemCatalog.Rarity.fromValue(minRarity));
    }

    /**
     * An item drawn now like those of {@link #roll}, of exactly this rarity ("uncommon"... "legendary"): what a
     * treasure map adds to the chest of its expedition.
     */
    public ItemInfo rollExactly(String rarity) {
        return catalog.generate(0, ItemCatalog.Rarity.fromValue(rarity));
    }

    /** An equipment drawn now, of exactly this rarity, without an id: a mystery chest of the shop. */
    public ItemInfo rollEquipment(String rarity) {
        return catalog.generateEquipment(0, ItemCatalog.Rarity.fromValue(rarity));
    }

    /** The sprite of {@link #rollOrdinaryShield}: the first shield of the client's sheet. */
    public static final int ORDINARY_SHIELD_GRAPHICS = 148;

    /** A shield of this rarity that is no equipment yet, without an id: the forge makes one of it. */
    public ItemInfo rollOrdinaryShield(String rarity) {
        return catalog.ordinary(0, ItemCatalog.Rarity.fromValue(rarity), Equipment.Kind.SHIELD,
                ORDINARY_SHIELD_GRAPHICS);
    }

    /**
     * Equipments drawn now from these chances (per mille, from common to legendary), without an id: the offers of the
     * day of the shop. At least one is of {@code minRarity} or better: when none is, one of them is drawn again.
     */
    public List<ItemInfo> rollEquipments(int count, List<Integer> rarityWeights, String minRarity) {
        RandomGenerator random = RandomGenerator.getDefault();
        ItemCatalog.Rarity min = ItemCatalog.Rarity.fromValue(minRarity);
        List<ItemCatalog.Rarity> rarities = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            rarities.add(ItemCatalog.Rarity.fromRoll(random.nextInt(1000) + 1, rarityWeights));
        }
        if (count > 0 && rarities.stream().noneMatch(r -> r.compareTo(min) >= 0)) {
            rarities.set(random.nextInt(count),
                    ItemCatalog.rarityAtLeast(rarityWeights, min, random.nextInt(1000) + 1));
        }
        return rarities.stream().map(rarity -> catalog.generateEquipment(0, rarity)).toList();
    }

    /**
     * The item of the user's inventory with this id, an equipped or shown one left out; null when there is none.
     * Call it inside the user's {@link UserService.Lock}, before {@link #takeLocked}.
     */
    public Uni<ItemInfo> findLocked(String publicKey, int id) {
        return list(publicKey).flatMap(list -> outIds(publicKey).map(out -> inventory(list, out).stream()
                .filter(item -> item.id() == id).findFirst().orElse(null)));
    }

    /**
     * Takes an item out of the user's inventory for good, for nothing (a treasure map given to an expedition): from
     * the Redis list, and from the database when it may be there already (it is not only pending). Null when the
     * inventory has no such item. Call it inside the user's {@link UserService.Lock}.
     */
    public Uni<ItemInfo> takeLocked(String publicKey, int userId, int id) {
        return findLocked(publicKey, id).flatMap(item -> {
            if (item == null) {
                return Uni.createFrom().nullItem();
            }
            return list(publicKey).flatMap(list -> {
                boolean onlyInRedis = list.pendingIds().contains(id) && !list.insertingIds().contains(id);
                Uni<Void> database = onlyInRedis ? Uni.createFrom().voidItem()
                        : repository.deleteByIds(userId, List.of(id));
                return database.flatMap(v -> itemCache.removeIds(publicKey, List.of(id))).replaceWith(item);
            });
        });
    }

    /** Gives the user items drawn by {@link #roll}, each with a new id, like {@link #generateLocked}. */
    public Uni<List<ItemInfo>> storeLocked(String publicKey, String privateKey, List<ItemInfo> rolled) {
        return generateLocked(publicKey, privateKey, rolled.size(), (index, id) -> rolled.get(index).withId(id));
    }

    /** @param generator the item of each new id, from its index among them */
    private Uni<List<ItemInfo>> generateLocked(String publicKey, String privateKey, int count,
                                               java.util.function.BiFunction<Integer, Integer, ItemInfo> generator) {
        return users.openSession(publicKey, privateKey).flatMap(user -> {
            if (user == null) {
                return Uni.createFrom().nullItem();
            }
            if (count <= 0) {
                // an empty chest: nothing to reserve (Redis refuses to take zero ids) nor to write
                return Uni.createFrom().item(List.<ItemInfo>of());
            }
            return newIds(count).flatMap(ids -> {
                List<ItemInfo> generated = new ArrayList<>();
                for (int i = 0; i < ids.size(); i++) {
                    generated.add(generator.apply(i, ids.get(i)));
                }
                return list(publicKey).flatMap(current -> {
                    List<ItemInfo> all = new ArrayList<>(current.userFound() ? current.items() : List.of());
                    all.addAll(generated);
                    Set<Integer> pending = new HashSet<>(current.pendingIds());
                    pending.addAll(ids);
                    return itemCache.persist(publicKey,
                                    new ItemList(true, all, pending, current.insertingIds(), current.modifiedIds()))
                            .flatMap(v -> users.markDirty(publicKey))
                            .replaceWith(generated);
                });
            });
        });
    }

    /** The best rarity of these items ("common"... "legendary"); null when there is none. */
    public static String bestRarity(List<ItemInfo> found) {
        return found.stream().map(item -> ItemCatalog.Rarity.fromValue(item.rarity()))
                .max(java.util.Comparator.naturalOrder()).map(ItemCatalog.Rarity::value).orElse(null);
    }

    /** True for the value of a rarity of the items: "common", "uncommon", "rare", "epic" or "legendary". */
    public static boolean isRarity(String value) {
        return value != null && java.util.Arrays.stream(ItemCatalog.Rarity.values())
                .anyMatch(r -> r.value().equals(value));
    }

    /**
     * Final ids for new items, so an item keeps its id once written to the database. They come from the pool of
     * reserved ids; when it runs low, a block of {@code idBlockSize} values is taken from the database sequence in
     * one call, and what is not used now goes to the pool.
     */
    private Uni<List<Integer>> newIds(int count) {
        return itemCache.takeIds(count).flatMap(pooled -> {
            int missing = count - pooled.size();
            if (missing == 0) {
                return Uni.createFrom().item(pooled);
            }
            return repository.nextIds(Math.max(idBlockSize, missing)).flatMap(reserved -> {
                List<Integer> ids = new ArrayList<>(pooled);
                ids.addAll(reserved.subList(0, missing));
                List<Integer> spare = reserved.subList(missing, reserved.size());
                Uni<Void> keep = spare.isEmpty() ? Uni.createFrom().voidItem() : itemCache.addIds(spare);
                return keep.replaceWith(ids);
            });
        });
    }

    /**
     * The whole operation runs under the user's lock, so two concurrent sells/generations cannot overwrite each other.
     * Sells from the Redis list. Items are validated against the cached list; pending items (not yet inserted)
     * never touch the database, except those an interrupted synchronization may have written (see
     * {@link ItemList#insertingIds}), which are deleted from it first. Otherwise the database is only called when
     * database items are sold, or when the user has no cached session to credit (the pending items' value is then
     * added in the same transaction).
     */
    public Uni<SellResult> sell(String publicKey, String privateKey, List<Integer> ids) {
        return lock.withLock(publicKey, () -> sellLocked(publicKey, privateKey, ids).flatMap(result ->
                result.status() != SellResult.Status.OK ? Uni.createFrom().item(result)
                        // the journals are kept with the session: a sale does without one
                        : users.openSession(publicKey, privateKey)
                                .flatMap(user -> quests.addLocked(publicKey, Map.of(Metric.SALES, result.soldIds().size())))
                                .replaceWith(result)));
    }

    private Uni<SellResult> sellLocked(String publicKey, String privateKey, List<Integer> ids) {
        return users.authenticate(publicKey, privateKey).flatMap(user -> {
            if (user == null) {
                return Uni.createFrom().item(SellResult.of(SellResult.Status.UNAUTHORIZED));
            }
            return list(publicKey).flatMap(list -> outIds(publicKey).flatMap(out -> {
                Map<Integer, ItemInfo> byId = new HashMap<>();
                // an equipped or shown item is not in the inventory: it must be taken back before it can be sold
                inventory(list, out).forEach(i -> byId.put(i.id(), i));
                if (!byId.keySet().containsAll(ids)) {
                    return Uni.createFrom().item(SellResult.of(SellResult.Status.NOT_FOUND));
                }
                Set<Integer> pending = list.pendingIds();
                List<Integer> dbIds = ids.stream().filter(id -> !pending.contains(id)).toList();
                int redisTotal = ids.stream().filter(pending::contains).mapToInt(id -> price(byId.get(id))).sum();
                List<Integer> maybeWritten = ids.stream().filter(list.insertingIds()::contains).toList();
                // deleted before the user is credited: if the sale fails afterwards, the items are still pending
                // and the next synchronization writes them again
                Uni<Void> cleanup = maybeWritten.isEmpty() ? Uni.createFrom().voidItem()
                        : repository.deleteByIds(user.id(), maybeWritten);
                return cleanup.flatMap(v -> dbIds.isEmpty()
                        ? sellRedisOnly(publicKey, privateKey, ids, redisTotal)
                        : sellWithDatabase(publicKey, privateKey, ids, dbIds, redisTotal));
            }));
        });
    }

    private Uni<SellResult> sellRedisOnly(String publicKey, String privateKey, List<Integer> ids, int total) {
        return users.credit(publicKey, total, true).flatMap(updated -> {
            if (updated == null) {
                return sellWithDatabase(publicKey, privateKey, ids, List.of(), total);
            }
            return itemCache.removeIds(publicKey, ids)
                    .replaceWith(new SellResult(SellResult.Status.OK, total, updated.money(), ids));
        });
    }

    private Uni<SellResult> sellWithDatabase(String publicKey, String privateKey, List<Integer> ids,
                                             List<Integer> dbIds, int extraMoney) {
        return repository.sell(publicKey, privateKey, dbIds, extraMoney).flatMap(result -> {
            if (result.status() != SellResult.Status.OK) {
                return Uni.createFrom().item(result);
            }
            // The database has just been credited: add the same amount to the cache rather than overwriting it,
            // as the cached balance may hold credits the database has not received yet.
            return itemCache.removeIds(publicKey, ids)
                    .flatMap(v -> users.credit(publicKey, result.totalPrice(), false))
                    .map(updated -> new SellResult(SellResult.Status.OK, result.totalPrice(),
                            updated == null ? result.money() : updated.money(), ids));
        });
    }

    private static int price(ItemInfo item) {
        return item.price() == null ? 0 : item.price();
    }

    // ---- forge

    /**
     * Makes an ordinary item of the inventory an equipment, for the gold its rarity costs (see {@link ForgeCosts}):
     * it keeps its sprite, gets random stats of its rarity, like a generated equipment, and keeps its id, its rarity,
     * its price and its description (see {@link ItemCatalog#forge}). A sprite of a kind gets a name of that kind;
     * a lookalike keeps its name. An icon that shows no equipment cannot be forged, before any gold is taken.
     * Under the user's lock, the gold is taken from the session, then the item is changed in the Redis list and
     * noted in {@link ItemList#modifiedIds}: the next synchronization writes it to the database (it may be a row
     * already there, or an item still pending).
     */
    public Uni<ForgeResult> forge(String publicKey, String privateKey, int itemId, ForgeCosts costs) {
        return forge(publicKey, privateKey, itemId, costs, Ingredients.NONE);
    }

    /**
     * Same, and the item also asks for the materials of its recipe (see {@link ForgeRecipes}): checked before any
     * gold is taken (MISSING_MATERIALS, with what is missing), taken together with the gold.
     */
    public Uni<ForgeResult> forge(String publicKey, String privateKey, int itemId, ForgeCosts costs,
                                  Ingredients ingredients) {
        return lock.withLock(publicKey, () -> users.openSession(publicKey, privateKey).flatMap(user -> {
            if (user == null) {
                return Uni.createFrom().item(ForgeResult.of(ForgeResult.Status.UNAUTHORIZED));
            }
            return list(publicKey).flatMap(list -> isShownLocked(publicKey, itemId).flatMap(exposed -> {
                // an item of the showcase is not in the inventory
                ItemInfo item = !list.userFound() || exposed ? null
                        : list.items().stream().filter(i -> i.id() == itemId).findFirst().orElse(null);
                if (item == null) {
                    return Uni.createFrom().item(ForgeResult.of(ForgeResult.Status.NOT_FOUND));
                }
                // an equipped item is an equipment as well
                if (item.equipable()) {
                    return Uni.createFrom().item(ForgeResult.of(ForgeResult.Status.ALREADY_EQUIPABLE));
                }
                // a potion, a book, an herb... shows no equipment: nothing is taken
                if (!ItemCatalog.forgeable(item)) {
                    return Uni.createFrom().item(ForgeResult.of(ForgeResult.Status.NOT_FORGEABLE));
                }
                int cost = costs.of(ItemCatalog.Rarity.fromValue(item.rarity()));
                Map<String, Integer> recipe = ingredients.recipe(item);
                return ingredients.missing(user, recipe).flatMap(missing -> {
                    if (!missing.isEmpty()) {
                        return Uni.createFrom().item(new ForgeResult(ForgeResult.Status.MISSING_MATERIALS, null,
                                user.money(), cost, missing));
                    }
                    return users.spendLocked(publicKey, privateKey, cost).flatMap(spent -> switch (spent.status()) {
                        case UNAUTHORIZED -> Uni.createFrom().item(ForgeResult.of(ForgeResult.Status.UNAUTHORIZED));
                        case NOT_ENOUGH_MONEY -> Uni.createFrom().item(new ForgeResult(
                                ForgeResult.Status.NOT_ENOUGH_MONEY, null, spent.money(), cost, recipe));
                        case OK -> {
                            ItemInfo forged = catalog.forge(item);
                            // no expiry: the list is the only copy of the change until the synchronization
                            yield ingredients.take(user, recipe)
                                    .flatMap(v -> itemCache.persist(publicKey, list.withModified(forged)))
                                    .flatMap(v -> users.markDirty(publicKey))
                                    .flatMap(v -> quests.addLocked(publicKey, Map.of(Metric.FORGES, 1)))
                                    .replaceWith(new ForgeResult(ForgeResult.Status.OK, forged, spent.money(), cost,
                                            recipe));
                        }
                    });
                });
            }));
        }));
    }

    /**
     * What an item needs besides gold to be forged. {@link #recipe} says what, {@link #missing} what the user lacks of
     * it (nothing: it has everything), {@link #take} takes it; both are called inside the user's lock.
     */
    public interface Ingredients {

        Ingredients NONE = new Ingredients() {
            @Override
            public Map<String, Integer> recipe(ItemInfo item) {
                return Map.of();
            }

            @Override
            public Uni<Map<String, Integer>> missing(UserInfo user, Map<String, Integer> recipe) {
                return Uni.createFrom().item(Map.of());
            }

            @Override
            public Uni<Void> take(UserInfo user, Map<String, Integer> recipe) {
                return Uni.createFrom().voidItem();
            }
        };

        Map<String, Integer> recipe(ItemInfo item);

        Uni<Map<String, Integer>> missing(UserInfo user, Map<String, Integer> recipe);

        Uni<Void> take(UserInfo user, Map<String, Integer> recipe);
    }

    /**
     * Outcome of {@link #forge}: the forged item and the balance afterwards; cost is what the forge asks in gold.
     * materials is the recipe taken, or what is missing of it for MISSING_MATERIALS.
     */
    public record ForgeResult(Status status, ItemInfo item, int money, int cost, Map<String, Integer> materials) {

        public enum Status { OK, UNAUTHORIZED, NOT_FOUND, ALREADY_EQUIPABLE, NOT_FORGEABLE, NOT_ENOUGH_MONEY,
            MISSING_MATERIALS }

        public static ForgeResult of(Status status) {
            return new ForgeResult(status, null, 0, 0, Map.of());
        }
    }

    // ---- values

    /**
     * All the items of a user; userFound=false is a cached "unknown public key" marker.
     * pendingIds are the generated items not yet written to the database (the next synchronization inserts them,
     * keeping their id). insertingIds are those among them a synchronization started to insert without confirming
     * it: the database may or may not have them. modifiedIds are items changed in Redis (e.g. forged) whose row,
     * if the database has one, must be updated by the next synchronization.
     */
    public record ItemList(
            @JsonProperty("userFound") boolean userFound,
            @JsonProperty("items") List<ItemInfo> items,
            @JsonProperty("pendingIds") Set<Integer> pendingIds,
            @JsonProperty("insertingIds") Set<Integer> insertingIds,
            @JsonProperty("modifiedIds") Set<Integer> modifiedIds) {

        public ItemList {
            pendingIds = pendingIds == null ? Set.of() : Set.copyOf(pendingIds);
            // absent from the lists cached before these fields existed
            insertingIds = insertingIds == null ? Set.of() : Set.copyOf(insertingIds);
            modifiedIds = modifiedIds == null ? Set.of() : Set.copyOf(modifiedIds);
        }

        /** A list with no item modified since it was read from the database. */
        public ItemList(boolean userFound, List<ItemInfo> items, Set<Integer> pendingIds, Set<Integer> insertingIds) {
            this(userFound, items, pendingIds, insertingIds, Set.of());
        }

        /** A list with no insertion under way. */
        public ItemList(boolean userFound, List<ItemInfo> items, Set<Integer> pendingIds) {
            this(userFound, items, pendingIds, Set.of());
        }

        /** A list with nothing waiting for the database, as read from it. */
        public ItemList(boolean userFound, List<ItemInfo> items) {
            this(userFound, items, Set.of());
        }

        public static ItemList unknownUser() {
            return new ItemList(false, List.of());
        }

        /** A copy without these items. */
        public ItemList without(Collection<Integer> ids) {
            Set<Integer> removed = new HashSet<>(ids);
            return new ItemList(userFound, items.stream().filter(i -> !removed.contains(i.id())).toList(),
                    minus(pendingIds, removed), minus(insertingIds, removed), minus(modifiedIds, removed));
        }

        /** A copy where this item replaces the one with its id, which the next synchronization must update. */
        public ItemList withModified(ItemInfo item) {
            Set<Integer> modified = new HashSet<>(modifiedIds);
            modified.add(item.id());
            return new ItemList(userFound, items.stream().map(i -> i.id() == item.id() ? item : i).toList(),
                    pendingIds, insertingIds, modified);
        }

        /** True when something in the list is missing from the database: it must then never expire. */
        public boolean hasChanges() {
            return !pendingIds.isEmpty() || !modifiedIds.isEmpty();
        }

        private static Set<Integer> minus(Set<Integer> ids, Set<Integer> removed) {
            return ids.stream().filter(id -> !removed.contains(id)).collect(Collectors.toSet());
        }
    }

    public record Page(List<ItemInfo> items, int page, int limit, int total) {
    }

    public record SellResult(Status status, int totalPrice, int money, List<Integer> soldIds) {

        public enum Status { OK, UNAUTHORIZED, NOT_FOUND }

        public static SellResult of(Status status) {
            return new SellResult(status, 0, 0, List.of());
        }
    }

    // ---- ports, implemented by the Panache and Redis adapters

    public interface Repository {
        /** All items of the user ordered by id; ItemList.unknownUser() when the public key does not exist. */
        Uni<ItemList> findByPublicKey(String publicKey);

        /**
         * Atomically deletes the database items (all must belong to the user; ids may be empty) and credits their
         * price to the user's money; extraMoney is the value of pending (not yet inserted) items sold alongside.
         */
        Uni<SellResult> sell(String publicKey, String privateKey, List<Integer> ids, int extraMoney);

        /** Takes {@code count} values from the items id sequence in one round trip: unique, not always consecutive. */
        Uni<List<Integer>> nextIds(int count);

        /**
         * Inserts pending items for the user, with the ids they already have. Those the user already has in the
         * database are left alone, so an interrupted synchronization can be run again.
         */
        Uni<Void> insertAll(int userId, List<ItemInfo> items);

        /**
         * Writes these items over the user's rows with the same ids (name, description, sprite, price, rarity,
         * stats). An item the database does not have, or that belongs to another user, is left alone.
         */
        Uni<Void> updateAll(int userId, List<ItemInfo> items);

        Uni<Void> deleteByIds(int userId, List<Integer> ids);
    }

    /** Implemented by the character domain. */
    public interface Equipped {
        /** Ids of the items equipped on the characters of the user; empty when the public key is unknown. */
        Uni<Set<Integer>> ids(String publicKey);
    }

    /** Implemented by the showcase domain. */
    public interface Shown {

        /** Nobody shows anything. */
        Shown NONE = publicKey -> Uni.createFrom().item(Set.of());

        /** Ids of the items the user shows; empty when the public key is unknown. */
        Uni<Set<Integer>> shownIds(String publicKey);
    }

    public interface Cache {
        /** Null when nothing is cached for this public key. */
        Uni<ItemList> get(String publicKey);

        Uni<Void> put(String publicKey, ItemList list);

        /** Stores the list without expiry: used while it holds pending items, which have no database copy. */
        Uni<Void> persist(String publicKey, ItemList list);

        /** Takes up to {@code count} ids from the pool of reserved ids, shared by every engine instance; fewer (or none) when it runs low. */
        Uni<List<Integer>> takeIds(int count);

        /** Puts reserved ids, taken from the database sequence, in the pool. */
        Uni<Void> addIds(List<Integer> ids);

        /** Removes the given item ids from the cached list (items and pending ids), if any. */
        Uni<Void> removeIds(String publicKey, Collection<Integer> ids);

        /** Drops the cached list, whatever its expiry. */
        Uni<Void> evict(String publicKey);
    }
}
