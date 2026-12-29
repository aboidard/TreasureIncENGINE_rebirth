package org.bogomips.treasureInc.engine.stamp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.smallrye.config.PropertiesConfigSource;
import io.smallrye.config.SmallRyeConfigBuilder;
import io.smallrye.config.source.yaml.YamlConfigSource;
import io.smallrye.mutiny.Multi;
import io.smallrye.mutiny.Uni;
import org.bogomips.treasureInc.engine.item.ItemInfo;
import org.bogomips.treasureInc.engine.item.ItemService;
import org.bogomips.treasureInc.engine.item.ItemService.ItemList;
import org.bogomips.treasureInc.engine.item.ItemService.SellResult;
import org.bogomips.treasureInc.engine.item.TreasureMaps;
import org.bogomips.treasureInc.engine.item.XpPotion;
import org.bogomips.treasureInc.engine.material.MaterialStore;
import org.bogomips.treasureInc.engine.material.Materials;
import org.bogomips.treasureInc.engine.messaging.RequestHandler;
import org.bogomips.treasureInc.engine.mine.MineConfig;
import org.bogomips.treasureInc.engine.user.UserInfo;
import org.bogomips.treasureInc.engine.user.UserService;
import org.bogomips.treasureInc.engine.user.UserService.CachedSession;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

/** The daily reward with the lots and the chances of application.yml. */
class StampEndpointsTest {

    private static final String PUB = "12345678900";
    private static final String AUTH = "\"user\":\"" + PUB + "\",\"private_key\":\"secret\"";
    private static final int USER_ID = 1;
    private static final ZoneId PARIS = ZoneId.of("Europe/Paris");

    private final ObjectMapper mapper = new ObjectMapper();
    private final Map<String, CachedSession> sessions = new HashMap<>();
    private final Map<String, ItemList> itemLists = new HashMap<>();
    private final Map<String, MaterialStore.Entry> materialCache = new HashMap<>();
    private final Map<String, StampStore.Entry> cached = new HashMap<>();
    private final Map<Integer, UserStamps> saved = new HashMap<>();
    private int sequence = 100;
    private int writes;
    /** The time Redis takes to answer: requests sent together overlap. */
    private Duration latency = Duration.ZERO;
    private Instant now = at("2026-12-29T10:00");
    /** What the wheel draws, 0 to 99. */
    private int roll;

    private final Clock clock = new Clock() {
        public ZoneId getZone() { return PARIS; }
        public Clock withZone(ZoneId zone) { throw new UnsupportedOperationException(); }
        public Instant instant() { return now; }
    };

    /** One request at a time for the player, like the lock in Redis. */
    private final UserService.Lock lock = new UserService.Lock() {
        private Uni<?> last = Uni.createFrom().voidItem();

        public synchronized <T> Uni<T> withLock(String publicKey, Supplier<Uni<T>> action) {
            Uni<T> next = last.onItemOrFailure().transformToUni((item, failure) -> Uni.createFrom().deferred(action::get))
                    .memoize().indefinitely();
            last = next;
            return next;
        }
    };

    private final UserService users = new UserService(new UserService.Repository() {
        public Uni<UserInfo> login(String pub, String priv) { return authenticate(pub, priv); }
        public Uni<UserInfo> authenticate(String pub, String priv) {
            return Uni.createFrom().item(PUB.equals(pub) && "secret".equals(priv)
                    ? new UserInfo(USER_ID, pub, 1000, "t", "t", "t") : null);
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

    private final MaterialStore materials = new MaterialStore(new MaterialStore.Repository() {
        public Uni<Materials> load(int userId) { return Uni.createFrom().item(Materials.NONE); }
        public Uni<Void> save(int userId, Materials m) { return Uni.createFrom().voidItem(); }
    }, new MaterialStore.Cache() {
        public Uni<MaterialStore.Entry> get(String pk) { return Uni.createFrom().item(materialCache.get(pk)); }
        public Uni<Void> put(String pk, MaterialStore.Entry e) { materialCache.put(pk, e); return Uni.createFrom().voidItem(); }
        public Uni<Void> persist(String pk, MaterialStore.Entry e) { return put(pk, e); }
        public Uni<Void> evict(String pk) { materialCache.remove(pk); return Uni.createFrom().voidItem(); }
    }, users, lock);

    private final StampStore.Repository repository = new StampStore.Repository() {
        public Uni<StampState> load(int userId) {
            return Uni.createFrom().item(saved.containsKey(userId) ? PanacheStampRepository.state(saved.get(userId)) : null);
        }
        public Uni<Void> save(int userId, StampState state) {
            UserStamps row = new UserStamps();
            PanacheStampRepository.fill(row, state);
            saved.put(userId, row);
            return Uni.createFrom().voidItem();
        }
    };

    private final StampStore.Cache cache = new StampStore.Cache() {
        private <T> Uni<T> later(Supplier<T> value) {
            Uni<T> uni = Uni.createFrom().item(value);
            return latency.isZero() ? uni : Uni.createFrom().voidItem().onItem().delayIt().by(latency).flatMap(v -> uni);
        }
        public Uni<StampStore.Entry> get(String pk) { return later(() -> cached.get(pk)); }
        public Uni<Void> put(String pk, StampStore.Entry e) {
            // as in Redis: what is kept is JSON
            return later(() -> {
                cached.put(pk, mapper.convertValue(mapper.valueToTree(e), StampStore.Entry.class));
                return null;
            });
        }
        public Uni<Void> persist(String pk, StampStore.Entry e) { writes++; return put(pk, e); }
        public Uni<Void> evict(String pk) { return later(() -> { cached.remove(pk); return null; }); }
    };

    private final StampStore store = new StampStore(repository, cache, users);
    private final StampConfig config = config(StampConfig.class, Map.of());
    private final StampEndpoints endpoints = new StampEndpoints(new StampService(store, users, items, materials, lock,
            config, config(MineConfig.class, Map.of()).drops(), clock, new Random(42) {
                @Override
                public int nextInt(int bound) { return bound == 100 ? roll : super.nextInt(bound); }
            }));

    /** The real configuration, some of its values changed. */
    private static <T> T config(Class<T> mapping, Map<String, String> changes) {
        try {
            return new SmallRyeConfigBuilder()
                    .withConverter(Duration.class, 200, new io.quarkus.runtime.configuration.DurationConverter())
                    .withSources(new YamlConfigSource(StampEndpointsTest.class.getResource("/application.yml")))
                    .withSources(new PropertiesConfigSource(changes, "changes", 1000))
                    .withMapping(mapping).withValidateUnknown(false).build().getConfigMapping(mapping);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // ---- requests

    private static Instant at(String paris) {
        return java.time.LocalDateTime.parse(paris).atZone(PARIS).toInstant();
    }

    private void nextDay() {
        now = ZonedDateTime.ofInstant(now, PARIS).plusDays(1).toInstant();
    }

    private JsonNode call(RequestHandler h, String params) throws Exception {
        return mapper.valueToTree(h.handle(mapper.readTree("{" + params + "}")).await().indefinitely());
    }

    private JsonNode path() throws Exception {
        JsonNode reply = call(endpoints.getStamps(), AUTH);
        assertEquals(200, reply.get("status").asInt(), reply.toString());
        return reply.get("payload");
    }

    private JsonNode claim(int map, int stamp) throws Exception {
        return call(endpoints.claimStamp(), claimParams(map, stamp));
    }

    private static String claimParams(int map, int stamp) {
        return AUTH + ",\"map\":" + map + ",\"stamp\":" + stamp;
    }

    /** Takes the stamp of the day, whichever it is. */
    private JsonNode stamp() throws Exception {
        JsonNode path = path();
        JsonNode reply = claim(path.get("map").asInt(), path.get("stamps").asInt() + 1);
        assertEquals(200, reply.get("status").asInt(), reply.toString());
        return reply.get("payload");
    }

    /** One stamp a day until the path has so many of them; the last day is the current one. */
    private JsonNode stampUpTo(int stamps) throws Exception {
        JsonNode last = stamp();
        while (last.get("stamps").asInt() < stamps) {
            nextDay();
            last = stamp();
        }
        return last;
    }

    private UserInfo user() {
        return sessions.get(PUB).user();
    }

    private List<ItemInfo> owned() {
        return itemLists.containsKey(PUB) ? itemLists.get(PUB).items() : List.of();
    }

    // ---- the path

    @Test
    void everyoneStartsAtTheFirstStampAndReadingWritesNothing() throws Exception {
        JsonNode path = path();
        assertEquals(0, path.get("map").asInt());
        assertEquals("mordak", path.get("location").asText());
        assertEquals(0, path.get("stamps").asInt());
        assertTrue(path.get("available").asBoolean());
        assertTrue(path.get("won").isNull());
        assertEquals(14 * 3600, path.get("resetIn").asInt());
        assertEquals(7, path.get("lots").size());
        assertEquals("wheel", path.at("/lots/6/kind").asText());
        assertEquals("xp_potion", path.at("/lots/3/kind").asText());
        assertEquals(XpPotion.GRAPHICS, path.at("/lots/3/graphics").asInt());
        assertEquals(8, path.get("wheel").size());
        int total = 0;
        for (JsonNode part : path.get("wheel")) {
            total += part.get("chance").asInt();
        }
        assertEquals(100, total);
        assertEquals(0, writes);
        assertFalse(cached.get(PUB).dirty());
    }

    @Test
    void oneStampADay() throws Exception {
        JsonNode first = claim(0, 1).get("payload");
        assertEquals(1, first.get("stamp").asInt());
        assertEquals(1, first.get("stamps").asInt());
        assertFalse(first.get("available").asBoolean());
        assertEquals(2000, first.at("/reward/money").asInt());
        assertEquals(3000, first.get("money").asInt());
        for (int stamp : new int[]{1, 2}) {
            JsonNode again = claim(0, stamp);
            assertEquals(409, again.get("status").asInt());
            assertEquals(1, again.at("/payload/stamps").asInt(), "the refusal tells the path of today");
            assertFalse(again.at("/payload/available").asBoolean());
            assertNull(again.at("/payload").get("reward"));
        }
        assertEquals(3000, user().money());
        assertEquals(1, writes);
    }

    @Test
    void twoRequestsAtTheSameTimeGiveOneStamp() throws Exception {
        path();
        latency = Duration.ofMillis(20);
        List<Uni<Object>> together = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            together.add(endpoints.claimStamp().handle(mapper.readTree("{" + claimParams(0, 1) + "}")));
        }
        List<Integer> statuses = Uni.join().all(together).andFailFast().await().indefinitely().stream()
                .map(reply -> mapper.<JsonNode>valueToTree(reply).get("status").asInt()).sorted().toList();
        assertEquals(List.of(200, 409, 409, 409), statuses);
        assertEquals(3000, user().money());
    }

    @Test
    void theDayChangesAtMidnightInParis() throws Exception {
        now = at("2026-12-29T23:59:59");
        assertEquals(1, path().get("resetIn").asInt());
        stamp();
        assertFalse(path().get("available").asBoolean());
        now = at("2026-12-30T00:00");
        assertTrue(path().get("available").asBoolean());
        assertEquals(24 * 3600, path().get("resetIn").asInt());
        assertEquals(2, stamp().get("stamps").asInt());
        // a night of 25 hours: the clocks go back
        now = at("2027-10-31T00:00");
        assertEquals(25 * 3600, path().get("resetIn").asInt());
    }

    @Test
    void aMissedDayCostsNothing() throws Exception {
        stampUpTo(3);
        now = now.plus(Duration.ofDays(40));
        JsonNode path = path();
        assertEquals(3, path.get("stamps").asInt());
        assertEquals(0, path.get("map").asInt());
        assertEquals(4, stamp().get("stamps").asInt());
    }

    @Test
    void aClockSetBackGivesNothing() throws Exception {
        stamp();
        now = now.minus(Duration.ofDays(1));
        assertFalse(path().get("available").asBoolean());
        assertEquals(409, claim(0, 2).get("status").asInt());
    }

    @Test
    void theNextPathIsOnTheNextMapThenOnTheFirstAgain() throws Exception {
        List<String> maps = new ArrayList<>();
        for (int map = 0; map < 4; map++) {
            JsonNode end = stampUpTo(7);
            assertEquals(map, end.get("map").asInt());
            maps.add(end.get("location").asText());
            now = now.truncatedTo(java.time.temporal.ChronoUnit.DAYS).plus(Duration.ofHours(20));
            JsonNode evening = path();
            assertEquals(7, evening.get("stamps").asInt(), "complete until midnight");
            assertEquals(0, evening.get("won").asInt());
            assertFalse(evening.get("available").asBoolean());
            assertEquals(409, claim(map + 1, 1).get("status").asInt());
            nextDay();
            int before = writes;
            JsonNode next = path();
            assertEquals(map + 1, next.get("map").asInt());
            assertEquals(0, next.get("stamps").asInt());
            assertTrue(next.get("won").isNull());
            assertTrue(next.get("available").asBoolean());
            assertEquals(before, writes, "the next path is computed, not written");
        }
        assertEquals(List.of("mordak", "gardakan", "ondrakar", "mordak"), maps);
    }

    @Test
    void anOutdatedRequestGivesNothing() throws Exception {
        stampUpTo(7);
        nextDay();
        int money = user().money();
        for (int[] seen : new int[][]{{0, 7}, {0, 1}, {1, 2}, {2, 1}}) {
            JsonNode reply = claim(seen[0], seen[1]);
            assertEquals(409, reply.get("status").asInt());
            assertEquals(1, reply.at("/payload/map").asInt());
            assertTrue(reply.at("/payload/available").asBoolean());
        }
        assertEquals(money, user().money());
        assertEquals(200, claim(1, 1).get("status").asInt());
    }

    // ---- the lots

    @Test
    void eachStampGivesItsLot() throws Exception {
        assertEquals(3000, stamp().get("money").asInt());
        nextDay();
        JsonNode ore = stamp();
        int units = 0;
        for (Map.Entry<String, JsonNode> e : ore.at("/reward/materials").properties()) {
            assertTrue(e.getKey().startsWith("ore_"), e.getKey());
            assertEquals(e.getValue(), ore.at("/materials/" + e.getKey()));
            units += e.getValue().asInt();
        }
        assertEquals(20, units);
        nextDay();
        assertEquals(100, stamp().get("gems").asInt());
        nextDay();
        stamp();
        assertEquals(1, owned().size());
        assertTrue(XpPotion.isPotion(owned().get(0)));
        nextDay();
        assertEquals(8000, stamp().get("money").asInt());
        nextDay();
        JsonNode equipment = stamp().at("/reward/items/0");
        assertEquals("uncommon", equipment.get("rarity").asText());
        assertTrue(owned().get(1).equipable());
        assertEquals(owned().get(1).id(), equipment.get("id").asInt());
        assertTrue(sessions.get(PUB).dirty());
    }

    /** The first and the last roll of each part, and what the player has more afterwards. */
    @Test
    void theWheelGivesThePartItStopsOn() throws Exception {
        int[][] rolls = {{0, 24}, {25, 46}, {47, 64}, {65, 67}, {68, 81}, {82, 88}, {89, 98}, {99, 99}};
        for (int part = 0; part < rolls.length; part++) {
            assertEquals(part, StampService.part(config.wheel(), rolls[part][0]));
            assertEquals(part, StampService.part(config.wheel(), rolls[part][1]));
            stampUpTo(6);
            nextDay();
            int money = user().money();
            int gems = user().gems();
            int count = owned().size();
            roll = rolls[part][0];
            JsonNode won = stamp();
            assertEquals(part, won.get("won").asInt());
            assertEquals(part, path().get("won").asInt(), "still told if the game was closed meanwhile");
            assertEquals(part == 2 ? 20_000 : 0, user().money() - money);
            assertEquals(part == 0 ? 500 : part == 5 ? 1000 : 0, user().gems() - gems);
            List<ItemInfo> given = owned().subList(count, owned().size());
            assertEquals(given.size(), won.at("/reward/items").size());
            switch (part) {
                case 1, 3, 7 -> {
                    assertEquals(1, given.size());
                    assertTrue(TreasureMaps.isMap(given.get(0)));
                    assertEquals(part == 1 ? "uncommon" : part == 3 ? "rare" : "epic", given.get(0).rarity());
                }
                case 4 -> {
                    assertEquals(2, given.size());
                    assertTrue(given.stream().allMatch(XpPotion::isPotion));
                    assertNotEquals(given.get(0).id(), given.get(1).id());
                }
                case 6 -> {
                    assertEquals(1, given.size());
                    assertTrue(given.get(0).equipable());
                    assertEquals("rare", given.get(0).rarity());
                }
                default -> assertTrue(given.isEmpty());
            }
            nextDay();
        }
        assertThrows(IllegalArgumentException.class, () -> StampService.part(config.wheel(), 100));
    }

    @Test
    void aWrongConfigurationIsRefused() {
        for (Map<String, String> wrong : List.of(
                Map.of("engine.stamps.wheel[0].chance", "26"),
                Map.of("engine.stamps.wheel[0].chance", "0", "engine.stamps.wheel[1].chance", "47"),
                Map.of("engine.stamps.wheel[1].rarity", "common"),
                Map.of("engine.stamps.lots[5].rarity", "shiny"),
                Map.of("engine.stamps.lots[0].amount", "0"),
                Map.of("engine.stamps.lots[0].rarity", "rare"),
                Map.of("engine.stamps.lots[6].kind", "gems"))) {
            StampConfig changed = config(StampConfig.class, wrong);
            assertThrows(IllegalArgumentException.class, () -> StampService.check(changed), wrong.toString());
        }
        assertDoesNotThrow(() -> StampService.check(config));
    }

    // ---- the rest

    @Test
    void theSynchronizationWritesTheStampsAndTheyAreReadBack() throws Exception {
        roll = 99;
        stampUpTo(7);
        assertTrue(saved.isEmpty(), "only Redis is written");
        assertTrue(cached.get(PUB).dirty());
        JsonNode before = path();
        store.sync(PUB, USER_ID).await().indefinitely();
        assertFalse(cached.get(PUB).dirty());
        assertEquals(LocalDate.ofInstant(now, PARIS), saved.get(USER_ID).stampedOn);
        store.evict(PUB).await().indefinitely();
        assertTrue(cached.isEmpty());
        assertEquals(before, path());
        assertEquals(409, claim(0, 7).get("status").asInt());
        nextDay();
        assertEquals("gardakan", path().get("location").asText());
        assertEquals(1, stamp().get("stamps").asInt());
    }

    @Test
    void aStrangerOrAWrongRequestIsRefused() throws Exception {
        String wrong = "\"user\":\"" + PUB + "\",\"private_key\":\"wrong\"";
        assertEquals(401, call(endpoints.getStamps(), wrong).get("status").asInt());
        assertEquals(401, call(endpoints.claimStamp(), wrong + ",\"map\":0,\"stamp\":1").get("status").asInt());
        assertEquals(400, call(endpoints.getStamps(), "").get("status").asInt());
        for (String params : List.of("", ",\"map\":0", ",\"stamp\":1", ",\"map\":0,\"stamp\":0",
                ",\"map\":0,\"stamp\":8", ",\"map\":-1,\"stamp\":1", ",\"map\":\"0\",\"stamp\":1")) {
            assertEquals(400, call(endpoints.claimStamp(), AUTH + params).get("status").asInt(), params);
        }
        assertTrue(cached.isEmpty());
    }
}
