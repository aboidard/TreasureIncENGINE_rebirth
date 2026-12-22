package org.bogomips.treasureInc.engine.user;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.smallrye.mutiny.Multi;
import io.smallrye.mutiny.Uni;
import org.bogomips.treasureInc.engine.user.UserService.CachedSession;
import org.bogomips.treasureInc.engine.boost.InMemoryXpBoosts;
import org.bogomips.treasureInc.engine.boost.XpBoostService;
import org.bogomips.treasureInc.engine.material.MaterialStore;
import org.bogomips.treasureInc.engine.material.Materials;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

class UserEndpointsTest {

    private static final String PUB = "12345678900";
    private static final String PRIV = "secret";

    private final ObjectMapper mapper = new ObjectMapper();
    private final AtomicInteger dbLogins = new AtomicInteger();
    private final Map<String, CachedSession> store = new HashMap<>();
    private final Set<String> created = new HashSet<>();

    private final UserService.Repository repo = new UserService.Repository() {
        public Uni<UserInfo> login(String pub, String priv) {
            dbLogins.incrementAndGet();
            return Uni.createFrom().item(PUB.equals(pub) && PRIV.equals(priv)
                    ? new UserInfo(1, pub, 100000, "2026-10-15T16:26:42.623Z", "2026-10-14T20:02:43.529Z",
                            "2026-10-15T16:26:42.624Z")
                    : null);
        }

        public Uni<UserInfo> authenticate(String pub, String priv) {
            return Uni.createFrom().nullItem();
        }

        public Uni<Boolean> exists(String pub) {
            return Uni.createFrom().item(created.contains(pub));
        }

        public Uni<Void> updateBalance(int id, int money, int gems) {
            return Uni.createFrom().voidItem();
        }

        public Uni<UserInfo> create(String pub, String priv, int money) {
            created.add(pub);
            return Uni.createFrom().item(new UserInfo(1, pub, money, "t", "t", "t"));
        }
    };

    private final UserService.Cache cache = new UserService.Cache() {
        public Uni<CachedSession> get(String k) {
            return Uni.createFrom().item(store.get(k));
        }

        public Uni<Void> evict(String k) {
            store.remove(k);
            return Uni.createFrom().voidItem();
        }

        public Multi<CachedSession> scan() {
            return Multi.createFrom().iterable(List.copyOf(store.values()));
        }

        public Uni<Void> put(String k, CachedSession s) {
            store.put(k, s);
            return Uni.createFrom().voidItem();
        }
    };

    /** Single-threaded tests need no mutual exclusion. */
    private final UserService.Lock noLock = new UserService.Lock() {
        public <T> Uni<T> withLock(String publicKey, Supplier<Uni<T>> action) {
            return Uni.createFrom().deferred(action::get);
        }
    };

    private final UserService userService = new UserService(repo, cache, noLock, 10000);
    private final InMemoryXpBoosts xpBoosts = new InMemoryXpBoosts();
    private final XpBoostService boosts = new XpBoostService(xpBoosts, userService, null, noLock, 1.5,
            Duration.ofMinutes(30));
    private final UserEndpoints endpoints = new UserEndpoints(userService, publicKey -> this.underWay.get(), boosts);
    private Supplier<Uni<List<Map<String, Object>>>> underWay = () -> Uni.createFrom().item(List.of());

    private JsonNode login(String pub, String priv) throws Exception {
        JsonNode params = mapper.readTree("{\"user\":\"" + pub + "\",\"private_key\":\"" + priv + "\"}");
        return mapper.valueToTree(endpoints.login().handle(params).await().indefinitely());
    }

    @Test
    void loginGivesTheMaterials() throws Exception {
        JsonNode none = login(PUB, PRIV).at("/payload/user/materials");
        assertEquals(Materials.KINDS.size(), none.size());
        assertEquals(0, none.get("ore_1").asInt());
        Map<String, MaterialStore.Entry> cached = new HashMap<>();
        endpoints.materials = new MaterialStore(new MaterialStore.Repository() {
            public Uni<Materials> load(int userId) {
                return Uni.createFrom().item(new Materials(Map.of(Materials.ore(1), 12)));
            }
            public Uni<Void> save(int userId, Materials m) { return Uni.createFrom().voidItem(); }
        }, new MaterialStore.Cache() {
            public Uni<MaterialStore.Entry> get(String pk) { return Uni.createFrom().item(cached.get(pk)); }
            public Uni<Void> put(String pk, MaterialStore.Entry e) { cached.put(pk, e); return Uni.createFrom().voidItem(); }
            public Uni<Void> persist(String pk, MaterialStore.Entry e) { return put(pk, e); }
            public Uni<Void> evict(String pk) { return Uni.createFrom().voidItem(); }
        }, userService, noLock);
        assertEquals(12, login(PUB, PRIV).at("/payload/user/materials/ore_1").asInt());
    }

    @Test
    void createsAndCachesUser() {
        JsonNode n = mapper.valueToTree(endpoints.createUser().handle(null).await().indefinitely());
        assertEquals(201, n.get("status").asInt());
        String pub = n.at("/payload/user/public_key").asText();
        String priv = n.at("/payload/user/private_key").asText();
        assertTrue(pub.matches("\\d{11}"));
        assertTrue(priv.matches("[A-Za-z0-9]{30}"));
        assertEquals(10000, n.at("/payload/user/money").asInt());
        assertTrue(PrivateKeyHash.isSalted(store.get(pub).keyHash()));
        assertTrue(PrivateKeyHash.matches(priv, store.get(pub).keyHash()));
        assertFalse(store.get(pub).keyHash().contains(priv));
        assertTrue(created.contains(pub));
    }

    @Test
    void loginFromDbThenCache() throws Exception {
        JsonNode first = login(PUB, PRIV);
        assertEquals(200, first.get("status").asInt());
        assertEquals("", first.at("/payload/user/private_key").asText());
        assertEquals(100000, first.at("/payload/user/money").asInt());
        assertTrue(store.containsKey(PUB));
        assertNotNull(store.get(PUB).lastAction());

        JsonNode second = login(PUB, PRIV);
        assertEquals(200, second.get("status").asInt());
        assertEquals(1, dbLogins.get());
    }

    @Test
    void loginTellsTheExpeditionsUnderWay() throws Exception {
        assertEquals(0, login(PUB, PRIV).at("/payload/user/expeditions").size());
        underWay = () -> Uni.createFrom().item(List.of(Map.of("expeditionId", "e1")));
        assertEquals("e1", login(PUB, PRIV).at("/payload/user/expeditions/0/expeditionId").asText());
        assertTrue(login(PUB, "bad").at("/payload/user").isMissingNode());
    }

    @Test
    void expeditionsThatCannotBeReadDoNotKeepThePlayerOut() throws Exception {
        underWay = () -> Uni.createFrom().failure(new IllegalStateException("corrupted"));
        JsonNode n = login(PUB, PRIV);
        assertEquals(200, n.get("status").asInt());
        assertTrue(n.at("/payload/user/expeditions").isArray());
    }

    @Test
    void loginTellsTheExperienceBonusUnderWay() throws Exception {
        assertTrue(login(PUB, PRIV).at("/payload/xpBoost").isNull(), "no bonus");
        boosts.extendLocked(PUB, Duration.ofMinutes(30)).await().indefinitely();
        JsonNode r = login(PUB, PRIV);
        assertEquals(1.5, r.at("/payload/xpBoost/factor").asDouble());
        int remaining = r.at("/payload/xpBoost/remaining").asInt();
        assertTrue(remaining > 1790 && remaining <= 1800, "about 30 minutes left: " + remaining);
    }

    @Test
    void wrongKeyIsUnauthorized() throws Exception {
        assertEquals(401, login(PUB, "bad").get("status").asInt());
        login(PUB, PRIV);
        assertEquals(401, login(PUB, "bad").get("status").asInt());
    }

    @Test
    void sessionOfAnOlderEngineIsSaltedOnItsNextUse() throws Exception {
        // an older engine kept the unsalted SHA-256 of the key in the session
        String legacy = PrivateKeyHash.unsaltedHex(PRIV);
        store.put(PUB, new CachedSession(new UserInfo(1, PUB, 5, "t", "t", "t"), "old", legacy));
        // the unsalted hash itself does not open the session
        assertEquals(401, login(PUB, legacy).get("status").asInt());

        assertEquals(200, login(PUB, PRIV).get("status").asInt());
        assertEquals(0, dbLogins.get());
        String keyHash = store.get(PUB).keyHash();
        assertTrue(PrivateKeyHash.isSalted(keyHash));
        assertTrue(PrivateKeyHash.matches(PRIV, keyHash));
        assertEquals(200, login(PUB, PRIV).get("status").asInt());
    }
}
