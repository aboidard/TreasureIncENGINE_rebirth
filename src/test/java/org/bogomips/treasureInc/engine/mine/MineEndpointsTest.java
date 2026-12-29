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
import org.bogomips.treasureInc.engine.quest.QuestCatalog.Metric;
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
    /** A rarity for each depth, so that an item tells where its chest was. */
    private static final List<List<Integer>> LOOTS = List.of(
            List.of(1000, 0, 0, 0, 0), List.of(0, 1000, 0, 0, 0), List.of(0, 0, 1000, 0, 0));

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
            new CharacterService(crews, items, users, lock, activity), activity, lock, config(), LOOTS, clock, new java.util.Random(7));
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
                return Map.of("common", 500, "uncommon", 1000, "rare", 2500, "epic", 10000, "legendary", 50000);
            }
            public int material() { return 30; }
            public int itemLoad() { return 10; }
            public List<MineConfig.Boat> boats() { return boats; }
        };
    }

    private static MineConfig config() {
        return new MineConfig() {
            public List<String> locations() { return List.of("mordak", "gardakan", "ondrakar"); }
            public int depthSeconds() { return 60; }
            public Duration ttl() { return Duration.ofHours(24); }
            public Bill bill() {
                return MineEndpointsTest.bill(List.of(boat("rowboat", 50, 100), boat("sloop", 120, 115),
                        boat("brig", 250, 130), boat("galleon", null, 150)));
            }
            public Drops drops() {
                return new Drops() {
                    public List<Integer> ore() { return List.of(400, 260, 160, 95, 55, 30, 15); }
                    public List<Integer> plants() {
                        return List.of(180, 160, 130, 110, 90, 75, 60, 50, 40, 30, 25, 20, 15, 10);
                    }
                };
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
        assertEquals(new MineBill.Price("rowboat", 100, 800, 800), bill.price(List.of(item("common")), 10));
        // 3 items and 40 units: a load of 70
        assertEquals(new MineBill.Price("sloop", 115, 2700, 3105),
                bill.price(List.of(item("common"), item("common"), item("common")), 40));
        assertEquals("sloop", bill.price(List.of(), 120).boat());
        assertEquals("brig", bill.price(List.of(), 121).boat());
        assertEquals("galleon", bill.price(List.of(), 251).boat());
        assertEquals(50_000, bill.price(List.of(item("legendary")), 0).total());
        long last = 0;
        for (int units = 1; units < 400; units++) {
            long total = bill.price(List.of(), units).total();
            assertTrue(total > last, "one more unit always costs more: " + units);
            last = total;
        }
    }

    /** A typical trip: 5 chests every two minutes, with the chances of application.yml, and a unit of material a second. */
    @Test
    void sellingTheItemsBarelyPaysTheBoat() {
        MineConfig.Bill prices = config().bill();
        MineBill bill = new MineBill(prices);
        List<String> rarities = List.of("common", "uncommon", "rare", "epic", "legendary");
        List<Integer> sold = List.of(1500, 3000, 7500, 30_000, 150_000);
        List<List<Integer>> chances = List.of(List.of(880, 110, 10, 0, 0), List.of(650, 200, 140, 9, 1),
                List.of(450, 280, 220, 45, 5));
        double value = 0;
        double plain = 0;
        for (int minute = 1; minute <= 6; minute++) {
            List<Integer> loot = chances.get(Math.min(minute, 3) - 1);
            for (int i = 0; i < rarities.size(); i++) {
                value += 2.5 * loot.get(i) / 1000 * sold.get(i);
                plain += 2.5 * loot.get(i) / 1000 * prices.items().get(rarities.get(i));
            }
            int units = 60 * minute;
            int rate = bill.price(List.of(), units + 25 * minute).rate();
            double part = (plain + units * prices.material()) * rate / 100 / value;
            assertTrue(part > 0.75 && part < 0.95, minute + " min: " + part);
        }
    }

    @Test
    void theBestItemsComeFirstWhenTheGoldIsShort() {
        MineBill bill = new MineBill(config().bill());
        MineBill.Share share = bill.affordable(
                List.of(item("common"), item("rare"), item("common"), item("uncommon")), 30, 10, 4300);
        assertEquals(List.of("rare", "uncommon", "common"), share.items().stream().map(ItemInfo::rarity).toList());
        assertEquals(List.of("common"), share.left().stream().map(ItemInfo::rarity).toList());
        // 300 left: 10 units, ore and plants in the proportion of what was found
        assertEquals(8, share.ore());
        assertEquals(2, share.plants());
        assertEquals(4300, share.price().total());
        // an item too dear is left, a cheaper one is taken
        MineBill.Share poor = bill.affordable(List.of(item("epic"), item("common")), 0, 0, 500);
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
        assertEquals(2700, payload.at("/bill/subtotal").asInt());
        assertEquals(3105, payload.at("/bill/total").asInt());
        assertEquals(3105, payload.get("fullPrice").asInt());
        assertEquals(1500, payload.at("/bill/lines/0/total").asInt());
        assertEquals(0, payload.at("/left/items").size());
        assertEquals(96_895, payload.get("money").asInt());
        // the kinds are drawn: the totals are those paid for
        assertEquals(25, ores(cached.get(PUB).materials()));
        assertEquals(15, plants(cached.get(PUB).materials()));
        assertEquals(25, sum(payload.get("loot"), "ore_"));
        assertEquals(15, sum(payload.get("loot"), "plant_"));
        assertEquals(25, sum(payload.get("materials"), "ore_"));
        assertEquals(96_895, balance());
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
        assertEquals(96_895, balance());
        assertEquals(3, itemLists.get(PUB).items().size());
        assertEquals(25, ores(cached.get(PUB).materials()));
        // the balances are those of now
        users.credit(PUB, 1000, true).await().indefinitely();
        assertEquals(97_895, finish(game, 0, 0, 0, 0).at("/payload/money").asInt());
    }

    @Test
    void aGameSettledCountsOnce() throws Exception {
        List<Map<Metric, Integer>> counted = new ArrayList<>();
        MineEndpoints counting = new MineEndpoints(new MineService(store, users, items, materials,
                new CharacterService(crews, items, users, lock, activity), activity, lock, config(), LOOTS, clock,
                new java.util.Random(7), (publicKey, amounts) -> {
            counted.add(amounts);
            return Uni.createFrom().voidItem();
        }));
        String mine = AUTH + ",\"plants\":0,\"ore\":0,\"monsters\":0,\"chests\":0,\"mine\":\"" + start() + "\"";
        assertTrue(counted.isEmpty());
        assertEquals(200, call(counting.finishMine(), mine).get("status").asInt());
        assertEquals(200, call(counting.finishMine(), mine).get("status").asInt());
        assertEquals(List.of(Map.of(Metric.MINES, 1)), counted, "even empty-handed; asked again, it is told again");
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
        money = 1480;
        String game = start();
        now = now.plusSeconds(120);
        JsonNode payload = finish(game, 0, 100, 6, 3).get("payload");
        assertEquals(2, payload.get("items").size());
        assertEquals(1, payload.at("/left/items").size());
        assertEquals(16, payload.get("ore").asInt());
        assertEquals(84, payload.at("/left/ore").asInt());
        assertEquals(0, payload.get("money").asInt());
        // 3 items and 100 units: a load of 130 takes a brig
        assertEquals((1500 + 3000) * 130 / 100, payload.get("fullPrice").asInt());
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
        assertEquals(16, sum(nothing.at("/materials"), "ore_"));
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
        MineService.Found minute = service.possible(new MineService.Found(60, 60, 8, 6, List.of(6, 0, 0)), Duration.ofSeconds(60));
        assertEquals(new MineService.Found(60, 60, 8, 6, List.of(6, 0, 0)), minute, "a very fast player loses nothing");
        // 70 seconds with the margin: 800 units, 25 meetings
        assertEquals(new MineService.Found(0, 800, 0, 25, List.of(25, 0, 0)), service.possible(
                new MineService.Found(Integer.MAX_VALUE, Integer.MAX_VALUE, 1000, 1000, List.of()), Duration.ofSeconds(60)));
        // a clock that goes back
        assertEquals(new MineService.Found(0, 200, 0, 5, List.of(5, 0, 0)), service.possible(
                new MineService.Found(1, 5000, 9, 9, List.of(3, 3, 3)), Duration.ofSeconds(-30)));
        money = 2_000_000_000;
        String game = start();
        JsonNode payload = finish(game, Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE)
                .get("payload");
        assertEquals(5, payload.get("items").size());
        assertEquals(200, payload.get("ore").asInt() + payload.get("plant").asInt());
    }

    // ---- the depth of the chests

    private List<Integer> depths(int seconds, int chests, Integer... claimed) {
        return service.possible(new MineService.Found(0, 0, 0, chests, List.of(claimed)), Duration.ofSeconds(seconds))
                .chestDepths();
    }

    private static List<String> rarities(JsonNode payload) {
        List<String> rarities = new ArrayList<>();
        payload.get("items").forEach(item -> rarities.add(item.get("rarity").asText()));
        return rarities;
    }

    @Test
    void theStartTellsTheBoatsAndTheDepths() throws Exception {
        JsonNode payload = call(endpoints.startMine(), AUTH + ",\"character\":1").get("payload");
        assertEquals(3, payload.get("depths").asInt());
        assertEquals("{\"itemLoad\":10,\"boats\":[{\"name\":\"rowboat\",\"maxLoad\":50,\"rate\":100},"
                + "{\"name\":\"sloop\",\"maxLoad\":120,\"rate\":115},{\"name\":\"brig\",\"maxLoad\":250,\"rate\":130},"
                + "{\"name\":\"galleon\",\"rate\":150}]}", payload.get("cargo").toString());
    }

    @Test
    void eachChestHasTheChancesOfItsDepth() throws Exception {
        String game = start();
        now = now.plusSeconds(200);
        // the client counts by minute: the fourth one is as deep as the third
        JsonNode payload = call(endpoints.finishMine(), AUTH + ",\"mine\":\"" + game
                + "\",\"chests\":7,\"chestDepths\":[2,1,3,1]").get("payload");
        assertEquals(List.of("common", "common", "rare", "rare", "rare", "rare", "uncommon"),
                rarities(payload).stream().sorted().toList());
        // an older client, or a game kept by it
        String old = start();
        now = now.plusSeconds(200);
        assertEquals(List.of("common", "common"), rarities(finish(old, 0, 0, 0, 2).get("payload")));
    }

    @Test
    void aChestIsNotDeeperThanTheTimeAllows() {
        assertEquals(List.of(1, 2, 3), depths(150, 6, 1, 2, 3));
        // 40 seconds: only the first minute; 100 seconds: not yet the third one
        assertEquals(List.of(6, 0, 0), depths(40, 6, 1, 2, 3));
        assertEquals(List.of(1, 5, 0), depths(100, 6, 1, 2, 3));
        // a chest opened as soon as the depth starts is kept: the client is never ahead of the engine
        assertEquals(List.of(0, 1, 0), depths(60, 1, 0, 1, 0));
        assertEquals(List.of(0, 0, 1), depths(120, 1, 0, 0, 1));
        // 5 seconds in the third minute (15 with the margin): 7 meetings there, the others were above
        assertEquals(List.of(0, 13, 7), depths(125, 20, 0, 0, 20));
        // the total is what counts, whatever the shares say
        assertEquals(List.of(2, 0, 0), depths(300, 2));
        assertEquals(List.of(3, 1, 0), depths(300, 4, 0, 1));
        assertEquals(List.of(0, 0, 2), depths(300, 2, 5, 5, 5));
        assertEquals(List.of(0, 0, 9), depths(300, 9, 0, 0, Integer.MAX_VALUE, Integer.MAX_VALUE));
    }

    @Test
    void refusesWrongDepths() throws Exception {
        String game = start();
        for (String wrong : List.of("3", "[-1]", "[1.5]", "[\"1\"]", "{}")) {
            assertEquals(400, call(endpoints.finishMine(), AUTH + ",\"mine\":\"" + game + "\",\"chests\":1,"
                    + "\"chestDepths\":" + wrong).get("status").asInt());
        }
        assertEquals(200, call(endpoints.finishMine(), AUTH + ",\"mine\":\"" + game + "\",\"chests\":1,"
                + "\"chestDepths\":null").get("status").asInt());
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

    private static int ores(Materials m) {
        return Materials.KINDS.stream().filter(k -> k.startsWith("ore_")).mapToInt(m::of).sum();
    }

    private static int plants(Materials m) {
        return Materials.KINDS.stream().filter(k -> k.startsWith("plant_")).mapToInt(m::of).sum();
    }

    /** The units of the materials whose key starts so, in a map of materials as JSON. */
    private static int sum(JsonNode materials, String prefix) {
        int sum = 0;
        for (var fields = materials.fields(); fields.hasNext(); ) {
            var field = fields.next();
            if (field.getKey().startsWith(prefix)) {
                sum += field.getValue().asInt();
            }
        }
        return sum;
    }

    @Test
    void theMaterialsReachTheDatabase() throws Exception {
        saved.put(1, new Materials(Map.of(Materials.ore(1), 5)));
        String game = start();
        now = now.plusSeconds(120);
        JsonNode materialsOfPlayer = finish(game, 4, 10, 0, 0).at("/payload/materials");
        assertEquals(15, sum(materialsOfPlayer, "ore_"));
        assertEquals(4, sum(materialsOfPlayer, "plant_"));
        assertTrue(cached.get(PUB).dirty());
        assertEquals(5, saved.get(1).of(Materials.ore(1)), "written later");
        materials.sync(PUB, 1).await().indefinitely();
        assertEquals(cached.get(PUB).materials(), saved.get(1));
        assertEquals(15, ores(saved.get(1)));
        assertFalse(cached.get(PUB).dirty());
        // read again once it left Redis
        materials.evict(PUB).await().indefinitely();
        assertEquals(15, ores(materials.current(PUB, 1).await().indefinitely()));
    }

    @Test
    void theRarerTheKindTheLessOftenItComes() throws Exception {
        MineDrops drops = new MineDrops(List.of(400, 260, 160, 95, 55, 30, 15),
                List.of(180, 160, 130, 110, 90, 75, 60, 50, 40, 30, 25, 20, 15, 10), new java.util.Random(3));
        Map<String, Integer> drawn = drops.roll(10_000, 10_000);
        assertEquals(10_000, drawn.entrySet().stream().filter(e -> e.getKey().startsWith("ore_"))
                .mapToInt(Map.Entry::getValue).sum());
        assertTrue(drawn.get("ore_1") > drawn.get("ore_2") && drawn.get("ore_2") > drawn.get("ore_3")
                && drawn.get("ore_3") > drawn.get("ore_4") && drawn.get("ore_6") > drawn.get("ore_7"), drawn.toString());
        assertTrue(drawn.get("plant_1") > drawn.get("plant_14") * 5, drawn.toString());
        assertThrows(IllegalArgumentException.class, () -> new MineDrops(List.of(1), List.of(1), new java.util.Random()));
    }

    // ---- the refinery of the forge

    private final org.bogomips.treasureInc.engine.material.Refinery refinery =
            new org.bogomips.treasureInc.engine.material.Refinery(users, materials, lock);

    @Test
    void tenOreMakeAnIngotOfTheSameGradeAndTenPlantsOfAGradeACloth() {
        saved.put(1, new Materials(Map.of(Materials.ore(3), 25, Materials.plant(9), 40, Materials.plant(10), 10)));

        var ingots = refinery.refine(PUB, "secret", "ore_3", 2).await().indefinitely();
        assertEquals(org.bogomips.treasureInc.engine.material.Refinery.Status.OK, ingots.status());
        assertEquals("ingot_3", ingots.made());
        assertEquals(2, ingots.materials().of("ingot_3"));
        assertEquals(5, ingots.materials().of("ore_3"));

        // plants 9 and 10 are both of grade 5
        var cloth = refinery.refine(PUB, "secret", "plant_10", 1).await().indefinitely();
        assertEquals("cloth_5", cloth.made());
        assertEquals(0, cloth.materials().of("plant_10"));
        assertEquals(1, cloth.materials().of("cloth_5"));
        assertTrue(cached.get(PUB).dirty(), "written to the database by the next synchronization");
    }

    @Test
    void theRefineryRefusesWhatCannotBeRefinedOrIsNotOwned() {
        saved.put(1, new Materials(Map.of(Materials.ore(1), 9, Materials.ingot(1), 50)));
        var status = org.bogomips.treasureInc.engine.material.Refinery.Status.class;
        assertEquals(status.getEnumConstants()[3], refinery.refine(PUB, "secret", "ore_1", 1).await().indefinitely().status(),
                "9 ore are one too few");
        assertEquals(9, materials.current(PUB, 1).await().indefinitely().of("ore_1"), "nothing was taken");
        assertEquals(status.getEnumConstants()[2], refinery.refine(PUB, "secret", "ingot_1", 1).await().indefinitely().status());
        assertEquals(status.getEnumConstants()[2], refinery.refine(PUB, "secret", "gold", 1).await().indefinitely().status());
        assertEquals(status.getEnumConstants()[2], refinery.refine(PUB, "secret", "ore_1", 0).await().indefinitely().status());
        assertEquals(status.getEnumConstants()[1], refinery.refine(PUB, "wrong", "ore_1", 1).await().indefinitely().status());
    }

    @Test
    void aCounterDoesNotOverflow() {
        Materials rich = new Materials(Map.of(Materials.ore(1), Integer.MAX_VALUE - 1));
        assertEquals(Integer.MAX_VALUE, rich.plus(Map.of(Materials.ore(1), 10)).of(Materials.ore(1)));
        assertThrows(IllegalArgumentException.class, () -> rich.plus(Map.of("gold", 1)));
        assertThrows(IllegalArgumentException.class, () -> rich.plus(Map.of(Materials.ore(1), -1)));
        assertEquals(Materials.KINDS.size(), Materials.NONE.toMap().size());
    }

    @Test
    void theCountersOfTheFirstVersionAreTheFirstOreAndPlant() {
        Materials old = new Materials(Map.of("ore", 12, "plant", 3, "ore_1", 2));
        assertEquals(14, old.of("ore_1"));
        assertEquals(3, old.of("plant_1"));
        assertEquals(0, old.of("ore"));
    }
}
