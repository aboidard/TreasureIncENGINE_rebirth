package org.bogomips.treasureInc.engine.journal;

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
import org.bogomips.treasureInc.engine.journal.JournalCatalog.Chapter;
import org.bogomips.treasureInc.engine.journal.JournalCatalog.Journal;
import org.bogomips.treasureInc.engine.journal.JournalCatalog.Reward;
import org.bogomips.treasureInc.engine.journal.JournalCatalog.Step;
import org.bogomips.treasureInc.engine.material.MaterialStore;
import org.bogomips.treasureInc.engine.material.Materials;
import org.bogomips.treasureInc.engine.messaging.RequestHandler;
import org.bogomips.treasureInc.engine.quest.QuestBoards;
import org.bogomips.treasureInc.engine.quest.QuestCatalog.Metric;
import org.bogomips.treasureInc.engine.quest.QuestTracker;
import org.bogomips.treasureInc.engine.tutorial.InMemoryTutorials;
import org.bogomips.treasureInc.engine.tutorial.Tutorial;
import org.bogomips.treasureInc.engine.user.UserInfo;
import org.bogomips.treasureInc.engine.user.UserService;
import org.bogomips.treasureInc.engine.user.UserService.CachedSession;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

class JournalEndpointsTest {

    private static final String PUB = "12345678900";
    private static final String AUTH = "\"user\":\"" + PUB + "\",\"private_key\":\"secret\"";
    private static final int USER_ID = 1;

    private final ObjectMapper mapper = new ObjectMapper();
    private final Map<String, CachedSession> sessions = new HashMap<>();
    private final Map<String, ItemList> itemLists = new HashMap<>();
    private final Map<String, MaterialStore.Entry> materialCache = new HashMap<>();
    private final Map<String, JournalStore.Entry> cached = new HashMap<>();
    private final Map<Integer, Map<String, JournalState>> saved = new HashMap<>();
    private final Map<String, QuestBoards.State> boards = new HashMap<>();
    private final InMemoryTutorials tutorials = new InMemoryTutorials();
    private int sequence = 100;
    private boolean databaseDown;
    /** The time Redis takes to answer: requests sent together overlap. */
    private Duration latency = Duration.ZERO;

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

    private final JournalStore.Repository repository = new JournalStore.Repository() {
        public Uni<Map<String, JournalState>> load(int userId) {
            if (databaseDown) {
                return Uni.createFrom().failure(new IllegalStateException("database down"));
            }
            Map<String, JournalState> states = new HashMap<>();
            saved.getOrDefault(userId, Map.of()).forEach((id, state) -> states.put(id,
                    // as in PostgreSQL: what is kept is JSON
                    PanacheJournalRepository.state(PanacheJournalRepository.json(state))));
            return Uni.createFrom().item(states);
        }
        public Uni<Void> save(int userId, Map<String, JournalState> states) {
            saved.put(userId, states);
            return Uni.createFrom().voidItem();
        }
    };

    private final JournalStore.Cache cache = new JournalStore.Cache() {
        private <T> Uni<T> later(Supplier<T> value) {
            Uni<T> uni = Uni.createFrom().item(value);
            return latency.isZero() ? uni : Uni.createFrom().voidItem().onItem().delayIt().by(latency).flatMap(v -> uni);
        }
        public Uni<JournalStore.Entry> get(String pk) { return later(() -> cached.get(pk)); }
        public Uni<Void> put(String pk, JournalStore.Entry e) {
            // as in Redis: what is kept is JSON
            return later(() -> {
                cached.put(pk, mapper.convertValue(mapper.valueToTree(e), JournalStore.Entry.class));
                return null;
            });
        }
        public Uni<Void> persist(String pk, JournalStore.Entry e) { return put(pk, e); }
        public Uni<Void> evict(String pk) { return later(() -> { cached.remove(pk); return null; }); }
    };

    /** A team enrolled for the week, as the arena tells it. */
    private boolean enrolled;
    private int asked;
    private final JournalFacts arena = new JournalFacts() {
        public Set<Metric> metrics() { return Set.of(Metric.ARENA_TEAMS); }
        public Uni<Map<Metric, Integer>> nowLocked(UserInfo user) {
            asked++;
            return Uni.createFrom().item(enrolled ? Map.of(Metric.ARENA_TEAMS, 1) : Map.of());
        }
    };

    private final JournalStart start = new JournalStart() {
        // the real one is a package-private bean of the tutorial: see TutorialJournalStartTest
        public String journal() { return JournalCatalog.TUTORIAL; }
        public Uni<Map<Metric, Integer>> done(int userId) {
            return tutorials.service().step(userId).map(step -> step > Tutorial.SELL
                    ? Map.of(Metric.EXPEDITIONS, 1, Metric.EQUIPS, 1, Metric.SALES, 1)
                    : step > Tutorial.EQUIP ? Map.of(Metric.EXPEDITIONS, 1, Metric.EQUIPS, 1) : Map.of());
        }
    };

    private JournalStore store = new JournalStore(repository, cache, users, List.of(start));
    private final QuestBoards quests = new QuestBoards(new QuestBoards.Store() {
        public Uni<QuestBoards.State> get(String pk) { return Uni.createFrom().item(boards.get(pk)); }
        public Uni<Void> put(String pk, QuestBoards.State s) { boards.put(pk, s); return Uni.createFrom().voidItem(); }
    }, 9, 9, "Europe/Paris");
    private QuestTracker tracker = new PlayerTracker(quests, store, users);
    private JournalEndpoints endpoints = endpoints();

    private JournalEndpoints endpoints() {
        return new JournalEndpoints(new JournalService(store, users, items, materials, lock, List.of(arena)));
    }

    // ---- requests

    private JsonNode call(RequestHandler h, String params) throws Exception {
        return mapper.valueToTree(h.handle(mapper.readTree("{" + params + "}")).await().indefinitely());
    }

    private JsonNode journal() throws Exception {
        JsonNode reply = call(endpoints.getJournals(), AUTH);
        assertEquals(200, reply.get("status").asInt(), reply.toString());
        return reply.at("/payload/journals/0");
    }

    private JsonNode claim(String step) throws Exception {
        return call(endpoints.claimJournalStep(), claimParams(step));
    }

    private static String claimParams(String step) {
        return AUTH + ",\"journal\":\"tutorial\",\"step\":\"" + step + "\"";
    }

    private void count(Metric metric, int amount) {
        lock.withLock(PUB, () -> tracker.addLocked(PUB, Map.of(metric, amount))).await().indefinitely();
    }

    private static JsonNode step(JsonNode journal, String id) {
        for (JsonNode chapter : journal.get("chapters")) {
            for (JsonNode step : chapter.get("steps")) {
                if (step.get("id").asText().equals(id)) {
                    return step;
                }
            }
        }
        return fail("no step " + id);
    }

    private static List<String> completed(JsonNode journal) {
        List<String> ids = new ArrayList<>();
        journal.get("chapters").forEach(c -> c.get("steps").forEach(s -> {
            if (s.get("completed").asBoolean()) {
                ids.add(s.get("id").asText());
            }
        }));
        return ids;
    }

    private void newPlayer() {
        tutorials.steps.put(USER_ID, Tutorial.WELCOME);
    }

    // ---- where a player starts

    @Test
    void aNewPlayerStartsWithNothingDone() throws Exception {
        newPlayer();
        JsonNode journal = journal();
        assertEquals("tutorial", journal.get("id").asText());
        assertEquals(0, journal.get("completed").asInt());
        assertEquals(9, journal.get("total").asInt());
        assertEquals(0, journal.get("claimable").asInt());
        assertFalse(journal.get("presented").asBoolean());
        assertFalse(journal.get("finished").asBoolean());
        assertEquals(3, journal.get("chapters").size());
        assertEquals("fin", journal.at("/end/id").asText());
        // the end of the tutorial of a player who has its journal gives nothing
        tutorials.steps.put(USER_ID, Tutorial.DONE);
        assertEquals(0, journal().get("completed").asInt());
    }

    @Test
    void aPlayerOfBeforeStartsAtThreeOutOfNine() throws Exception {
        JsonNode journal = journal();
        assertEquals(List.of("chest", "equip", "sell"), completed(journal));
        assertEquals(3, journal.get("claimable").asInt(), "their rewards wait");
        assertEquals(200, claim("chest").get("status").asInt());
        assertEquals(2, journal().get("claimable").asInt());
    }

    @Test
    void aPlayerStoppedAtTheSaleOfTheTutorialStillHasItToMake() throws Exception {
        tutorials.steps.put(USER_ID, Tutorial.SELL);
        assertEquals(List.of("chest", "equip"), completed(journal()));
        count(Metric.SALES, 4);
        assertEquals(List.of("chest", "equip", "sell"), completed(journal()));
    }

    @Test
    void theFirstThingAPlayerOfBeforeDoesCountsOnTopOfItsStart() throws Exception {
        users.openSession(PUB, "secret").await().indefinitely();
        count(Metric.FORGES, 1);
        assertEquals(List.of("chest", "equip", "sell", "forge"), completed(journal()));
    }

    // ---- the steps

    @Test
    void eachStepIsDoneByWhatItAsks() throws Exception {
        newPlayer();
        journal();
        Map<String, Metric> asked = new java.util.LinkedHashMap<>();
        asked.put("arena", Metric.ARENA_TEAMS);
        asked.put("raid", Metric.RAIDS);
        asked.put("forge", Metric.FORGES);
        asked.put("mine", Metric.MINES);
        asked.put("summon", Metric.RECRUITS);
        asked.put("sell", Metric.SALES);
        asked.put("equip", Metric.EQUIPS);
        asked.put("chest", Metric.EXPEDITIONS);
        int done = 0;
        for (Map.Entry<String, Metric> e : asked.entrySet()) {
            assertFalse(step(journal(), e.getKey()).get("completed").asBoolean(), e.getKey());
            count(e.getValue(), 1);
            assertTrue(step(journal(), e.getKey()).get("completed").asBoolean(), e.getKey());
            assertEquals(++done, journal().get("completed").asInt(), "in any order, and nothing else");
        }
        count(Metric.NEW_CASES, 1);
        assertEquals(1, step(journal(), "explore").get("progress").asInt());
        assertFalse(step(journal(), "explore").get("completed").asBoolean());
        count(Metric.NEW_CASES, 5);
        assertEquals(3, step(journal(), "explore").get("progress").asInt(), "it stops at the goal");
        assertEquals(9, journal().get("completed").asInt());
    }

    @Test
    void theSameSignalMovesTheQuestsAndTheJournal() throws Exception {
        newPlayer();
        users.openSession(PUB, "secret").await().indefinitely();
        count(Metric.SALES, 2);
        assertEquals(2, boards.get(PUB).entry("daily_sales").progress());
        assertTrue(step(journal(), "sell").get("completed").asBoolean());
        // a signal no quest counts
        count(Metric.FORGES, 1);
        assertTrue(step(journal(), "forge").get("completed").asBoolean());
        assertEquals(18, boards.get(PUB).daily().quests().size() + boards.get(PUB).weekly().quests().size());
    }

    @Test
    void aJournalThatCannotBeReadDoesNotMakeTheActionFail() {
        users.openSession(PUB, "secret").await().indefinitely();
        databaseDown = true;
        count(Metric.SALES, 2);
        assertEquals(2, boards.get(PUB).entry("daily_sales").progress());
    }

    @Test
    void aTeamAlreadyEnrolledForTheWeekCounts() throws Exception {
        newPlayer();
        assertFalse(step(journal(), "arena").get("completed").asBoolean());
        enrolled = true;
        assertTrue(step(journal(), "arena").get("completed").asBoolean());
        int before = asked;
        journal();
        assertEquals(before, asked, "not asked once the step is done");
    }

    // ---- the rewards

    @Test
    void aRewardIsGivenOnce() throws Exception {
        JsonNode reply = claim("chest");
        assertEquals(200, reply.get("status").asInt());
        assertEquals(2000, reply.at("/payload/money").asInt());
        assertEquals(1000, reply.at("/payload/reward/money").asInt());
        assertTrue(step(reply.at("/payload/journals/0"), "chest").get("claimed").asBoolean());
        assertEquals(409, claim("chest").get("status").asInt());
        assertEquals(409, claim("summon").get("status").asInt(), "not done yet");
        assertEquals(404, claim("nothing").get("status").asInt());
        assertEquals(2000, sessions.get(PUB).user().money());
        assertTrue(sessions.get(PUB).dirty());
    }

    @Test
    void twoRequestsAtTheSameTimeGiveOneReward() throws Exception {
        journal();
        latency = Duration.ofMillis(20);
        List<Uni<Object>> together = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            together.add(endpoints.claimJournalStep().handle(mapper.readTree("{" + claimParams("chest") + "}")));
        }
        List<Integer> statuses = Uni.join().all(together).andFailFast().await().indefinitely().stream()
                .map(reply -> mapper.<JsonNode>valueToTree(reply).get("status").asInt()).sorted().toList();
        assertEquals(List.of(200, 409, 409, 409), statuses);
        assertEquals(2000, sessions.get(PUB).user().money());
    }

    @Test
    void theMineGivesWhatTheForgeAsksAndTheForgeAPotion() throws Exception {
        users.openSession(PUB, "secret").await().indefinitely();
        count(Metric.MINES, 1);
        count(Metric.FORGES, 1);
        count(Metric.NEW_CASES, 3);
        JsonNode mine = claim("mine").get("payload");
        assertEquals(11_000, mine.get("money").asInt());
        assertEquals(2, mine.at("/materials/ingot_1").asInt());
        JsonNode shield = mine.at("/reward/items/0");
        assertEquals(148, shield.get("graphics").asInt());
        assertEquals("common", shield.get("rarity").asText());
        assertTrue(shield.get("stats").isNull() || shield.get("stats").isEmpty(), "the forge must accept it");
        assertTrue(XpPotion.isPotion(lastItem(claim("forge"))));
        ItemInfo map = lastItem(claim("explore"));
        assertTrue(TreasureMaps.isMap(map));
        assertEquals("uncommon", map.rarity());
    }

    private ItemInfo lastItem(JsonNode reply) {
        assertEquals(200, reply.get("status").asInt(), reply.toString());
        List<ItemInfo> all = itemLists.get(PUB).items();
        return all.get(all.size() - 1);
    }

    @Test
    void theEndOpensOnceEverythingIsTaken() throws Exception {
        users.openSession(PUB, "secret").await().indefinitely();
        for (Metric metric : Metric.values()) {
            count(metric, 3);
        }
        assertEquals(409, claim("fin").get("status").asInt(), "the rewards are not taken yet");
        for (String id : List.of("chest", "equip", "sell", "summon", "mine", "forge", "explore", "raid", "arena")) {
            assertFalse(journal().at("/end/completed").asBoolean());
            assertEquals(200, claim(id).get("status").asInt(), id);
        }
        JsonNode journal = journal();
        assertTrue(journal.at("/end/completed").asBoolean());
        assertEquals(1, journal.get("claimable").asInt());
        assertFalse(journal.get("finished").asBoolean());
        int gems = sessions.get(PUB).user().gems();

        JsonNode end = claim("fin").get("payload");
        assertEquals(gems + 1000, end.get("gems").asInt());
        ItemInfo prize = lastItem(mapper.readTree("{\"status\":200}"));
        assertTrue(prize.equipable());
        assertTrue(List.of("rare", "epic", "legendary").contains(prize.rarity()));
        assertTrue(end.at("/journals/0/finished").asBoolean());
        assertEquals(0, end.at("/journals/0/claimable").asInt());
        assertEquals(409, claim("fin").get("status").asInt());
        assertEquals(gems + 1000, sessions.get(PUB).user().gems());
    }

    @Test
    void theEquipmentOfTheEndIsAlwaysRareAtLeast() {
        for (int i = 0; i < 300; i++) {
            ItemInfo prize = items.rollEquipments(1, JournalCatalog.CHANCES, "rare").get(0);
            assertTrue(prize.equipable() && List.of("rare", "epic", "legendary").contains(prize.rarity()));
        }
    }

    // ---- the rest

    @Test
    void theJournalIsPresentedOnce() throws Exception {
        assertFalse(journal().get("presented").asBoolean());
        JsonNode reply = call(endpoints.presentJournal(), AUTH + ",\"journal\":\"tutorial\"");
        assertTrue(reply.at("/payload/journals/0/presented").asBoolean());
        assertTrue(journal().get("presented").asBoolean());
        assertEquals(404, call(endpoints.presentJournal(), AUTH + ",\"journal\":\"other\"").get("status").asInt());
    }

    @Test
    void aStrangerIsRefused() throws Exception {
        String wrong = "\"user\":\"" + PUB + "\",\"private_key\":\"wrong\"";
        assertEquals(401, call(endpoints.getJournals(), wrong).get("status").asInt());
        assertEquals(401, call(endpoints.presentJournal(), wrong + ",\"journal\":\"tutorial\"").get("status").asInt());
        assertEquals(401, call(endpoints.claimJournalStep(), wrong + ",\"journal\":\"tutorial\",\"step\":\"chest\"")
                .get("status").asInt());
        assertEquals(400, call(endpoints.getJournals(), "").get("status").asInt());
        assertEquals(400, call(endpoints.presentJournal(), AUTH).get("status").asInt());
        assertEquals(400, call(endpoints.claimJournalStep(), AUTH + ",\"journal\":\"tutorial\"").get("status").asInt());
        assertTrue(cached.isEmpty());
    }

    @Test
    void theSynchronizationWritesTheJournalAndItIsReadBack() throws Exception {
        claim("chest");
        call(endpoints.presentJournal(), AUTH + ",\"journal\":\"tutorial\"");
        count(Metric.NEW_CASES, 2);
        assertTrue(saved.isEmpty(), "only Redis is written");
        assertTrue(cached.get(PUB).dirty());
        JsonNode before = journal();
        store.sync(PUB, USER_ID).await().indefinitely();
        assertFalse(cached.get(PUB).dirty());
        store.evict(PUB).await().indefinitely();
        assertTrue(cached.isEmpty());
        assertEquals(before, journal());
        assertEquals(409, claim("chest").get("status").asInt());
    }

    @Test
    void anotherJournalIsAnotherEntryOfTheCatalog() throws Exception {
        Journal deeds = new Journal("deeds", List.of(new Chapter("all", List.of(
                new Step("sold", Metric.SALES, 100, Reward.gems(50))))), "end", Reward.money(5));
        journal();
        store = new JournalStore(repository, cache, users, List.of(start), List.of(JournalCatalog.get("tutorial"), deeds));
        tracker = new PlayerTracker(quests, store, users);
        endpoints = endpoints();
        count(Metric.SALES, 60);
        JsonNode both = call(endpoints.getJournals(), AUTH).at("/payload/journals");
        assertEquals(2, both.size());
        assertEquals(3, both.at("/0/completed").asInt());
        assertEquals(60, step(both.get(1), "sold").get("progress").asInt());
        count(Metric.SALES, 60);
        JsonNode reply = call(endpoints.claimJournalStep(), AUTH + ",\"journal\":\"deeds\",\"step\":\"sold\"");
        assertEquals(50, reply.at("/payload/gems").asInt());
        assertTrue(reply.at("/payload/journals/1/end/completed").asBoolean());
    }
}
