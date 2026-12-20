package org.bogomips.treasureInc.engine.shop;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.smallrye.mutiny.Multi;
import io.smallrye.mutiny.Uni;
import org.bogomips.treasureInc.engine.item.ItemInfo;
import org.bogomips.treasureInc.engine.item.ItemService;
import org.bogomips.treasureInc.engine.item.ItemService.ItemList;
import org.bogomips.treasureInc.engine.item.ItemService.SellResult;
import org.bogomips.treasureInc.engine.item.TreasureMaps;
import org.bogomips.treasureInc.engine.item.XpPotion;
import org.bogomips.treasureInc.engine.messaging.RequestHandler;
import org.bogomips.treasureInc.engine.user.UserInfo;
import org.bogomips.treasureInc.engine.user.UserService;
import org.bogomips.treasureInc.engine.user.UserService.CachedSession;
import org.bogomips.treasureInc.engine.user.UserService.Currency;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

class ShopEndpointsTest {

    private static final String PUB = "12345678900";
    private static final String AUTH = "\"user\":\"" + PUB + "\",\"private_key\":\"secret\"";
    private static final int MONEY = 10_000_000;

    private final ObjectMapper mapper = new ObjectMapper();
    private final Map<String, CachedSession> sessions = new HashMap<>();
    private final Map<String, ItemList> itemLists = new HashMap<>();
    private final Map<String, ShopStore.Entry> cached = new HashMap<>();
    private final Map<Integer, ShopState> saved = new HashMap<>();
    private int money = MONEY;
    private int sequence = 100;
    // 23:00 in Paris
    private Instant now = Instant.parse("2026-12-18T22:00:00Z");

    private final Clock clock = new Clock() {
        public ZoneId getZone() { return ZoneId.of("Europe/Paris"); }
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
    }, users, lock, publicKey -> Uni.createFrom().item(Set.<Integer>of()), 325, 1, 0);

    private final ShopStore store = new ShopStore(new ShopStore.Repository() {
        public Uni<ShopState> load(int userId) { return Uni.createFrom().item(saved.get(userId)); }
        public Uni<Void> save(int userId, ShopState s) { saved.put(userId, s); return Uni.createFrom().voidItem(); }
    }, new ShopStore.Cache() {
        public Uni<ShopStore.Entry> get(String pk) { return Uni.createFrom().item(cached.get(pk)); }
        public Uni<Void> put(String pk, ShopStore.Entry e) { cached.put(pk, e); return Uni.createFrom().voidItem(); }
        public Uni<Void> persist(String pk, ShopStore.Entry e) { return put(pk, e); }
        public Uni<Void> evict(String pk) { cached.remove(pk); return Uni.createFrom().voidItem(); }
    });

    private final ShopEndpoints endpoints = endpoints(config(List.of(325, 100, 475, 100, 0)));

    private ShopEndpoints endpoints(ShopConfig config) {
        return new ShopEndpoints(new ShopService(store, items, users, lock, config, clock));
    }

    /** The prices of application.yml. */
    private static ShopConfig config(List<Integer> weights) {
        return new ShopConfig() {
            public Mystery mystery() {
                return new Mystery() {
                    public Currency currency() { return Currency.MONEY; }
                    public Map<String, Integer> prices() {
                        return Map.of("common", 40000, "uncommon", 100000, "rare", 300000, "epic", 1000000);
                    }
                };
            }
            public Daily daily() {
                return new Daily() {
                    public Currency currency() { return Currency.MONEY; }
                    public int count() { return 6; }
                    public List<Integer> weights() { return weights; }
                    public String guaranteed() { return "rare"; }
                    public Map<String, Integer> prices() {
                        return Map.of("common", 20000, "uncommon", 50000, "rare", 150000, "epic", 500000);
                    }
                };
            }
            public Maps maps() {
                return new Maps() {
                    public Currency currency() { return Currency.MONEY; }
                    public int maxPerDay() { return 1; }
                    public Map<String, Integer> prices() {
                        return Map.of("uncommon", 100000, "rare", 300000, "epic", 1000000);
                    }
                };
            }
            public Potion potion() {
                return new Potion() {
                    public Currency currency() { return Currency.MONEY; }
                    public int price() { return 50000; }
                };
            }
            public long cacheTtlSeconds() { return 300; }
        };
    }

    private JsonNode call(RequestHandler h, String params) throws Exception {
        return mapper.valueToTree(h.handle(mapper.readTree("{" + params + "}")).await().indefinitely());
    }

    private JsonNode shop() throws Exception {
        return call(endpoints.getShop(), AUTH).get("payload");
    }

    private JsonNode buy(String params) throws Exception {
        return call(endpoints.buyShopItem(), AUTH + "," + params);
    }

    private static int status(JsonNode reply) {
        return reply.get("status").asInt();
    }

    private List<ItemInfo> inventory() {
        return itemLists.get(PUB).items();
    }

    @Test
    void showsTheThreeShelves() throws Exception {
        JsonNode shop = shop();
        assertEquals("2026-12-18", shop.get("day").asText());
        assertEquals(3600, shop.get("resetIn").asInt());
        assertEquals(List.of("common", "uncommon", "rare", "epic"), shop.get("mystery").findValuesAsText("rarity"));
        assertEquals(40000, shop.at("/mystery/0/price").asInt());
        assertEquals("money", shop.at("/mystery/0/currency").asText());
        assertEquals(List.of("uncommon", "rare", "epic"), shop.get("maps").findValuesAsText("rarity"));
        assertEquals(1, shop.at("/maps/0/left").asInt());
        assertEquals(6, shop.get("daily").size());
        for (JsonNode offer : shop.get("daily")) {
            assertTrue(offer.at("/item/stats/slot").isInt(), "an equipment: " + offer);
            assertNotEquals("legendary", offer.at("/item/rarity").asText());
        }
        assertTrue(sessions.get(PUB).dirty(), "the shop drawn must reach the database");
    }

    @Test
    void aDayAlwaysHasARareOrBetter() throws Exception {
        // only common ones but for the guarantee
        ShopEndpoints common = endpoints(config(List.of(1000, 0, 0, 0, 0)));
        JsonNode daily = call(common.getShop(), AUTH).at("/payload/daily");
        List<String> rarities = new ArrayList<>();
        daily.forEach(offer -> rarities.add(offer.at("/item/rarity").asText()));
        assertEquals(1, rarities.stream().filter("rare"::equals).count());
        assertEquals(5, rarities.stream().filter("common"::equals).count());
    }

    @Test
    void theEquipmentsStayTheSameUntilMidnight() throws Exception {
        JsonNode first = shop().get("daily");
        assertEquals(first, shop().get("daily"));
        // read again from the database once it left Redis
        store.sync(PUB, 1).await().indefinitely();
        store.evict(PUB).await().indefinitely();
        assertEquals(first, shop().get("daily"));

        now = now.plusSeconds(3600);
        JsonNode next = shop();
        assertEquals("2026-12-19", next.get("day").asText());
        assertNotEquals(first, next.get("daily"));
    }

    @Test
    void buysAnEquipmentOfTheDayOnce() throws Exception {
        JsonNode offer = shop().at("/daily/2");
        int price = offer.get("price").asInt();
        JsonNode bought = buy("\"shelf\":\"daily\",\"slot\":2,\"day\":\"2026-12-18\"");
        assertEquals(200, status(bought));
        assertEquals(MONEY - price, bought.at("/payload/money").asInt());
        assertEquals(offer.at("/item/name"), bought.at("/payload/item/name"));
        assertTrue(bought.at("/payload/item/id").asInt() > 100);
        assertTrue(bought.at("/payload/shop/daily/2/sold").asBoolean());
        assertEquals(1, inventory().size());
        assertEquals(inventory().get(0).id(), bought.at("/payload/item/id").asInt());

        assertEquals(410, status(buy("\"shelf\":\"daily\",\"slot\":2,\"day\":\"2026-12-18\"")));
        assertEquals(404, status(buy("\"shelf\":\"daily\",\"slot\":6,\"day\":\"2026-12-18\"")));
        assertEquals(MONEY - price, sessions.get(PUB).user().money());
        assertEquals(1, inventory().size());
    }

    @Test
    void refusesAnEquipmentOfTheDayBefore() throws Exception {
        shop();
        now = now.plusSeconds(3600);
        assertEquals(409, status(buy("\"shelf\":\"daily\",\"slot\":0,\"day\":\"2026-12-18\"")));
        assertEquals(MONEY, sessions.get(PUB).user().money());
    }

    @Test
    void buysMysteryChestsWithoutLimit() throws Exception {
        for (int i = 1; i <= 3; i++) {
            JsonNode bought = buy("\"shelf\":\"mystery\",\"rarity\":\"epic\"");
            assertEquals(200, status(bought));
            assertEquals("epic", bought.at("/payload/item/rarity").asText());
            assertTrue(bought.at("/payload/item/stats/slot").isInt());
            assertEquals(MONEY - i * 1000000, bought.at("/payload/money").asInt());
        }
        assertEquals(3, inventory().size());
        assertEquals(404, status(buy("\"shelf\":\"mystery\",\"rarity\":\"legendary\"")));
        assertEquals(404, status(buy("\"shelf\":\"map\",\"rarity\":\"legendary\"")));
    }

    @Test
    void buysPotionsOfExperienceWithoutLimit() throws Exception {
        JsonNode shelf = shop().get("potions");
        assertEquals(1, shelf.size());
        assertEquals(50000, shelf.at("/0/price").asInt());
        assertEquals("money", shelf.at("/0/currency").asText());
        assertEquals(74, shelf.at("/0/graphics").asInt());
        for (int i = 1; i <= 2; i++) {
            JsonNode bought = buy("\"shelf\":\"potion\"");
            assertEquals(200, status(bought));
            assertEquals("item.xp_potion.name", bought.at("/payload/item/name").asText());
            assertEquals(MONEY - i * 50000, bought.at("/payload/money").asInt());
        }
        assertEquals(2, inventory().size());
        assertTrue(XpPotion.isPotion(inventory().get(0)), "it can be used from the inventory");
        assertNotEquals(inventory().get(0).id(), inventory().get(1).id());
    }

    @Test
    void buysAMapOfEachRarityADay() throws Exception {
        JsonNode bought = buy("\"shelf\":\"map\",\"rarity\":\"rare\"");
        assertEquals(200, status(bought));
        assertTrue(TreasureMaps.isMap(inventory().get(0)));
        assertEquals(0, bought.at("/payload/shop/maps/1/left").asInt());
        assertEquals(1, bought.at("/payload/shop/maps/1/owned").asInt());
        assertEquals(410, status(buy("\"shelf\":\"map\",\"rarity\":\"rare\"")));
        assertEquals(200, status(buy("\"shelf\":\"map\",\"rarity\":\"uncommon\"")));
        now = now.plusSeconds(3600);
        assertEquals(200, status(buy("\"shelf\":\"map\",\"rarity\":\"rare\"")));
    }

    @Test
    void takesNothingWhenTheBalanceIsTooLow() throws Exception {
        money = 39999;
        JsonNode refused = buy("\"shelf\":\"mystery\",\"rarity\":\"common\"");
        assertEquals(402, status(refused));
        assertEquals(40000, refused.at("/payload/price").asInt());
        assertEquals(39999, refused.at("/payload/balance").asInt());
        assertEquals(39999, sessions.get(PUB).user().money());
        assertNull(itemLists.get(PUB));
    }

    @Test
    void checksTheRequest() throws Exception {
        assertEquals(400, status(call(endpoints.getShop(), "\"user\":\"" + PUB + "\"")));
        assertEquals(401, status(call(endpoints.getShop(), "\"user\":\"" + PUB + "\",\"private_key\":\"bad\"")));
        assertEquals(401, status(call(endpoints.buyShopItem(), "\"user\":\"" + PUB
                + "\",\"private_key\":\"bad\",\"shelf\":\"mystery\",\"rarity\":\"common\"")));
        assertEquals(400, status(buy("\"shelf\":\"gems\"")));
        assertEquals(400, status(buy("\"shelf\":\"mystery\"")));
        assertEquals(400, status(buy("\"shelf\":\"daily\",\"slot\":1")));
        assertEquals(400, status(buy("\"shelf\":\"daily\",\"day\":\"2026-12-18\"")));
        assertThrows(IllegalArgumentException.class, () -> endpoints(config(List.of(1, 2, 3, 4, 5))));
        // legendary has chances but no price
        assertThrows(IllegalArgumentException.class, () -> endpoints(config(List.of(900, 0, 0, 0, 100))));
    }

    @Test
    void theStateSurvivesTheJsonColumn() throws Exception {
        shop();
        buy("\"shelf\":\"map\",\"rarity\":\"rare\"");
        ShopState state = cached.get(PUB).state();
        Map<String, Object> json = mapper.convertValue(state, new TypeReference<Map<String, Object>>() { });
        assertEquals(state, mapper.convertValue(mapper.readValue(mapper.writeValueAsString(json), Map.class),
                ShopState.class));
    }
}
