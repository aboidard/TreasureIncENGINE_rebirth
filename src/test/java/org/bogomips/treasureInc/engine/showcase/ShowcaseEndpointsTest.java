package org.bogomips.treasureInc.engine.showcase;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.smallrye.mutiny.Multi;
import io.smallrye.mutiny.Uni;
import org.bogomips.treasureInc.engine.character.CharacterService;
import org.bogomips.treasureInc.engine.character.CrewStore;
import org.bogomips.treasureInc.engine.character.InMemoryCrews;
import org.bogomips.treasureInc.engine.item.ItemInfo;
import org.bogomips.treasureInc.engine.item.ItemService;
import org.bogomips.treasureInc.engine.item.ItemService.ItemList;
import org.bogomips.treasureInc.engine.item.ItemService.SellResult;
import org.bogomips.treasureInc.engine.item.TreasureMaps;
import org.bogomips.treasureInc.engine.item.XpPotion;
import org.bogomips.treasureInc.engine.messaging.RequestHandler;
import org.bogomips.treasureInc.engine.quest.QuestTracker;
import org.bogomips.treasureInc.engine.sync.CacheSyncService;
import org.bogomips.treasureInc.engine.user.UserInfo;
import org.bogomips.treasureInc.engine.user.UserService;
import org.bogomips.treasureInc.engine.user.UserService.CachedSession;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

class ShowcaseEndpointsTest {

    private static final String PUB = "12345678900";
    private static final String PRIV = "secret";
    private static final int USER_ID = 1;

    private static final int SWORD = 10;
    private static final int GEM = 13;
    private static final int RING = 14;
    private static final int MAP = 15;
    private static final int POTION = 16;
    /** An item generated in Redis, that the database does not have yet. */
    private static final int NEW_GEM = 20;
    /** An item of another player. */
    private static final int FOREIGN = 99;

    private final ObjectMapper mapper = new ObjectMapper();
    private final Map<String, CachedSession> sessions = new HashMap<>();
    private final Map<String, ItemList> itemLists = new HashMap<>();
    private final Map<Integer, ItemInfo> dbItems = new TreeMap<>();
    private final Map<Integer, Map<Integer, Integer>> dbShowcases = new HashMap<>();
    private final Map<String, ShowcaseStore.Entry> cached = new HashMap<>();

    private static ItemInfo gem(int id) {
        return new ItemInfo(id, "noun.bijou", "d", 60, 50, "common", "t", "t");
    }

    private final UserService.Repository userRepo = new UserService.Repository() {
        public Uni<UserInfo> login(String pub, String priv) {
            return authenticate(pub, priv);
        }

        public Uni<UserInfo> authenticate(String pub, String priv) {
            return Uni.createFrom().item(PUB.equals(pub) && PRIV.equals(priv)
                    ? new UserInfo(USER_ID, pub, 100000, "t", "t", "t") : null);
        }

        public Uni<Boolean> exists(String pub) {
            return Uni.createFrom().item(false);
        }

        public Uni<Void> updateBalance(int id, int money, int gems) {
            return Uni.createFrom().voidItem();
        }

        public Uni<UserInfo> create(String pub, String priv, int money) {
            throw new UnsupportedOperationException();
        }
    };

    private final UserService.Cache userCache = new UserService.Cache() {
        public Uni<CachedSession> get(String k) {
            return Uni.createFrom().item(sessions.get(k));
        }

        public Uni<Void> evict(String k) {
            sessions.remove(k);
            return Uni.createFrom().voidItem();
        }

        public Multi<CachedSession> scan() {
            return Multi.createFrom().iterable(List.copyOf(sessions.values()));
        }

        public Uni<Void> put(String k, CachedSession s) {
            sessions.put(k, s);
            return Uni.createFrom().voidItem();
        }
    };

    private final UserService.Lock lock = new UserService.Lock() {
        public <T> Uni<T> withLock(String publicKey, Supplier<Uni<T>> action) {
            return Uni.createFrom().deferred(action::get);
        }
    };

    private final ItemService.Repository itemRepo = new ItemService.Repository() {
        public Uni<ItemList> findByPublicKey(String publicKey) {
            return Uni.createFrom().item(PUB.equals(publicKey) ? new ItemList(true, List.copyOf(dbItems.values()))
                    : ItemList.unknownUser());
        }

        public Uni<SellResult> sell(String publicKey, String privateKey, List<Integer> ids, int extraMoney) {
            ids.forEach(dbItems::remove);
            return Uni.createFrom().item(new SellResult(SellResult.Status.OK, 50, 1050, ids));
        }

        public Uni<List<Integer>> nextIds(int count) {
            throw new UnsupportedOperationException();
        }

        public Uni<Void> insertAll(int userId, List<ItemInfo> items) {
            items.forEach(i -> dbItems.put(i.id(), i));
            return Uni.createFrom().voidItem();
        }

        public Uni<Void> updateAll(int userId, List<ItemInfo> items) {
            return insertAll(userId, items);
        }

        public Uni<Void> deleteByIds(int userId, List<Integer> ids) {
            ids.forEach(dbItems::remove);
            return Uni.createFrom().voidItem();
        }
    };

    private final ItemService.Cache itemCache = new ItemService.Cache() {
        public Uni<ItemList> get(String publicKey) {
            return Uni.createFrom().item(itemLists.get(publicKey));
        }

        public Uni<Void> put(String publicKey, ItemList list) {
            itemLists.put(publicKey, list);
            return Uni.createFrom().voidItem();
        }

        public Uni<Void> persist(String publicKey, ItemList list) {
            return put(publicKey, list);
        }

        public Uni<List<Integer>> takeIds(int count) {
            return Uni.createFrom().item(List.of());
        }

        public Uni<Void> addIds(List<Integer> ids) {
            return Uni.createFrom().voidItem();
        }

        public Uni<Void> removeIds(String publicKey, Collection<Integer> ids) {
            itemLists.computeIfPresent(publicKey, (k, list) -> list.without(ids));
            return Uni.createFrom().voidItem();
        }

        public Uni<Void> evict(String publicKey) {
            itemLists.remove(publicKey);
            return Uni.createFrom().voidItem();
        }
    };

    private final ShowcaseStore store = new ShowcaseStore(new ShowcaseStore.Repository() {
        public Uni<Map<Integer, Integer>> load(String publicKey) {
            return Uni.createFrom().item(PUB.equals(publicKey) ? dbShowcases.getOrDefault(USER_ID, Map.of()) : Map.of());
        }

        public Uni<Void> save(int userId, Map<Integer, Integer> places) {
            // through the JSON of the column, as the database keeps it
            dbShowcases.put(userId, PanacheShowcaseRepository.places(PanacheShowcaseRepository.json(places)));
            return Uni.createFrom().voidItem();
        }
    }, new ShowcaseStore.Cache() {
        public Uni<ShowcaseStore.Entry> get(String publicKey) {
            return Uni.createFrom().item(cached.get(publicKey));
        }

        public Uni<Void> put(String publicKey, ShowcaseStore.Entry entry) {
            cached.put(publicKey, entry);
            return Uni.createFrom().voidItem();
        }

        public Uni<Void> persist(String publicKey, ShowcaseStore.Entry entry) {
            return put(publicKey, entry);
        }

        public Uni<Void> evict(String publicKey) {
            cached.remove(publicKey);
            return Uni.createFrom().voidItem();
        }
    });

    private final InMemoryCrews crews = new InMemoryCrews(PUB, USER_ID);
    private final CrewStore crewStore = crews.store();
    private final UserService users = new UserService(userRepo, userCache, lock, 10000);
    private final ItemService items = new ItemService(itemRepo, itemCache, users, lock, crewStore, 181, 4, 0,
            QuestTracker.NONE, store);
    private final CharacterService characters = new CharacterService(crewStore, items, users, lock,
            publicKey -> Uni.createFrom().item(Map.of()));
    private final ShowcaseEndpoints endpoints = new ShowcaseEndpoints(new ShowcaseService(store, items, users, lock));
    private final CacheSyncService sync = new CacheSyncService(userCache, itemCache, userRepo, itemRepo, lock, crewStore,
            Duration.ZERO, Duration.ofHours(1));

    @BeforeEach
    void setUp() throws Exception {
        Field showcases = CacheSyncService.class.getDeclaredField("showcases");
        showcases.setAccessible(true);
        showcases.set(sync, store);
        List.of(new ItemInfo(SWORD, "épée terne", "d", 91, 100, "common", "t", "t", Map.of("slot", 3, "for", 4)),
                gem(GEM), new ItemInfo(RING, "noun.bijou", "d", 2, 50, "common", "t", "t"),
                TreasureMaps.of("rare", "t").withId(MAP), XpPotion.of("t").withId(POTION))
                .forEach(i -> dbItems.put(i.id(), i));
    }

    private JsonNode call(RequestHandler handler, String privateKey, String fields) throws Exception {
        JsonNode params = mapper.readTree("{\"user\":\"" + PUB + "\",\"private_key\":\"" + privateKey + "\"" + fields + "}");
        return mapper.valueToTree(handler.handle(params).await().indefinitely());
    }

    private JsonNode show() throws Exception {
        return call(endpoints.getShowcase(), PRIV, "");
    }

    private JsonNode expose(int place, int item) throws Exception {
        return call(endpoints.exposeItem(), PRIV, ",\"place\":" + place + ",\"item\":" + item);
    }

    private JsonNode remove(int place) throws Exception {
        return call(endpoints.removeExposedItem(), PRIV, ",\"place\":" + place);
    }

    private Set<Integer> inventory() {
        return items.page(PUB, 1, 100).await().indefinitely().items().stream().map(ItemInfo::id)
                .collect(Collectors.toSet());
    }

    private void runSync() {
        sync.syncAll().await().indefinitely();
    }

    /** Redis forgets everything, as after a long time without playing. */
    private void restart() {
        itemLists.clear();
        cached.clear();
        sessions.clear();
        crews.cache.clear();
    }

    private static Map<Integer, Integer> ids(JsonNode reply) {
        assertEquals(200, reply.path("status").asInt(), reply.toString());
        Map<Integer, Integer> ids = new TreeMap<>();
        reply.path("payload").path("items").fields()
                .forEachRemaining(e -> ids.put(Integer.valueOf(e.getKey()), e.getValue().path("id").asInt()));
        return ids;
    }

    @Test
    void aNewPlayerShowsNothing() throws Exception {
        JsonNode reply = show();
        assertEquals(Map.of(), ids(reply));
        assertEquals(10, reply.path("payload").path("places").asInt());
    }

    @Test
    void aShownItemLeavesTheInventoryAndComesBack() throws Exception {
        assertEquals(Map.of(3, GEM), ids(expose(3, GEM)));
        assertEquals(Set.of(SWORD, RING, MAP, POTION), inventory());
        assertEquals(Map.of(3, GEM), ids(show()));

        assertEquals(Map.of(), ids(remove(3)));
        assertEquals(Set.of(SWORD, GEM, RING, MAP, POTION), inventory());
    }

    @Test
    void replacingAnItemGivesTheOldOneBack() throws Exception {
        expose(1, GEM);
        assertEquals(Map.of(1, SWORD), ids(expose(1, SWORD)));
        assertTrue(inventory().contains(GEM));
        assertFalse(inventory().contains(SWORD));
    }

    @Test
    void anItemIsNeverInTwoPlaces() throws Exception {
        expose(1, GEM);
        assertEquals(404, expose(2, GEM).path("status").asInt());
        assertEquals(Map.of(1, GEM), ids(show()));
        // asked twice (an answer lost on the way): nothing changes
        assertEquals(Map.of(1, GEM), ids(expose(1, GEM)));
    }

    @Test
    void anAbsentOrForeignItemIsRefused() throws Exception {
        assertEquals(404, expose(1, 12345).path("status").asInt());
        assertEquals(404, expose(1, FOREIGN).path("status").asInt());
        assertEquals(Map.of(), ids(show()));
    }

    @Test
    void whatIsUsedUpIsNotShown() throws Exception {
        assertEquals(422, expose(1, MAP).path("status").asInt());
        assertEquals(422, expose(1, POTION).path("status").asInt());
        assertTrue(inventory().containsAll(Set.of(MAP, POTION)));
    }

    @Test
    void badRequestsAndBadKeysAreRefused() throws Exception {
        assertEquals(400, expose(0, GEM).path("status").asInt());
        assertEquals(400, expose(11, GEM).path("status").asInt());
        assertEquals(400, remove(11).path("status").asInt());
        assertEquals(400, call(endpoints.exposeItem(), PRIV, ",\"place\":1").path("status").asInt());
        assertEquals(401, call(endpoints.getShowcase(), "wrong", "").path("status").asInt());
        assertEquals(401, call(endpoints.exposeItem(), "wrong", ",\"place\":1,\"item\":" + GEM).path("status").asInt());
        assertEquals(401, call(endpoints.removeExposedItem(), "wrong", ",\"place\":1").path("status").asInt());
    }

    @Test
    void aShownItemIsNeitherSoldForgedNorTaken() throws Exception {
        expose(1, GEM);
        expose(2, RING);
        assertEquals(SellResult.Status.NOT_FOUND, items.sell(PUB, PRIV, List.of(GEM)).await().indefinitely().status());
        assertEquals(SellResult.Status.NOT_FOUND,
                items.sell(PUB, PRIV, List.of(SWORD, GEM)).await().indefinitely().status(), "nothing is sold at all");
        assertEquals(ItemService.ForgeResult.Status.NOT_FOUND,
                items.forge(PUB, PRIV, RING, null).await().indefinitely().status());
        assertNull(items.takeLocked(PUB, USER_ID, GEM).await().indefinitely());
        assertEquals(Map.of(1, GEM, 2, RING), ids(show()));
        assertTrue(dbItems.keySet().containsAll(Set.of(SWORD, GEM, RING)));

        remove(1);
        assertEquals(SellResult.Status.OK, items.sell(PUB, PRIV, List.of(GEM)).await().indefinitely().status());
    }

    @Test
    void anItemIsEitherShownOrEquipped() throws Exception {
        expose(1, SWORD);
        assertEquals(CharacterService.Status.NOT_FOUND,
                characters.equip(PUB, PRIV, 1, 3, SWORD).await().indefinitely().status());
        remove(1);
        assertEquals(CharacterService.Status.OK, characters.equip(PUB, PRIV, 1, 3, SWORD).await().indefinitely().status());
        assertEquals(404, expose(1, SWORD).path("status").asInt());
        assertEquals(Map.of(), ids(show()));
    }

    @Test
    void theShowcaseIsWrittenByTheSynchronizationAndReadBack() throws Exception {
        expose(4, GEM);
        assertTrue(sessions.get(PUB).dirty());
        assertTrue(dbShowcases.isEmpty());
        runSync();
        assertEquals(Map.of(4, GEM), dbShowcases.get(USER_ID));
        assertFalse(cached.get(PUB).dirty());

        // between showing and taking back
        restart();
        assertEquals(Map.of(4, GEM), ids(show()));
        assertFalse(inventory().contains(GEM));
        remove(4);
        runSync();
        restart();
        assertEquals(Map.of(), ids(show()));
        assertTrue(inventory().contains(GEM));
        assertEquals(5, dbItems.size(), "nothing lost, nothing copied");
    }

    @Test
    void anItemThatIsNotInTheDatabaseYetCanBeShown() throws Exception {
        itemLists.put(PUB, new ItemList(true, List.of(gem(GEM), gem(NEW_GEM)), Set.of(NEW_GEM)));
        expose(1, NEW_GEM);
        assertFalse(dbItems.containsKey(NEW_GEM));
        runSync();
        assertTrue(dbItems.containsKey(NEW_GEM));
        restart();
        assertEquals(Map.of(1, NEW_GEM), ids(show()));
        assertFalse(inventory().contains(NEW_GEM));
    }

    @Test
    void aPlaceWhoseItemIsGoneIsEmptyAndCanBeFilled() throws Exception {
        // sold by an older engine, which does not know the showcase
        dbShowcases.put(USER_ID, Map.of(1, 777, 2, GEM));
        assertEquals(Map.of(2, GEM), ids(show()));
        assertEquals(Map.of(1, SWORD, 2, GEM), ids(expose(1, SWORD)));
    }

    @Test
    void anIdleSessionIsEvictedWithItsShowcase() throws Exception {
        expose(1, GEM);
        sync.syncDue(Instant.now().plus(Duration.ofHours(2))).await().indefinitely();
        assertTrue(cached.isEmpty());
        assertEquals(Map.of(1, GEM), ids(show()));
    }
}
