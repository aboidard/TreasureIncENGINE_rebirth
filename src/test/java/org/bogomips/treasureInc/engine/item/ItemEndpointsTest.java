package org.bogomips.treasureInc.engine.item;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.smallrye.mutiny.Uni;
import org.bogomips.treasureInc.engine.character.CrewStore;
import org.bogomips.treasureInc.engine.character.InMemoryCrews;
import org.bogomips.treasureInc.engine.item.ItemCatalog.Rarity;
import org.bogomips.treasureInc.engine.item.ItemService.ItemList;
import org.bogomips.treasureInc.engine.item.ItemService.SellResult;
import org.bogomips.treasureInc.engine.messaging.RequestHandler;
import org.bogomips.treasureInc.engine.sync.CacheSyncService;
import org.bogomips.treasureInc.engine.user.*;
import org.bogomips.treasureInc.engine.user.UserService.CachedSession;
import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class ItemEndpointsTest {

    private static final String PUB = "12345678900";
    private static final String PRIV = "secret";
    private static final int GRAPHICS_COUNT = 7;
    private static final int ID_BLOCK_SIZE = 4;

    private final ObjectMapper mapper = new ObjectMapper();
    private final AtomicInteger dbReads = new AtomicInteger();
    private final AtomicInteger dbSells = new AtomicInteger();
    private final Map<String, CachedSession> users = new HashMap<>();
    private final Map<String, ItemList> itemCache = new HashMap<>();
    private final List<ItemInfo> dbItems = new ArrayList<>(List.of(
            new ItemInfo(1, "a", "d", 1, 100, "common", "t", "t"),
            new ItemInfo(2, "b", "d", 2, 250, "rare", "t", "t"),
            new ItemInfo(3, "c", "d", 3, 50, "common", "t", "t")));
    private int dbMoney = 1000;
    // simulates a Redis failure striking right after the items reached the database
    private boolean failCacheAfterInsert;
    private boolean cacheDown;
    private int syncedMoney = -1;
    // a user whose balance cannot be written to the "database"
    private int failingUserId = -1;
    // the database sequence: database items above use ids 1..3
    private int dbSequence = 100;
    private final List<Integer> nextIdsCalls = new ArrayList<>();
    // the items written over their database rows by the synchronizations
    private final List<ItemInfo> dbUpdates = new ArrayList<>();
    private final Deque<Integer> idPool = new ArrayDeque<>();

    private final ItemService.Repository itemRepo = new ItemService.Repository() {
        public Uni<ItemList> findByPublicKey(String pk) {
            dbReads.incrementAndGet();
            return Uni.createFrom().item(PUB.equals(pk) ? new ItemList(true, List.copyOf(dbItems)) : ItemList.unknownUser());
        }

        public Uni<List<Integer>> nextIds(int count) {
            nextIdsCalls.add(count);
            List<Integer> ids = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                ids.add(++dbSequence);
            }
            return Uni.createFrom().item(ids);
        }

        public Uni<Void> insertAll(int userId, List<ItemInfo> items) {
            for (ItemInfo i : items) {
                // as the contract says: an item already written is left alone
                if (dbItems.stream().anyMatch(d -> d.id() == i.id())) {
                    continue;
                }
                dbItems.add(new ItemInfo(i.id(), i.name(), i.adjective(), i.description(), i.graphics(), i.price(),
                        i.rarity(), "t", "t", i.stats()));
            }
            cacheDown = failCacheAfterInsert;
            return Uni.createFrom().voidItem();
        }

        public Uni<Void> updateAll(int userId, List<ItemInfo> items) {
            dbUpdates.addAll(items);
            for (ItemInfo i : items) {
                // as the contract says: only the rows the database has are written
                dbItems.replaceAll(d -> d.id() != i.id() ? d : new ItemInfo(i.id(), i.name(), i.adjective(),
                        i.description(), i.graphics(), i.price(), i.rarity(), "t", "t", i.stats()));
            }
            return Uni.createFrom().voidItem();
        }

        public Uni<Void> deleteByIds(int userId, List<Integer> ids) {
            dbItems.removeIf(i -> ids.contains(i.id()));
            return Uni.createFrom().voidItem();
        }

        public Uni<SellResult> sell(String pk, String priv, List<Integer> ids, int extra) {
            dbSells.incrementAndGet();
            if (!PUB.equals(pk) || !PRIV.equals(priv)) {
                return Uni.createFrom().item(SellResult.of(SellResult.Status.UNAUTHORIZED));
            }
            List<ItemInfo> sold = dbItems.stream().filter(i -> ids.contains(i.id())).toList();
            if (sold.size() != ids.size()) {
                return Uni.createFrom().item(SellResult.of(SellResult.Status.NOT_FOUND));
            }
            int total = sold.stream().mapToInt(ItemInfo::price).sum() + extra;
            dbItems.removeAll(sold);
            dbMoney += total;
            return Uni.createFrom().item(new SellResult(SellResult.Status.OK, total, dbMoney, ids));
        }
    };

    private final ItemService.Cache cache = new ItemService.Cache() {
        public Uni<ItemList> get(String pk) {
            return Uni.createFrom().item(itemCache.get(pk));
        }

        public Uni<Void> put(String pk, ItemList l) {
            return persist(pk, l);
        }

        public Uni<Void> persist(String pk, ItemList l) {
            if (cacheDown) {
                return Uni.createFrom().failure(new IllegalStateException("redis down"));
            }
            itemCache.put(pk, l);
            return Uni.createFrom().voidItem();
        }

        public Uni<List<Integer>> takeIds(int count) {
            if (count <= 0) {
                // as Redis does
                throw new IllegalArgumentException("`count` must be greater than zero");
            }
            List<Integer> ids = new ArrayList<>();
            while (ids.size() < count && !idPool.isEmpty()) {
                ids.add(idPool.poll());
            }
            return Uni.createFrom().item(ids);
        }

        public Uni<Void> addIds(List<Integer> ids) {
            idPool.addAll(ids);
            return Uni.createFrom().voidItem();
        }

        public Uni<Void> evict(String k) {
            itemCache.remove(k);
            return Uni.createFrom().voidItem();
        }

        public Uni<Void> removeIds(String pk, Collection<Integer> ids) {
            ItemList l = itemCache.get(pk);
            if (l != null) {
                itemCache.put(pk, l.without(ids));
            }
            return Uni.createFrom().voidItem();
        }
    };

    private final UserService.Cache userCache = new UserService.Cache() {
        public Uni<CachedSession> get(String k) {
            return Uni.createFrom().item(users.get(k));
        }

        public Uni<Void> evict(String k) {
            users.remove(k);
            return Uni.createFrom().voidItem();
        }

        public io.smallrye.mutiny.Multi<CachedSession> scan() {
            return io.smallrye.mutiny.Multi.createFrom().iterable(java.util.List.copyOf(users.values()));
        }

        public Uni<Void> put(String k, CachedSession s) {
            users.put(k, s);
            return Uni.createFrom().voidItem();
        }
    };

    private final UserService.Repository userRepo = new UserService.Repository() {
        public Uni<UserInfo> login(String pub, String priv) {
            return Uni.createFrom().nullItem();
        }

        public Uni<UserInfo> authenticate(String pub, String priv) {
            return Uni.createFrom().item(PUB.equals(pub) && PRIV.equals(priv)
                    ? new UserInfo(1, pub, dbMoney, "t", "t", "t") : null);
        }

        public Uni<Boolean> exists(String pub) {
            return Uni.createFrom().item(false);
        }

        public Uni<Void> updateBalance(int id, int money, int gems) {
            if (id == failingUserId) {
                return Uni.createFrom().failure(new IllegalStateException("database down"));
            }
            syncedMoney = money;
            return Uni.createFrom().voidItem();
        }

        public Uni<UserInfo> create(String pub, String priv, int money) {
            throw new UnsupportedOperationException();
        }
    };

    /** Single-threaded tests need no mutual exclusion; only records the keys it was asked to lock. */
    private final List<String> locked = new ArrayList<>();
    private final UserService.Lock lock = new UserService.Lock() {
        public <T> Uni<T> withLock(String publicKey, java.util.function.Supplier<Uni<T>> action) {
            locked.add(publicKey);
            return Uni.createFrom().deferred(action::get);
        }
    };
    private final InMemoryCrews crews = new InMemoryCrews(PUB, 1);
    private final CrewStore crewStore = crews.store();
    private final UserService userService = new UserService(userRepo, userCache, lock, 10000);
    private final ItemService service = new ItemService(itemRepo, cache, userService, lock, crewStore, GRAPHICS_COUNT, ID_BLOCK_SIZE, 0);
    private final ItemEndpoints endpoints = new ItemEndpoints(service, userService);
    private final ForgeCosts forgeCosts = new ForgeCosts(Map.of(Rarity.COMMON, 1000, Rarity.UNCOMMON, 2000,
            Rarity.RARE, 5000, Rarity.EPIC, 10000, Rarity.LEGENDARY, 20000));
    private final ForgeEndpoints forge = new ForgeEndpoints(service, forgeCosts);

    private JsonNode call(RequestHandler h, String json) throws Exception {
        return mapper.valueToTree(h.handle(mapper.readTree(json)).await().indefinitely());
    }

    /** Items as a chest gives them to the client, in the reply format of the other requests. */
    private JsonNode generate(int count) {
        List<ItemInfo> generated = service.generateLocked(PUB, PRIV, count).await().indefinitely();
        return mapper.valueToTree(Map.of("payload", Map.of("items", generated.stream().map(ItemInfo::toMap).toList())));
    }

    @Test
    void publicGetPagesAndUsesCache() throws Exception {
        RequestHandler h = endpoints.getItems();
        JsonNode p1 = call(h, "{\"user\":\"" + PUB + "\",\"page\":1,\"limit\":2}");
        assertEquals(200, p1.get("status").asInt());
        assertEquals(2, p1.at("/payload/items").size());
        assertEquals(3, p1.at("/payload/total").asInt());
        JsonNode p2 = call(h, "{\"user\":\"" + PUB + "\",\"page\":2,\"limit\":2}");
        assertEquals(1, p2.at("/payload/items").size());
        assertEquals(3, p2.at("/payload/items/0/id").asInt());
        assertEquals(1, dbReads.get());
    }

    @Test
    void getValidatesInputAndUnknownUser() throws Exception {
        RequestHandler h = endpoints.getItems();
        assertEquals(400, call(h, "{\"user\":\"abc\"}").get("status").asInt());
        assertEquals(400, call(h, "{\"user\":\"" + PUB + "\",\"limit\":1000}").get("status").asInt());
        assertEquals(404, call(h, "{\"user\":\"99999999999\"}").get("status").asInt());
        call(h, "{\"user\":\"99999999999\"}");
        assertEquals(1, dbReads.get());
    }

    @Test
    void privateGetChecksKey() throws Exception {
        RequestHandler h = endpoints.getPrivateItems();
        assertEquals(401, call(h, "{\"user\":\"" + PUB + "\",\"private_key\":\"bad\"}").get("status").asInt());
        assertEquals(401, call(h, "{\"user\":\"" + PUB + "\"}").get("status").asInt());
        assertEquals(200, call(h, "{\"user\":\"" + PUB + "\",\"private_key\":\"secret\"}").get("status").asInt());
    }

    @Test
    void generateStoresInRedisOnly() {
        assertNull(service.generateLocked(PUB, "bad", 2).await().indefinitely());

        JsonNode r = generate(5);
        assertEquals(5, r.at("/payload/items").size());
        for (JsonNode i : r.at("/payload/items")) {
            assertTrue(i.get("id").asInt() > 100, "id from the database sequence");
            assertTrue(i.get("description").isTextual());
            assertFalse(i.get("name").asText().isBlank());
            int graphics = i.get("graphics").asInt(-1);
            assertTrue(i.get("graphics").isInt() && graphics >= 0 && graphics < GRAPHICS_COUNT, "graphics " + i.get("graphics"));
        }
        assertEquals(8, itemCache.get(PUB).items().size());
        assertEquals(Set.of(101, 102, 103, 104, 105), itemCache.get(PUB).pendingIds());
        assertTrue(itemCache.get(PUB).items().get(3).description().startsWith("item.desc."));
        assertEquals(3, dbItems.size());
    }

    @Test
    void generatingNothingGivesAnEmptyList() {
        // the chest of a character that died on the first floor
        assertNull(service.generateLocked(PUB, "bad", 0).await().indefinitely());
        assertTrue(service.generateLocked(PUB, PRIV, 0).await().indefinitely().isEmpty());
        assertTrue(nextIdsCalls.isEmpty());
        assertNull(itemCache.get(PUB));
    }

    @Test
    void rarityTable() {
        assertEquals(Rarity.COMMON, Rarity.fromRoll(650));
        assertEquals(Rarity.UNCOMMON, Rarity.fromRoll(651));
        assertEquals(Rarity.RARE, Rarity.fromRoll(990));
        assertEquals(Rarity.EPIC, Rarity.fromRoll(999));
        assertEquals(Rarity.LEGENDARY, Rarity.fromRoll(1000));
    }

    @Test
    void weightedRarityTable() {
        List<Integer> firstLevel = List.of(880, 110, 10, 0, 0);
        assertEquals(Rarity.COMMON, Rarity.fromRoll(880, firstLevel));
        assertEquals(Rarity.UNCOMMON, Rarity.fromRoll(881, firstLevel));
        assertEquals(Rarity.RARE, Rarity.fromRoll(991, firstLevel));
        // no chance at all of an epic or a legendary item there
        assertEquals(Rarity.RARE, Rarity.fromRoll(1000, firstLevel));
        List<Integer> thirdLevel = List.of(450, 280, 220, 45, 5);
        assertEquals(Rarity.EPIC, Rarity.fromRoll(995, thirdLevel));
        assertEquals(Rarity.LEGENDARY, Rarity.fromRoll(996, thirdLevel));
        // the standard chances give the standard table
        List<Integer> standard = List.of(650, 200, 140, 9, 1);
        for (int roll = 1; roll <= 1000; roll++) {
            assertEquals(Rarity.fromRoll(roll), Rarity.fromRoll(roll, standard), "roll " + roll);
        }
    }

    @Test
    void syncWritesPendingChangesOncePastMaxAge() throws Exception {
        users.put(PUB, new CachedSession(new UserInfo(1, PUB, 1000, "t", "t", "t"), "old", CachedSession.hashKey(PRIV)));
        JsonNode gen = generate(2);
        int id1 = gen.at("/payload/items/0/id").asInt();
        int id2 = gen.at("/payload/items/1/id").asInt();
        call(endpoints.sellItems(), "{\"user\":\"" + PUB + "\",\"private_key\":\"secret\",\"items\":[{\"id\":" + id2 + "}]}");
        assertTrue(users.get(PUB).dirty());
        int soldPrice = gen.at("/payload/items/1/price").asInt();

        CacheSyncService sync = new CacheSyncService(userCache, cache, userRepo, itemRepo, lock, crewStore, java.time.Duration.ofMinutes(3), java.time.Duration.ofHours(1));
        // too early: lastSync is "old"-based, so force a recent one
        users.put(PUB, users.get(PUB).synced(java.time.Instant.now(), true));
        assertEquals(0, sync.syncDue(java.time.Instant.now()).await().indefinitely());
        assertEquals(-1, syncedMoney);

        assertEquals(1, sync.syncDue(java.time.Instant.now().plusSeconds(181)).await().indefinitely());
        assertEquals(1000 + soldPrice, syncedMoney);
        assertFalse(users.get(PUB).dirty());
        // the unsold item is inserted with its id, which does not change; the sold one never reaches the database
        assertEquals(id1, itemCache.get(PUB).items().get(3).id());
        assertTrue(itemCache.get(PUB).pendingIds().isEmpty());
        assertTrue(dbItems.stream().anyMatch(i -> i.id() == id1));
        assertTrue(dbItems.stream().noneMatch(i -> i.id() == id2));

        // nothing pending anymore
        assertEquals(0, sync.syncDue(java.time.Instant.now().plusSeconds(1000)).await().indefinitely());
    }

    @Test
    void anItemCanBeSoldWithItsGenerationIdAfterTheSync() throws Exception {
        String justNow = java.time.Instant.now().toString();
        users.put(PUB, new CachedSession(new UserInfo(1, PUB, 1000, "t", "t", "t"), justNow, CachedSession.hashKey(PRIV)));
        JsonNode gen = generate(1);
        int id = gen.at("/payload/items/0/id").asInt();
        CacheSyncService sync = new CacheSyncService(userCache, cache, userRepo, itemRepo, lock, crewStore,
                java.time.Duration.ofMinutes(3), java.time.Duration.ofHours(1));
        assertEquals(1, sync.syncDue(java.time.Instant.now().plusSeconds(181)).await().indefinitely());

        // the client never heard of the sync and still uses the id it got at generation
        JsonNode r = call(endpoints.sellItems(), "{\"user\":\"" + PUB + "\",\"private_key\":\"secret\",\"items\":[{\"id\":" + id + "}]}");
        assertEquals(200, r.get("status").asInt());
        assertEquals(1, dbSells.get(), "the item is in the database now, so the sale goes through it");
        assertTrue(dbItems.stream().noneMatch(i -> i.id() == id));
    }

    /** A sync that dies between the database insert and the update of the Redis list. */
    private CacheSyncService interruptedSync() {
        CacheSyncService sync = new CacheSyncService(userCache, cache, userRepo, itemRepo, lock, crewStore,
                java.time.Duration.ofMinutes(3), java.time.Duration.ofHours(1));
        failCacheAfterInsert = true;
        assertEquals(0, sync.syncDue(java.time.Instant.now().plusSeconds(181)).await().indefinitely());
        failCacheAfterInsert = false;
        cacheDown = false;
        return sync;
    }

    @Test
    void anInterruptedSyncIsCompletedByTheNextOne() {
        String justNow = java.time.Instant.now().toString();
        users.put(PUB, new CachedSession(new UserInfo(1, PUB, 1000, "t", "t", "t"), justNow, CachedSession.hashKey(PRIV)));
        int id = generate(1).at("/payload/items/0/id").asInt();

        CacheSyncService sync = interruptedSync();
        assertTrue(users.get(PUB).dirty());
        assertTrue(itemCache.get(PUB).pendingIds().contains(id));
        // generated after the failure: it must not stay stuck behind the first one
        int later = generate(1).at("/payload/items/0/id").asInt();

        assertEquals(1, sync.syncDue(java.time.Instant.now().plusSeconds(181)).await().indefinitely());
        assertFalse(users.get(PUB).dirty());
        assertTrue(itemCache.get(PUB).pendingIds().isEmpty());
        assertTrue(itemCache.get(PUB).insertingIds().isEmpty());
        assertEquals(1, dbItems.stream().filter(i -> i.id() == id).count());
        assertEquals(1, dbItems.stream().filter(i -> i.id() == later).count());
    }

    @Test
    void anItemSoldAfterAnInterruptedSyncLeavesTheDatabase() throws Exception {
        String justNow = java.time.Instant.now().toString();
        users.put(PUB, new CachedSession(new UserInfo(1, PUB, 1000, "t", "t", "t"), justNow, CachedSession.hashKey(PRIV)));
        JsonNode gen = generate(1);
        int id = gen.at("/payload/items/0/id").asInt();
        int price = gen.at("/payload/items/0/price").asInt();
        interruptedSync();
        // the list left by the failed sync is rewritten here: it must keep what it knows
        generate(1);

        JsonNode r = call(endpoints.sellItems(), "{\"user\":\"" + PUB + "\",\"private_key\":\"secret\",\"items\":[{\"id\":" + id + "}]}");
        assertEquals(200, r.get("status").asInt());
        assertEquals(1000 + price, r.at("/payload/money").asInt());
        assertTrue(dbItems.stream().noneMatch(i -> i.id() == id), "a sold item must not come back");
        assertTrue(itemCache.get(PUB).items().stream().noneMatch(i -> i.id() == id));
        assertTrue(itemCache.get(PUB).insertingIds().isEmpty());
    }

    @Test
    void idsAreReservedFromTheDatabaseByBlock() {
        users.put(PUB, new CachedSession(new UserInfo(1, PUB, 1000, "t", "t", "t"), "old", CachedSession.hashKey(PRIV)));

        generate(3);
        assertEquals(List.of(ID_BLOCK_SIZE), nextIdsCalls, "a first block is reserved");
        assertEquals(List.of(104), List.copyOf(idPool), "what is not used now stays in the pool");

        generate(1);
        assertEquals(1, nextIdsCalls.size(), "served from the pool, no database call");

        generate(2);
        assertEquals(List.of(ID_BLOCK_SIZE, ID_BLOCK_SIZE), nextIdsCalls, "pool empty: a new block");

        // 2 ids left in the pool, 9 needed: the 7 missing ones are reserved at once, more than a block
        generate(9);
        assertEquals(List.of(ID_BLOCK_SIZE, ID_BLOCK_SIZE, 7), nextIdsCalls);
        assertTrue(idPool.isEmpty());

        List<Integer> ids = itemCache.get(PUB).items().stream().map(ItemInfo::id).filter(i -> i > 100).toList();
        assertEquals(15, ids.size());
        assertEquals(15, Set.copyOf(ids).size(), "every id is unique");
    }

    @Test
    void idleSyncedSessionsAreEvictedButPendingOnesAreKept() throws Exception {
        java.time.Instant longAgo = java.time.Instant.now().minus(java.time.Duration.ofHours(3));
        UserInfo u = new UserInfo(1, PUB, 1000, "t", "t", "t");
        UserInfo other = new UserInfo(2, "00000000002", 5, "t", "t", "t");
        users.put(PUB, new CachedSession(u, longAgo.toString(), "h"));
        users.put("00000000002", new CachedSession(other, longAgo.toString(), "h", longAgo.toString(), true));
        itemCache.put(PUB, new ItemList(true, java.util.List.of()));

        CacheSyncService sync = new CacheSyncService(userCache, cache, userRepo, itemRepo, lock, crewStore,
                java.time.Duration.ofMinutes(3), java.time.Duration.ofHours(1));
        assertEquals(1, sync.syncDue(java.time.Instant.now()).await().indefinitely());

        assertNull(users.get("00000000002"), "dirty session is synced first, then idle => evicted");
        assertNull(users.get(PUB));
        assertNull(itemCache.get(PUB));
        assertEquals(5, syncedMoney);
    }

    @Test
    void forcedSyncWritesEveryPendingSessionNowWithoutEvicting() {
        java.time.Instant justSynced = java.time.Instant.now();
        UserInfo u = new UserInfo(1, PUB, 1234, "t", "t", "t");
        UserInfo clean = new UserInfo(2, "00000000002", 5, "t", "t", "t");
        // synced a second ago: the scheduled run would wait for max-age, the forced one does not
        users.put(PUB, new CachedSession(u, justSynced.toString(), "h", justSynced.toString(), true));
        users.put("00000000002", new CachedSession(clean, justSynced.toString(), "h"));
        CacheSyncService sync = new CacheSyncService(userCache, cache, userRepo, itemRepo, lock, crewStore,
                java.time.Duration.ofMinutes(3), java.time.Duration.ofHours(1));
        assertEquals(0, sync.syncDue(java.time.Instant.now()).await().indefinitely());

        CacheSyncService.SyncReport report = sync.syncAll().await().indefinitely();

        assertEquals(new CacheSyncService.SyncReport(1, 0), report);
        assertEquals(1234, syncedMoney);
        assertFalse(users.get(PUB).dirty());
        assertNotNull(users.get("00000000002"), "nothing is evicted");
        assertEquals(java.util.List.of(PUB), locked, "only the pending session is written, under its lock");
        assertEquals(new CacheSyncService.SyncReport(0, 0), sync.syncAll().await().indefinitely());
    }

    @Test
    void forcedSyncCountsTheUsersItCouldNotWrite() {
        String t = java.time.Instant.now().toString();
        users.put(PUB, new CachedSession(new UserInfo(1, PUB, 1000, "t", "t", "t"), t, "h", t, true));
        users.put("00000000002", new CachedSession(new UserInfo(2, "00000000002", 5, "t", "t", "t"), t, "h", t, true));
        failingUserId = 2;
        CacheSyncService sync = new CacheSyncService(userCache, cache, userRepo, itemRepo, lock, crewStore,
                java.time.Duration.ofMinutes(3), java.time.Duration.ofHours(1));

        assertEquals(new CacheSyncService.SyncReport(1, 1), sync.syncAll().await().indefinitely());
        assertFalse(users.get(PUB).dirty());
        assertTrue(users.get("00000000002").dirty(), "left to the next runs");
    }

    @Test
    void sellRunsUnderTheUserLock() throws Exception {
        users.put(PUB, new CachedSession(new UserInfo(1, PUB, 1000, "t", "t", "t"), "old", CachedSession.hashKey(PRIV)));
        call(endpoints.sellItems(), "{\"user\":\"" + PUB + "\",\"private_key\":\"secret\",\"items\":[{\"id\":3}]}");
        assertEquals(java.util.List.of(PUB), locked);
    }

    @Test
    void cachedMoneyIsNotOverwrittenByDatabaseSale() throws Exception {
        users.put(PUB, new CachedSession(new UserInfo(1, PUB, 1000, "t", "t", "t"), "old", CachedSession.hashKey(PRIV)));
        JsonNode gen = generate(1);
        int id = gen.at("/payload/items/0/id").asInt();
        int price = gen.at("/payload/items/0/price").asInt();
        call(endpoints.sellItems(), "{\"user\":\"" + PUB + "\",\"private_key\":\"secret\",\"items\":[{\"id\":" + id + "}]}");
        assertEquals(1000 + price, users.get(PUB).user().money());

        JsonNode r = call(endpoints.sellItems(), "{\"user\":\"" + PUB + "\",\"private_key\":\"secret\",\"items\":[{\"id\":3}]}");
        assertEquals(1000 + price + 50, r.at("/payload/money").asInt());
        assertEquals(1000 + price + 50, users.get(PUB).user().money());
    }

    @Test
    void sellGeneratedItemsStaysInRedis() throws Exception {
        users.put(PUB, new CachedSession(new UserInfo(1, PUB, 1000, "t", "t", "t"), "old", CachedSession.hashKey(PRIV)));
        JsonNode gen = generate(2);
        int id1 = gen.at("/payload/items/0/id").asInt();
        int id2 = gen.at("/payload/items/1/id").asInt();
        int expected = gen.at("/payload/items/0/price").asInt() + gen.at("/payload/items/1/price").asInt();
        int reads = dbReads.get();

        JsonNode r = call(endpoints.sellItems(),
                "{\"user\":\"" + PUB + "\",\"private_key\":\"secret\",\"items\":[{\"id\":" + id1 + "},{\"id\":" + id2 + "}]}");
        assertEquals(200, r.get("status").asInt());
        assertEquals(expected, r.at("/payload/totalPrice").asInt());
        assertEquals(1000 + expected, r.at("/payload/money").asInt());
        assertEquals(1000 + expected, users.get(PUB).user().money());
        assertEquals(0, dbSells.get());
        assertEquals(reads, dbReads.get());
        assertEquals(3, itemCache.get(PUB).items().size());
    }

    @Test
    void sellMixedAddsRedisValueInOneDbCall() throws Exception {
        users.put(PUB, new CachedSession(new UserInfo(1, PUB, 1000, "t", "t", "t"), "old", CachedSession.hashKey(PRIV)));
        JsonNode gen = generate(1);
        int id = gen.at("/payload/items/0/id").asInt();
        int price = gen.at("/payload/items/0/price").asInt();

        JsonNode r = call(endpoints.sellItems(),
                "{\"user\":\"" + PUB + "\",\"private_key\":\"secret\",\"items\":[{\"id\":" + id + "},{\"id\":3}]}");
        assertEquals(200, r.get("status").asInt());
        assertEquals(50 + price, r.at("/payload/totalPrice").asInt());
        assertEquals(1, dbSells.get());
    }

    @Test
    void sellRemovesFromCacheAndCreditsMoney() throws Exception {
        users.put(PUB, new CachedSession(new UserInfo(1, PUB, 1000, "t", "t", "t"), "old", CachedSession.hashKey(PRIV)));
        RequestHandler get = endpoints.getItems();
        call(get, "{\"user\":\"" + PUB + "\"}");

        RequestHandler sell = endpoints.sellItems();
        JsonNode r = call(sell, "{\"user\":\"" + PUB + "\",\"private_key\":\"secret\",\"items\":[{\"id\":1},{\"id\":2},{\"id\":2}]}");
        assertEquals(200, r.get("status").asInt());
        assertEquals(350, r.at("/payload/totalPrice").asInt());
        assertEquals(1350, r.at("/payload/money").asInt());
        assertEquals(1350, users.get(PUB).user().money());
        assertEquals(List.of(3), itemCache.get(PUB).items().stream().map(ItemInfo::id).toList());

        assertEquals(404, call(sell, "{\"user\":\"" + PUB + "\",\"private_key\":\"secret\",\"items\":[{\"id\":1}]}").get("status").asInt());
        assertEquals(401, call(sell, "{\"user\":\"" + PUB + "\",\"private_key\":\"bad\",\"items\":[{\"id\":3}]}").get("status").asInt());
        assertEquals(400, call(sell, "{\"user\":\"" + PUB + "\",\"private_key\":\"secret\",\"items\":[]}").get("status").asInt());
    }

    // ---- forge

    private JsonNode forgeItem(int id) throws Exception {
        return call(forge.forgeItem(), "{\"user\":\"" + PUB + "\",\"private_key\":\"secret\",\"item\":" + id + "}");
    }

    private void loggedInWith(int money) {
        String justNow = java.time.Instant.now().toString();
        users.put(PUB, new CachedSession(new UserInfo(1, PUB, money, "t", "t", "t"), justNow, CachedSession.hashKey(PRIV)));
    }

    private CacheSyncService sync() {
        return new CacheSyncService(userCache, cache, userRepo, itemRepo, lock, crewStore,
                java.time.Duration.ofMinutes(3), java.time.Duration.ofHours(1));
    }

    @Test
    void theForgeCostsAreServedWithoutCredentials() throws Exception {
        JsonNode r = call(forge.getForgeCosts(), "{}");
        assertEquals(200, r.get("status").asInt());
        assertEquals(List.of("common", "uncommon", "rare", "epic", "legendary"),
                iterable(r.at("/payload/costs").fieldNames()));
        assertEquals(1000, r.at("/payload/costs/common").asInt());
        assertEquals(20000, r.at("/payload/costs/legendary").asInt());
        List<Integer> sprites = new ArrayList<>();
        r.at("/payload/sprites").forEach(s -> sprites.add(s.asInt()));
        assertEquals(Equipment.forgeableSprites(), sprites, "and the sprites the forge accepts");
    }

    @Test
    void theForgeRefusesAnItemThatLooksLikeNoEquipmentAndTakesNothing() throws Exception {
        loggedInWith(12000);
        // a potion
        dbItems.add(new ItemInfo(4, "curiosité fade", "d", 60, 10, "common", "t", "t"));

        JsonNode r = forgeItem(4);

        assertEquals(422, r.get("status").asInt());
        assertEquals(12000, users.get(PUB).user().money());
        assertTrue(itemCache.get(PUB).modifiedIds().isEmpty());
    }

    private static List<String> iterable(Iterator<String> names) {
        List<String> list = new ArrayList<>();
        names.forEachRemaining(list::add);
        return list;
    }

    @Test
    void theForgeMakesAnItemAnEquipmentOfItsRarityForItsCost() throws Exception {
        loggedInWith(12000);

        JsonNode r = forgeItem(2);

        assertEquals(200, r.get("status").asInt());
        assertEquals(5000, r.at("/payload/cost").asInt(), "the cost of a rare item");
        assertEquals(7000, r.at("/payload/money").asInt());
        assertEquals(7000, users.get(PUB).user().money());
        assertTrue(users.get(PUB).dirty());
        JsonNode item = r.at("/payload/item");
        assertEquals(2, item.get("id").asInt(), "it keeps its id");
        assertEquals("rare", item.get("rarity").asText(), "and its rarity");
        assertEquals(250, item.get("price").asInt(), "and its price");
        assertEquals("d", item.get("description").asText(), "and its description");
        assertNotEquals("b", item.get("name").asText(), "it is named after its kind");
        assertEquals(2, item.get("graphics").asInt(), "it keeps its sprite");
        int slot = item.at("/stats/slot").asInt();
        assertEquals(Equipment.Slot.RING.number(), slot, "sprite 2 is a ring");
        int main = 0;
        for (String stat : List.of("for", "con", "agi", "luk")) {
            main = Math.max(main, item.at("/stats/" + stat).asInt());
        }
        assertTrue(main >= 8 && main <= 18, "the stat of a rare equipment: " + item.get("stats"));
        assertEquals(List.of(PUB), locked, "under the lock of the user");

        ItemList cached = itemCache.get(PUB);
        assertEquals(Set.of(2), cached.modifiedIds());
        assertTrue(cached.items().stream().filter(i -> i.id() == 2).findFirst().orElseThrow().equipable());
        assertNull(dbItems.get(1).stats(), "the database is only written by the synchronization");
    }

    /** Ingredients kept in a field: ring items of rarity rare ask 3 ingot_4. */
    private org.bogomips.treasureInc.engine.material.Materials owned = org.bogomips.treasureInc.engine.material.Materials.NONE;

    private final ItemService.Ingredients ingredients = new ItemService.Ingredients() {
        public Map<String, Integer> recipe(ItemInfo item) { return Map.of("ingot_4", 3); }
        public io.smallrye.mutiny.Uni<Map<String, Integer>> missing(UserInfo user, Map<String, Integer> recipe) {
            return io.smallrye.mutiny.Uni.createFrom().item(owned.missing(recipe));
        }
        public io.smallrye.mutiny.Uni<Void> take(UserInfo user, Map<String, Integer> recipe) {
            owned = owned.minus(recipe);
            return io.smallrye.mutiny.Uni.createFrom().voidItem();
        }
    };

    @Test
    void theForgeAlsoAsksForTheMaterialsOfTheRecipeBeforeAnyGold() throws Exception {
        loggedInWith(12000);
        owned = new org.bogomips.treasureInc.engine.material.Materials(Map.of("ingot_4", 2));
        var result = service.forge(PUB, PRIV, 2, forgeCosts, ingredients).await().indefinitely();

        assertEquals(ItemService.ForgeResult.Status.MISSING_MATERIALS, result.status());
        assertEquals(Map.of("ingot_4", 1), result.materials(), "one ingot is missing");
        assertEquals(12000, users.get(PUB).user().money(), "no gold was taken");
        assertTrue(itemCache.get(PUB) == null || itemCache.get(PUB).modifiedIds().isEmpty());

        owned = new org.bogomips.treasureInc.engine.material.Materials(Map.of("ingot_4", 5));
        var done = service.forge(PUB, PRIV, 2, forgeCosts, ingredients).await().indefinitely();
        assertEquals(ItemService.ForgeResult.Status.OK, done.status());
        assertEquals(2, owned.of("ingot_4"), "the ingots are taken with the gold");
        assertEquals(7000, users.get(PUB).user().money());
    }

    /** What the quests and the journals are told by a service of its own. */
    private final List<Map<org.bogomips.treasureInc.engine.quest.QuestCatalog.Metric, Integer>> counted = new ArrayList<>();
    private final ItemService counting = new ItemService(itemRepo, cache, userService, lock, crewStore, GRAPHICS_COUNT,
            ID_BLOCK_SIZE, 0, (publicKey, amounts) -> {
        counted.add(amounts);
        return io.smallrye.mutiny.Uni.createFrom().voidItem();
    });

    @Test
    void onlyAForgingThatSucceedsCounts() throws Exception {
        loggedInWith(6000);
        assertEquals(ItemService.ForgeResult.Status.MISSING_MATERIALS,
                counting.forge(PUB, PRIV, 2, forgeCosts, ingredients).await().indefinitely().status());
        assertTrue(counted.isEmpty());
        assertEquals(ItemService.ForgeResult.Status.OK,
                counting.forge(PUB, PRIV, 2, forgeCosts).await().indefinitely().status());
        counting.forge(PUB, PRIV, 2, forgeCosts).await().indefinitely();
        assertEquals(List.of(Map.of(org.bogomips.treasureInc.engine.quest.QuestCatalog.Metric.FORGES, 1)), counted,
                "an item already forged counts for nothing");
    }

    @Test
    void aSaleWithoutASessionOpensOneForTheJournals() {
        assertNull(users.get(PUB));
        assertEquals(ItemService.SellResult.Status.OK,
                counting.sell(PUB, PRIV, List.of(1)).await().indefinitely().status());
        assertNotNull(users.get(PUB), "the journals need the player");
        assertEquals(1, counted.size());
    }

    @Test
    void theForgedItemIsEquipableAndShownWithItsStats() throws Exception {
        loggedInWith(12000);
        forgeItem(1);

        JsonNode list = call(endpoints.getPrivateItems(), "{\"user\":\"" + PUB + "\",\"private_key\":\"secret\"}");
        JsonNode forged = list.at("/payload/items/0");
        assertEquals(1, forged.get("id").asInt());
        assertTrue(forged.get("stats").isObject());
    }

    @Test
    void theSynchronizationWritesAForgedDatabaseItemOverItsRow() throws Exception {
        loggedInWith(12000);
        ItemInfo forged = mapper.treeToValue(forgeItem(3).at("/payload/item"), ItemInfo.class);

        assertEquals(1, sync().syncDue(java.time.Instant.now().plusSeconds(181)).await().indefinitely());

        assertEquals(12000 - 1000, syncedMoney);
        ItemInfo row = dbItems.stream().filter(i -> i.id() == 3).findFirst().orElseThrow();
        assertEquals(forged.name(), row.name());
        assertEquals(forged.adjective(), row.adjective());
        assertEquals(forged.graphics(), row.graphics());
        assertEquals(forged.stats(), row.stats());
        assertEquals(3, dbItems.size(), "updated, not inserted");
        assertTrue(itemCache.get(PUB).modifiedIds().isEmpty());
        assertFalse(users.get(PUB).dirty());

        // nothing left to write
        dbUpdates.clear();
        users.put(PUB, users.get(PUB).markDirty());
        sync().syncDue(java.time.Instant.now().plusSeconds(400)).await().indefinitely();
        assertTrue(dbUpdates.isEmpty());
    }

    @Test
    void aForgedItemStillPendingIsInsertedWithItsStats() throws Exception {
        loggedInWith(12000);
        // the sprites are random: the first generated item the forge accepts
        int forgedId = -1;
        for (JsonNode generated : generate(50).at("/payload/items")) {
            if (Equipment.forgeable(generated.get("graphics").asInt())) {
                forgedId = generated.get("id").asInt();
                break;
            }
        }
        assertTrue(forgedId >= 0, "no forgeable item among 50");
        int id = forgedId;
        JsonNode r = forgeItem(id);
        assertEquals(200, r.get("status").asInt());

        assertEquals(1, sync().syncDue(java.time.Instant.now().plusSeconds(181)).await().indefinitely());

        ItemInfo row = dbItems.stream().filter(i -> i.id() == id).findFirst().orElseThrow();
        assertNotNull(row.stats());
        assertEquals(r.at("/payload/item/stats/slot").asInt(), Equipment.slot(row.stats()));
        assertTrue(itemCache.get(PUB).pendingIds().isEmpty());
        assertTrue(itemCache.get(PUB).modifiedIds().isEmpty());
    }

    @Test
    void anItemGeneratedAfterAForgeKeepsTheForgeToWrite() throws Exception {
        loggedInWith(12000);
        forgeItem(1);
        generate(2);
        assertEquals(Set.of(1), itemCache.get(PUB).modifiedIds());
    }

    @Test
    void aForgedItemSoldBeforeTheSynchronizationIsNotWritten() throws Exception {
        loggedInWith(12000);
        forgeItem(1);
        call(endpoints.sellItems(), "{\"user\":\"" + PUB + "\",\"private_key\":\"secret\",\"items\":[{\"id\":1}]}");
        assertTrue(itemCache.get(PUB).modifiedIds().isEmpty());

        sync().syncDue(java.time.Instant.now().plusSeconds(181)).await().indefinitely();
        assertTrue(dbUpdates.isEmpty());
        assertTrue(dbItems.stream().noneMatch(i -> i.id() == 1));
    }

    @Test
    void theForgeRefusesWithoutEnoughGoldAndTakesNothing() throws Exception {
        loggedInWith(4999);

        JsonNode r = forgeItem(2);

        assertEquals(402, r.get("status").asInt());
        assertEquals(4999, r.at("/payload/money").asInt());
        assertEquals(5000, r.at("/payload/cost").asInt());
        assertEquals(4999, users.get(PUB).user().money());
        assertTrue(itemCache.get(PUB).modifiedIds().isEmpty());
        assertTrue(itemCache.get(PUB).items().stream().noneMatch(ItemInfo::equipable));
    }

    @Test
    void theForgeRefusesAnItemAlreadyEquipable() throws Exception {
        loggedInWith(12000);
        assertEquals(200, forgeItem(1).get("status").asInt());

        JsonNode again = forgeItem(1);

        assertEquals(409, again.get("status").asInt());
        assertEquals(11000, users.get(PUB).user().money(), "paid once");
    }

    @Test
    void theForgeRefusesAnItemWhoseIconShowsNoEquipmentAndTakesNothing() throws Exception {
        loggedInWith(12000);
        // the item 2 becomes a potion
        dbItems.replaceAll(i -> i.id() != 2 ? i
                : new ItemInfo(2, "potion fade", "d", 59, 250, "rare", "t", "t"));

        JsonNode r = forgeItem(2);

        assertEquals(422, r.get("status").asInt());
        assertEquals("Item cannot be forged", r.get("message").asText());
        assertEquals(12000, users.get(PUB).user().money(), "nothing paid");
        assertFalse(users.get(PUB).dirty());
        ItemList cached = itemCache.get(PUB);
        assertTrue(cached == null || cached.modifiedIds().isEmpty());
    }

    @Test
    void theForgeKeepsTheIconOfTheItem() throws Exception {
        loggedInWith(12000);
        JsonNode item = forgeItem(2).at("/payload/item");
        assertEquals(2, item.get("graphics").asInt(), "a ring stays a ring");
        assertEquals(Equipment.Slot.RING.number(), item.at("/stats/slot").asInt());
    }

    @Test
    void theForgeRefusesABadKeyAnUnknownItemAndABadRequest() throws Exception {
        loggedInWith(12000);
        RequestHandler h = forge.forgeItem();
        assertEquals(401, call(h, "{\"user\":\"" + PUB + "\",\"private_key\":\"bad\",\"item\":1}").get("status").asInt());
        // not an item of the user
        assertEquals(404, forgeItem(999).get("status").asInt());
        assertEquals(400, call(h, "{\"user\":\"" + PUB + "\",\"private_key\":\"secret\"}").get("status").asInt());
        assertEquals(400, call(h, "{\"user\":\"" + PUB + "\",\"private_key\":\"secret\",\"item\":\"1\"}").get("status").asInt());
        assertEquals(12000, users.get(PUB).user().money());
    }
}
