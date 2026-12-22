package org.bogomips.treasureInc.engine.mine;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.smallrye.mutiny.Multi;
import io.smallrye.mutiny.Uni;
import org.bogomips.treasureInc.engine.character.CharacterService;
import org.bogomips.treasureInc.engine.character.CharacterService.Busy;
import org.bogomips.treasureInc.engine.character.CrewStore;
import org.bogomips.treasureInc.engine.character.InMemoryCrews;
import org.bogomips.treasureInc.engine.item.ItemInfo;
import org.bogomips.treasureInc.engine.item.ItemService;
import org.bogomips.treasureInc.engine.item.ItemService.ItemList;
import org.bogomips.treasureInc.engine.item.ItemService.SellResult;
import org.bogomips.treasureInc.engine.material.MaterialStore;
import org.bogomips.treasureInc.engine.material.Materials;
import org.bogomips.treasureInc.engine.messaging.RequestHandler;
import org.bogomips.treasureInc.engine.user.UserInfo;
import org.bogomips.treasureInc.engine.user.UserService;
import org.bogomips.treasureInc.engine.user.UserService.CachedSession;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

class MineEndpointsTest {

    private static final String PUB = "12345678900";
    private static final String AUTH = "\"user\":\"" + PUB + "\",\"private_key\":\"secret\"";
    private static final List<Integer> ONLY_COMMON = List.of(1000, 0, 0, 0, 0);

    private final ObjectMapper mapper = new ObjectMapper();
    private final Map<String, CachedSession> sessions = new HashMap<>();
    private final Map<String, ItemList> itemLists = new HashMap<>();
    private final Map<String, MineGame> games = new HashMap<>();
    private final Map<String, MaterialStore.Entry> cached = new HashMap<>();
    private final Map<Integer, Materials> saved = new HashMap<>();
    private final Map<Integer, Busy> busy = new HashMap<>();
    private int money = 100_000;
    private int sequence = 100;
    private Instant now = Instant.parse("2026-12-22T12:00:00Z");

    private final Clock clock = new Clock() {
        public ZoneId getZone() { return ZoneOffset.UTC; }
        public Clock withZone(ZoneId zone) { throw new UnsupportedOperationException(); }
        public Instant instant() { return now; }
    };

    private final UserService.Lock lock = new UserService.Lock() {
        public <T> Uni<T> withLock(String publicKey, Supplier<Uni<T>> action) {
            return Uni.createFrom().deferred(action::get);
        }
    };

    private final UserService users = new UserService(new UserService.Repository() {
        public Uni<UserInfo> login(String pub, String priv) { return authenticate(pub, priv); }
        public Uni<UserInfo> authenticate(String pub, String priv) {
            return Uni.createFrom().item(PUB.equals(pub) && "secret".equals(priv)
                    ? new UserInfo(1, pub, money, "t", "t", "t") : null);
        }
        public Uni<Boolean> exists(String pub) { return Uni.createFrom().item(false); }
        public Uni<UserInfo> create(String pub, String priv, int m) { throw new UnsupportedOperationException(); }
        public Uni<Void> updateBalance(int id, int m, int gems) { return Uni.createFrom().voidItem(); }
    }, new UserService.Cache() {
        public Uni<CachedSession> get(String k) { return Uni.createFrom().item(sessions.get(k)); }
        public Uni<Void> put(String k, CachedSession s) { sessions.put(k, s); return Uni.createFrom().voidItem(); }
        public Multi<CachedSession> scan() { return Multi.createFrom().iterable(List.copyOf(sessions.values())); }
        public Uni<Void> evict(String k) { sessions.remove(k); return Uni.createFrom().voidItem(); }
    }, lock, 10000);

    private final CrewStore crews = new InMemoryCrews(PUB, 1).store();
    private final CharacterService.Activity activity = publicKey -> Uni.createFrom().item(Map.copyOf(busy));

    private final ItemService items = new ItemService(new ItemService.Repository() {
        public Uni<ItemList> findByPublicKey(String pk) { return Uni.createFrom().item(new ItemList(true, List.of())); }
        public Uni<SellResult> sell(String a, String b, List<Integer> c, int d) { throw new UnsupportedOperationException(); }
        public Uni<List<Integer>> nextIds(int count) {
            List<Integer> ids = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                ids.add(++sequence);
            }
            return Uni.createFrom().item(ids);
        }
        public Uni<Void> insertAll(int u, List<ItemInfo> i) { return Uni.createFrom().voidItem(); }
        public Uni<Void> updateAll(int u, List<ItemInfo> i) { return Uni.createFrom().voidItem(); }
        public Uni<Void> deleteByIds(int u, List<Integer> i) { return Uni.createFrom().voidItem(); }
    }, new ItemService.Cache() {
        public Uni<ItemList> get(String pk) { return Uni.createFrom().item(itemLists.get(pk)); }
        public Uni<Void> put(String pk, ItemList l) { itemLists.put(pk, l); return Uni.createFrom().voidItem(); }
        public Uni<Void> persist(String pk, ItemList l) { return put(pk, l); }
        public Uni<List<Integer>> takeIds(int count) { return Uni.createFrom().item(List.of()); }
        public Uni<Void> addIds(List<Integer> ids) { return Uni.createFrom().voidItem(); }
        public Uni<Void> removeIds(String pk, Collection<Integer> ids) { return Uni.createFrom().voidItem(); }
        public Uni<Void> evict(String pk) { itemLists.remove(pk); return Uni.createFrom().voidItem(); }
    }, users, lock, crews, 325, 1, 0);

    private final MaterialStore materials = new MaterialStore(new MaterialStore.Repository() {
        public Uni<Materials> load(int userId) {
            return Uni.createFrom().item(saved.getOrDefault(userId, Materials.NONE));
        }
        public Uni<Void> save(int userId, Materials m) { saved.put(userId, m); return Uni.createFrom().voidItem(); }
    }, new MaterialStore.Cache() {
        public Uni<MaterialStore.Entry> get(String pk) { return Uni.createFrom().item(cached.get(pk)); }
        public Uni<Void> put(String pk, MaterialStore.Entry e) { cached.put(pk, e); return Uni.createFrom().voidItem(); }
        public Uni<Void> persist(String pk, MaterialStore.Entry e) { return put(pk, e); }
        public Uni<Void> evict(String pk) { cached.remove(pk); return Uni.createFrom().voidItem(); }
    }, users, lock);

    private final MineService.Store store = new MineService.Store() {
        public Uni<MineGame> get(String pk) { return Uni.createFrom().item(games.get(pk)); }
        public Uni<Void> put(String pk, MineGame game) {
            // as in Redis: what is kept is JSON
            games.put(pk, mapper.convertValue(mapper.valueToTree(game), MineGame.class));
            return Uni.createFrom().voidItem();
        }
    };

    private final MineService service = new MineService(store, users, items, materials,
            new CharacterService(crews, items, users, lock, activity), activity, lock, config(), ONLY_COMMON, clock);
    private final MineEndpoints endpoints = new MineEndpoints(service);

    // ---- the values of application.yml

    private static MineConfig.Boat boat(String name, Integer maxLoad, int rate) {
        return new MineConfig.Boat() {
            public String name() { return name; }
            public Optional<Integer> maxLoad() { return Optional.ofNullable(maxLoad); }
            public int rate() { return rate; }
        };
    }

    private static MineConfig.Bill bill(List<MineConfig.Boat> boats) {
        return new MineConfig.Bill() {
            public Map<String, Integer> items() {
                return Map.of("common", 300, "uncommon", 600, "rare", 1200, "epic", 2400, "legendary", 4800);
            }
            public int material() { return 5; }
            public int itemLoad() { return 10; }
            public List<MineConfig.Boat> boats() { return boats; }
        };
    }

    private static MineConfig config() {
        return new MineConfig() {
            public String location() { return "mordak"; }
            public Duration ttl() { return Duration.ofHours(24); }
            public Bill bill() {
                return MineEndpointsTest.bill(List.of(boat("rowboat", 50, 100), boat("sloop", 120, 130),
                        boat("brig", 250, 170), boat("galleon", null, 220)));
            }
            public Limits limits() {
                return new Limits() {
                    public int marginSeconds() { return 10; }
                    public int materialsPerSecond() { return 10; }
                    public int materialsMargin() { return 100; }
                    public int encounterSeconds() { return 3; }
                    public int encountersMargin() { return 2; }
                };
            }
        };
    }

    private static ItemInfo item(String rarity) {
        return new ItemInfo(0, "noun.babiole", "item.desc." + rarity + ".0", 1, 1000, rarity, "t", "t");
    }

    private JsonNode call(RequestHandler h, String params) throws Exception {
        return mapper.valueToTree(h.handle(mapper.readTree("{" + params + "}")).await().indefinitely());
    }

    private String start() throws Exception {
        JsonNode reply = call(endpoints.startMine(), AUTH + ",\"character\":1");
        assertEquals(200, reply.get("status").asInt());
        return reply.at("/payload/mine").asText();
    }

    private JsonNode finish(String game, int plants, int ore, int monsters, int chests) throws Exception {
        return call(endpoints.finishMine(), AUTH + ",\"mine\":\"" + game + "\",\"plants\":" + plants + ",\"ore\":" + ore
                + ",\"monsters\":" + monsters + ",\"chests\":" + chests);
    }

    private int balance() {
        return sessions.get(PUB).user().money();
    }

    // ---- the bill

    @Test
    void theBillGrowsWithTheLootAndTheBoat() {
        MineBill bill = new MineBill(config().bill());
        assertEquals(new MineBill.Price("rowboat", 100, 0, 0), bill.price(List.of(), 0));
        assertEquals(new MineBill.Price("rowboat", 100, 350, 350), bill.price(List.of(item("common")), 10));
        // 3 items and 40 units: a load of 70
        assertEquals(new MineBill.Price("sloop", 130, 1100, 1430),
                bill.price(List.of(item("common"), item("common"), item("common")), 40));
        assertEquals("sloop", bill.price(List.of(), 120).boat());
        assertEquals("brig", bill.price(List.of(), 121).boat());
        assertEquals("galleon", bill.price(List.of(), 251).boat());
        // each rarity doubles the price
        assertEquals(4800, bill.price(List.of(item("legendary")), 0).total());
        long last = 0;
        for (int units = 1; units < 400; units++) {
            long total = bill.price(List.of(), units).total();
            assertTrue(total > last, "one more unit always costs more: " + units);
            last = total;
        }
    }

    @Test
    void theBestItemsComeFirstWhenTheGoldIsShort() {
        MineBill bill = new MineBill(config().bill());
        MineBill.Share share = bill.affordable(
                List.of(item("common"), item("rare"), item("common"), item("uncommon")), 30, 10, 2150);
        assertEquals(List.of("rare", "uncommon", "common"), share.items().stream().map(ItemInfo::rarity).toList());
        assertEquals(List.of("common"), share.left().stream().map(ItemInfo::rarity).toList());
        // 50 left: 10 units, ore and plants in the proportion of what was found
        assertEquals(8, share.ore());
        assertEquals(2, share.plants());
        assertEquals(2150, share.price().total());
        // an item too dear is left, a cheaper one is taken
        MineBill.Share poor = bill.affordable(List.of(item("epic"), item("common")), 0, 0, 300);
        assertEquals(List.of("common"), poor.items().stream().map(ItemInfo::rarity).toList());
    }

    @Test
    void theShareIsNeverOverTheBalance() {
        MineBill bill = new MineBill(config().bill());
        List<ItemInfo> loot = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            loot.add(item(List.of("common", "common", "uncommon", "rare").get(i % 4)));
        }
        for (int balance = 0; balance < 60000; balance += 137) {
            MineBill.Share share = bill.affordable(loot, 90, 47, balance);
            assertTrue(share.price().total() <= balance);
            assertTrue(share.ore() >= 0 && share.ore() <= 90 && share.plants() >= 0 && share.plants() <= 47);
            assertEquals(20, share.items().size() + share.left().size());
        }
    }

    @Test
    void refusesWrongBoats() {
        assertThrows(IllegalArgumentException.class, () -> new MineBill(bill(List.of())));
        assertThrows(IllegalArgumentException.class, () -> new MineBill(bill(List.of(boat("a", 50, 100)))));
        assertThrows(IllegalArgumentException.class,
                () -> new MineBill(bill(List.of(boat("a", null, 100), boat("b", null, 120)))));
        assertThrows(IllegalArgumentException.class,
                () -> new MineBill(bill(List.of(boat("a", 50, 100), boat("b", 40, 120), boat("c", null, 130)))));
        assertThrows(IllegalArgumentException.class,
                () -> new MineBill(bill(List.of(boat("a", 50, 100), boat("b", null, 90)))));
    }

    // ---- a game

    @Test
    void bringsTheLootBack() throws Exception {
        String game = start();
        assertEquals(100_000, balance(), "going to the mine is free");
        now = now.plusSeconds(120);
        JsonNode reply = finish(game, 15, 25, 6, 3);
        assertEquals(200, reply.get("status").asInt());
        JsonNode payload = reply.get("payload");
        assertEquals(3, payload.get("items").size());
        assertTrue(payload.at("/items/0/id").asInt() > 100);
        assertEquals(25, payload.get("ore").asInt());
        assertEquals(15, payload.get("plant").asInt());
        assertEquals("sloop", payload.at("/bill/boat").asText());
        assertEquals(1100, payload.at("/bill/subtotal").asInt());
        assertEquals(1430, payload.at("/bill/total").asInt());
        assertEquals(1430, payload.get("fullPrice").asInt());
        assertEquals(900, payload.at("/bill/lines/0/total").asInt());
        assertEquals(0, payload.at("/left/items").size());
        assertEquals(98_570, payload.get("money").asInt());
        assertEquals("{\"ore\":25,\"plant\":15}", payload.get("materials").toString());
        assertEquals(98_570, balance());
        assertEquals(3, itemLists.get(PUB).items().size());
        assertTrue(sessions.get(PUB).dirty());
    }

    @Test
    void aGameIsBroughtBackOnce() throws Exception {
        String game = start();
        now = now.plusSeconds(120);
        JsonNode first = finish(game, 15, 25, 6, 3);
        // the client did not get the answer, and asks again (or tries to get more)
        JsonNode second = finish(game, 500, 500, 6, 9);
        assertEquals(first, second);
        assertEquals(98_570, balance());
        assertEquals(3, itemLists.get(PUB).items().size());
        assertEquals(25, cached.get(PUB).materials().of(Materials.ORE));
        // the balances are those of now
        users.credit(PUB, 1000, true).await().indefinitely();
        assertEquals(99_570, finish(game, 0, 0, 0, 0).at("/payload/money").asInt());
    }

    @Test
    void aNewGameReplacesTheOneBefore() throws Exception {
        String lost = start();
        String game = start();
        now = now.plusSeconds(60);
        assertEquals(404, finish(lost, 10, 10, 1, 1).get("status").asInt());
        assertEquals(200, finish(game, 10, 10, 1, 1).get("status").asInt());
        assertEquals(404, finish(lost, 10, 10, 1, 1).get("status").asInt());
    }

    @Test
    void leavesWhatThePlayerCannotPayFor() throws Exception {
        money = 700;
        String game = start();
        now = now.plusSeconds(120);
        JsonNode payload = finish(game, 0, 100, 6, 3).get("payload");
        assertEquals(2, payload.get("items").size());
        assertEquals(1, payload.at("/left/items").size());
        assertEquals(20, payload.get("ore").asInt());
        assertEquals(80, payload.at("/left/ore").asInt());
        assertEquals(0, payload.get("money").asInt());
        // 3 items and 100 units: a load of 130 takes a brig
        assertEquals((900 + 500) * 170 / 100, payload.get("fullPrice").asInt());
        assertEquals(0, balance());

        // with no gold at all, everything stays there
        String broke = start();
        now = now.plusSeconds(120);
        JsonNode nothing = finish(broke, 10, 10, 6, 2).get("payload");
        assertEquals(0, nothing.get("items").size());
        assertEquals(2, nothing.at("/left/items").size());
        assertEquals(10, nothing.at("/left/plant").asInt());
        assertEquals(0, nothing.at("/bill/total").asInt());
        assertEquals(0, balance());
        assertEquals(20, nothing.at("/materials/ore").asInt());
    }

    @Test
    void anEmptyHandedGameCostsNothing() throws Exception {
        String game = start();
        JsonNode payload = finish(game, 0, 0, 0, 0).get("payload");
        assertEquals(0, payload.at("/bill/total").asInt());
        assertEquals(0, payload.at("/bill/lines").size());
        assertEquals(100_000, payload.get("money").asInt());
    }

    @Test
    void cutsWhatTheTimeMakesImpossible() throws Exception {
        MineService.Found minute = service.possible(new MineService.Found(60, 60, 8, 6), Duration.ofSeconds(60));
        assertEquals(new MineService.Found(60, 60, 8, 6), minute, "a very fast player loses nothing");
        // 70 seconds with the margin: 800 units, 25 meetings
        assertEquals(new MineService.Found(0, 800, 0, 25), service.possible(
                new MineService.Found(Integer.MAX_VALUE, Integer.MAX_VALUE, 1000, 1000), Duration.ofSeconds(60)));
        // a clock that goes back
        assertEquals(new MineService.Found(0, 200, 0, 5), service.possible(
                new MineService.Found(1, 5000, 9, 9), Duration.ofSeconds(-30)));
        money = 2_000_000_000;
        String game = start();
        JsonNode payload = finish(game, Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE)
                .get("payload");
        assertEquals(5, payload.get("items").size());
        assertEquals(200, payload.get("ore").asInt() + payload.get("plant").asInt());
    }

    @Test
    void refusesABusyOrUnknownCharacter() throws Exception {
        assertEquals(404, call(endpoints.startMine(), AUTH + ",\"character\":9").get("status").asInt());
        busy.put(1, new Busy("expedition", null));
        assertEquals(409, call(endpoints.startMine(), AUTH + ",\"character\":1").get("status").asInt());
        assertEquals(200, call(endpoints.startMine(), AUTH + ",\"character\":2").get("status").asInt());
    }

    @Test
    void checksTheRequest() throws Exception {
        String bad = "\"user\":\"" + PUB + "\",\"private_key\":\"bad\"";
        assertEquals(400, call(endpoints.startMine(), AUTH).get("status").asInt());
        assertEquals(401, call(endpoints.startMine(), bad + ",\"character\":1").get("status").asInt());
        String game = start();
        assertEquals(401, call(endpoints.finishMine(), bad + ",\"mine\":\"" + game + "\"").get("status").asInt());
        assertEquals(400, call(endpoints.finishMine(), AUTH).get("status").asInt());
        assertEquals(400, finish(game, -1, 0, 0, 0).get("status").asInt());
        assertEquals(404, finish("other", 1, 0, 0, 0).get("status").asInt());
    }

    // ---- the materials

    @Test
    void theMaterialsReachTheDatabase() throws Exception {
        saved.put(1, new Materials(Map.of(Materials.ORE, 5)));
        String game = start();
        now = now.plusSeconds(120);
        assertEquals("{\"ore\":15,\"plant\":4}", finish(game, 4, 10, 0, 0).at("/payload/materials").toString());
        assertTrue(cached.get(PUB).dirty());
        assertEquals(5, saved.get(1).of(Materials.ORE), "written later");
        materials.sync(PUB, 1).await().indefinitely();
        assertEquals(new Materials(Map.of(Materials.ORE, 15, Materials.PLANT, 4)), saved.get(1));
        assertFalse(cached.get(PUB).dirty());
        // read again once it left Redis
        materials.evict(PUB).await().indefinitely();
        assertEquals(15, materials.current(PUB, 1).await().indefinitely().of(Materials.ORE));
    }

    @Test
    void aCounterDoesNotOverflow() {
        Materials rich = new Materials(Map.of(Materials.ORE, Integer.MAX_VALUE - 1));
        assertEquals(Integer.MAX_VALUE, rich.plus(Map.of(Materials.ORE, 10)).of(Materials.ORE));
        assertThrows(IllegalArgumentException.class, () -> rich.plus(Map.of("gold", 1)));
        assertThrows(IllegalArgumentException.class, () -> rich.plus(Map.of(Materials.ORE, -1)));
        assertEquals("{ore=0, plant=0}", Materials.NONE.toMap().toString());
    }
}
