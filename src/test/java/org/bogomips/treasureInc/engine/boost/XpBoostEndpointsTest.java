package org.bogomips.treasureInc.engine.boost;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.smallrye.mutiny.Multi;
import io.smallrye.mutiny.Uni;
import org.bogomips.treasureInc.engine.item.ItemInfo;
import org.bogomips.treasureInc.engine.item.ItemService;
import org.bogomips.treasureInc.engine.item.ItemService.ItemList;
import org.bogomips.treasureInc.engine.item.ItemService.SellResult;
import org.bogomips.treasureInc.engine.item.XpPotion;
import org.bogomips.treasureInc.engine.messaging.RequestHandler;
import org.bogomips.treasureInc.engine.user.UserInfo;
import org.bogomips.treasureInc.engine.user.UserService;
import org.bogomips.treasureInc.engine.user.UserService.CachedSession;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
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

class XpBoostEndpointsTest {

    private static final String PUB = "12345678900";
    private static final String PRIV = "secret";
    private static final Instant START = Instant.parse("2026-12-20T10:00:00Z");

    private final ObjectMapper mapper = new ObjectMapper();
    private final Map<String, CachedSession> sessions = new HashMap<>();
    private final Map<String, ItemList> itemLists = new HashMap<>();
    private final List<ItemInfo> dbItems = new ArrayList<>(List.of(
            withId(XpPotion.of("t"), 1),
            withId(XpPotion.of("t"), 2),
            new ItemInfo(3, "noun.babiole", "item.desc.common.0", XpPotion.GRAPHICS, 100, "common", "t", "t"),
            new ItemInfo(4, "noun.epee", null, "item.desc.common.0", 100, 100, "common", "t", "t",
                    Map.of("slot", 3))));
    private final List<Integer> deleted = new ArrayList<>();
    private Instant now = START;

    private static ItemInfo withId(ItemInfo item, int id) {
        return item.withId(id);
    }

    private final Clock clock = new Clock() {
        public ZoneId getZone() {
            return ZoneId.of("UTC");
        }

        public Clock withZone(ZoneId zone) {
            return this;
        }

        public Instant instant() {
            return now;
        }
    };

    private final UserService.Repository userRepo = new UserService.Repository() {
        public Uni<UserInfo> login(String pub, String priv) {
            return authenticate(pub, priv);
        }

        public Uni<UserInfo> authenticate(String pub, String priv) {
            return Uni.createFrom().item(PUB.equals(pub) && PRIV.equals(priv)
                    ? new UserInfo(1, pub, 1000, "t", "t", "t") : null);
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
            return Uni.createFrom().item(new ItemList(true, List.copyOf(dbItems)));
        }

        public Uni<SellResult> sell(String publicKey, String privateKey, List<Integer> ids, int extraMoney) {
            throw new UnsupportedOperationException();
        }

        public Uni<List<Integer>> nextIds(int count) {
            throw new UnsupportedOperationException();
        }

        public Uni<Void> insertAll(int userId, List<ItemInfo> items) {
            throw new UnsupportedOperationException();
        }

        public Uni<Void> updateAll(int userId, List<ItemInfo> items) {
            throw new UnsupportedOperationException();
        }

        public Uni<Void> deleteByIds(int userId, List<Integer> ids) {
            deleted.addAll(ids);
            dbItems.removeIf(i -> ids.contains(i.id()));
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
            ItemList list = itemLists.get(publicKey);
            if (list != null) {
                itemLists.put(publicKey, list.without(ids));
            }
            return Uni.createFrom().voidItem();
        }

        public Uni<Void> evict(String publicKey) {
            itemLists.remove(publicKey);
            return Uni.createFrom().voidItem();
        }
    };

    private final InMemoryXpBoosts store = new InMemoryXpBoosts();
    private final UserService users = new UserService(userRepo, userCache, lock, 10000);
    private final ItemService items = new ItemService(itemRepo, itemCache, users, lock,
            publicKey -> Uni.createFrom().item(Set.of()), 7, 4, 0);
    private final XpBoostService boosts = new XpBoostService(store, users, items, lock, 1.5, Duration.ofMinutes(30))
            .withClock(clock);
    private final XpBoostEndpoints endpoints = new XpBoostEndpoints(boosts);

    private JsonNode use(String privateKey, String item) throws Exception {
        JsonNode params = mapper.readTree("{\"user\":\"" + PUB + "\",\"private_key\":\"" + privateKey
                + "\",\"item\":" + item + "}");
        RequestHandler handler = endpoints.useItem();
        return mapper.valueToTree(handler.handle(params).await().indefinitely());
    }

    @Test
    void aPotionGivesThirtyMinutesOfBonusAndIsUsedUp() throws Exception {
        JsonNode r = use(PRIV, "1");
        assertEquals(200, r.get("status").asInt());
        assertEquals(1, r.at("/payload/item").asInt());
        assertEquals(1.5, r.at("/payload/xpBoost/factor").asDouble());
        assertEquals(1800, r.at("/payload/xpBoost/remaining").asInt());
        assertEquals(1800, r.at("/payload/xpBoost/duration").asInt());
        assertEquals(START.plus(Duration.ofMinutes(30)).toString(), r.at("/payload/xpBoost/endsAt").asText());
        assertEquals(List.of(1), deleted, "the potion is taken out of the database");
        assertTrue(itemLists.get(PUB).items().stream().noneMatch(i -> i.id() == 1));
        assertEquals(Duration.ofMinutes(30), store.ttls.get(PUB), "the entry expires at the end of the bonus");

        assertEquals(404, use(PRIV, "1").get("status").asInt(), "a potion is used once");
    }

    @Test
    void aSecondPotionMakesTheBonusLastLongerWithoutRaisingIt() throws Exception {
        use(PRIV, "1");
        now = now.plus(Duration.ofMinutes(10));
        JsonNode r = use(PRIV, "2");
        assertEquals(200, r.get("status").asInt());
        assertEquals(1.5, r.at("/payload/xpBoost/factor").asDouble(), "the bonuses do not add up");
        assertEquals(50 * 60, r.at("/payload/xpBoost/remaining").asInt(), "20 minutes left + 30");
        assertEquals(50 * 60, r.at("/payload/xpBoost/duration").asInt(), "the bar is full again");
        assertEquals(START.plus(Duration.ofMinutes(60)).toString(), r.at("/payload/xpBoost/endsAt").asText());
    }

    @Test
    void aPotionUsedAfterTheEndStartsANewBonus() throws Exception {
        use(PRIV, "1");
        now = now.plus(Duration.ofMinutes(45));
        assertNull(boosts.current(PUB).await().indefinitely(), "the bonus is over");
        assertEquals(10, boosts.boostedLocked(PUB, 10).await().indefinitely());
        JsonNode r = use(PRIV, "2");
        assertEquals(1800, r.at("/payload/xpBoost/remaining").asInt());
    }

    @Test
    void theBonusMultipliesTheExperienceWhileItLasts() {
        assertEquals(40, boosts.boostedLocked(PUB, 40).await().indefinitely());
        boosts.extendLocked(PUB, Duration.ofMinutes(30)).await().indefinitely();
        assertEquals(60, boosts.boostedLocked(PUB, 40).await().indefinitely());
        assertEquals(5, boosts.boostedLocked(PUB, 3).await().indefinitely(), "rounded to the nearest");
    }

    @Test
    void onlyAPotionCanBeUsed() throws Exception {
        JsonNode r = use(PRIV, "3");
        assertEquals(422, r.get("status").asInt(), "the sprite of a potion is not enough: the name tells");
        assertTrue(deleted.isEmpty());
        assertNull(store.boosts.get(PUB));
    }

    @Test
    void refusals() throws Exception {
        assertEquals(401, use("wrong", "1").get("status").asInt());
        assertEquals(404, use(PRIV, "99").get("status").asInt());
        assertEquals(400, use(PRIV, "\"x\"").get("status").asInt());
        assertTrue(deleted.isEmpty());
    }
}
