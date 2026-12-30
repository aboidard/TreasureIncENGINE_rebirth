package org.bogomips.treasureInc.engine.character;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.smallrye.mutiny.Multi;
import io.smallrye.mutiny.Uni;
import org.bogomips.treasureInc.engine.character.CharacterCatalog.Info;
import org.bogomips.treasureInc.engine.character.CharacterCatalog.Rank;
import org.bogomips.treasureInc.engine.item.Equipment.Skill;
import org.bogomips.treasureInc.engine.item.ItemInfo;
import org.bogomips.treasureInc.engine.item.ItemService;
import org.bogomips.treasureInc.engine.item.ItemService.ItemList;
import org.bogomips.treasureInc.engine.item.ItemService.SellResult;
import org.bogomips.treasureInc.engine.messaging.RequestHandler;
import org.bogomips.treasureInc.engine.sync.CacheSyncService;
import org.bogomips.treasureInc.engine.tutorial.InMemoryTutorials;
import org.bogomips.treasureInc.engine.tutorial.Tutorial;
import org.bogomips.treasureInc.engine.user.UserInfo;
import org.bogomips.treasureInc.engine.user.UserService;
import org.bogomips.treasureInc.engine.user.UserService.CachedSession;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Deque;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

class RecruitEndpointsTest {

    private static final String PUB = "12345678900";
    private static final String PRIV = "secret";
    private static final int USER_ID = 1;
    private static final int GOLD = 5000;
    private static final int START_GEMS = 1500;
    // in gems
    private static final int COST = 100;
    private static final int MULTI = 10;
    private static final String PORTAL = "masterpack1";

    private final ObjectMapper mapper = new ObjectMapper();
    private final Map<String, CachedSession> sessions = new HashMap<>();
    private final Map<String, ItemList> itemLists = new HashMap<>();
    private final List<ItemInfo> dbItems = List.of(
            new ItemInfo(10, "épée terne", "d", 91, 100, "common", "t", "t", Map.of("slot", 3, "for", 4)));

    private final UserService.Repository userRepo = new UserService.Repository() {
        public Uni<UserInfo> login(String pub, String priv) {
            return authenticate(pub, priv);
        }

        public Uni<UserInfo> authenticate(String pub, String priv) {
            return Uni.createFrom().item(PUB.equals(pub) && PRIV.equals(priv)
                    ? new UserInfo(USER_ID, pub, GOLD, START_GEMS, "t", "t", "t") : null);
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
            return Uni.createFrom().item(PUB.equals(publicKey) ? new ItemList(true, dbItems) : ItemList.unknownUser());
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
            return Uni.createFrom().voidItem();
        }

        public Uni<Void> evict(String publicKey) {
            itemLists.remove(publicKey);
            return Uni.createFrom().voidItem();
        }
    };

    /**
     * The draws of the tests: each draw takes one number, the roll of the character among the weights of the portal.
     * Once the script is empty the generator is a real one.
     */
    private final Deque<Integer> script = new ArrayDeque<>();
    private final Random random = new Random(42) {
        @Override
        public int nextInt(int bound) {
            return script.isEmpty() ? super.nextInt(bound) : script.poll();
        }
    };

    private final InMemoryCrews crews = new InMemoryCrews(PUB, USER_ID);
    private final CrewStore crewStore = crews.store();
    private final UserService users = new UserService(userRepo, userCache, lock, 10000);
    private final ItemService items = new ItemService(itemRepo, itemCache, users, lock, crewStore, 181, 4, 0);
    private final CharacterService characters = new CharacterService(crewStore, items, users, lock,
            publicKey -> Uni.createFrom().item(Map.of()));
    private final RecruitService recruits = new RecruitService(crewStore, characters, users, lock, MULTI, random);
    private final InMemoryPortals portalStore = portalStore();
    private final PortalService portals = portalStore.service();
    private final RecruitEndpoints endpoints = new RecruitEndpoints(recruits, portals);

    private static InMemoryPortals portalStore() {
        InMemoryPortals store = new InMemoryPortals();
        store.database.put(PORTAL, InMemoryPortals.masterpack());
        return store;
    }
    private final CharacterEndpoints characterEndpoints = new CharacterEndpoints(characters);

    private JsonNode call(RequestHandler handler, String json) throws Exception {
        return mapper.valueToTree(handler.handle(mapper.readTree(json)).await().indefinitely());
    }

    private JsonNode recruit(String privateKey, String fields) throws Exception {
        return call(endpoints.recruit(), "{\"user\":\"" + PUB + "\",\"private_key\":\"" + privateKey + "\"" + fields + "}");
    }

    private JsonNode recruit(int count) throws Exception {
        return recruit(PRIV, ",\"portal\":\"" + PORTAL + "\",\"count\":" + count);
    }

    /** The next draw in this portal gives this character: the first roll of its share. */
    private void nextDraw(Portal portal, int num) {
        int roll = 0;
        for (Portal.Entry entry : portal.characters()) {
            if (entry.num() == num) {
                script.add(roll);
                return;
            }
            roll += entry.weight();
        }
        throw new IllegalArgumentException(num + " is not in " + portal.code());
    }

    private void nextDraw(int num) {
        nextDraw(portals.openPortal(PORTAL), num);
    }

    private int gems() {
        return sessions.get(PUB).user().gems();
    }

    // ---- catalog

    @Test
    void theCatalogHasTwentyOneCharactersOfEveryRank() {
        assertEquals(21, CharacterCatalog.all().size());
        Set<String> names = new HashSet<>();
        Map<Rank, Integer> byRank = new EnumMap<>(Rank.class);
        for (Info c : CharacterCatalog.all()) {
            assertTrue(names.add(c.name()), "duplicate name " + c.name());
            byRank.merge(c.rank(), 1, Integer::sum);
        }
        assertEquals(Rank.values().length, byRank.size(), "every rank can be drawn: " + byRank);
        assertNull(CharacterCatalog.get(0));
        assertNull(CharacterCatalog.get(22));
        assertEquals("Kentucky Johanes", CharacterCatalog.get(1).name());
    }

    @Test
    void aRarerCharacterHasMoreSkillsOfItsOwn() {
        for (Info c : CharacterCatalog.defaults()) {
            // none for a D or a C, then 1 for a B up to 5 for a SSS
            assertEquals(Math.max(0, c.rank().ordinal() - 1), c.skills().size(), c.name());
            assertEquals(c.skills().size(), new HashSet<>(c.skills()).size(), c.name() + " has the same skill twice");
            assertTrue(c.skills().stream().noneMatch(s -> s.type() == Skill.Type.OTHER),
                    c.name() + " only has fight skills");
            assertEquals(c.skillIds(), c.toMap().get("skills"));
            assertTrue(c.agility() >= 1, c.name() + " has some agility");
        }
        assertEquals(List.of("war_cry_1"), CharacterCatalog.get(11).skillIds());
    }

    @Test
    void aStrongerRankIsRarerAndStronger() {
        Rank[] ranks = Rank.values();
        for (int i = 1; i < ranks.length; i++) {
            assertTrue(ranks[i].weight() < ranks[i - 1].weight(), ranks[i] + " must be rarer than " + ranks[i - 1]);
            int rank = i;
            int weakest = CharacterCatalog.all().stream().filter(c -> c.rank() == ranks[rank])
                    .mapToInt(c -> c.strength() + c.constitution() + c.agility() + c.luck()).min().orElseThrow();
            int strongestBelow = CharacterCatalog.all().stream().filter(c -> c.rank() == ranks[rank - 1])
                    .mapToInt(c -> c.strength() + c.constitution() + c.agility() + c.luck()).max().orElseThrow();
            assertTrue(weakest > strongestBelow, ranks[i] + " must be stronger than " + ranks[i - 1]);
        }
    }

    @Test
    void theUsualRatesOfTheRanksAddUpTo100() {
        assertEquals(1000, Rank.TOTAL_WEIGHT);
        assertEquals(0.1, Rank.SSS.percent(), 1e-9);
        assertEquals(40.0, Rank.D.percent(), 1e-9);
    }

    @Test
    void everyRollGivesACharacterByItsWeight() {
        Portal portal = InMemoryPortals.masterpack();
        assertEquals(Portal.TOTAL_WEIGHT, portal.totalWeight());
        Map<Integer, Integer> rolls = new HashMap<>();
        for (int roll = 0; roll < Portal.TOTAL_WEIGHT; roll++) {
            rolls.merge(portal.draw(roll).num(), 1, Integer::sum);
        }
        for (Portal.Entry entry : portal.characters()) {
            assertEquals(entry.weight(), rolls.get(entry.num()), "rolls of " + entry.num());
        }
        assertEquals(100, rolls.get(20), "Malphas, the only SSS: 0.1 %");
        assertEquals(8000, rolls.get(2), "a D: 40 % shared by 5");
        assertThrows(IllegalArgumentException.class, () -> portal.draw(Portal.TOTAL_WEIGHT));
    }

    @Test
    void theRatesOfMasterpackAreThoseOfItsScript() throws Exception {
        String sql = java.nio.file.Files.readString(java.nio.file.Path.of("src/main/resources/db/migration/V011__portals.sql"));
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\('masterpack1', (\\d+), (\\d+)\\)").matcher(sql);
        Map<Integer, Integer> inScript = new HashMap<>();
        while (m.find()) {
            inScript.put(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)));
        }
        Map<Integer, Integer> expected = new HashMap<>();
        InMemoryPortals.masterpack().characters().forEach(e -> expected.put(e.num(), e.weight()));
        assertEquals(expected, inScript);
    }

    // ---- tutorialRecruit

    private final InMemoryTutorials tutorialSteps = new InMemoryTutorials();

    private JsonNode tutorialRecruit() throws Exception {
        endpoints.users = users;
        endpoints.tutorials = tutorialSteps.service();
        return call(endpoints.tutorialRecruit(), "{\"user\":\"" + PUB + "\",\"private_key\":\"" + PRIV
                + "\",\"portal\":\"" + PORTAL + "\"}");
    }

    @Test
    void theSummonOfTheTutorialCostsWhatTheTrinketsSellForAndIsMadeOnce() throws Exception {
        tutorialSteps.steps.put(USER_ID, Tutorial.SUMMON);
        sessions.put(PUB, new CachedSession(new UserInfo(USER_ID, PUB, 8000, START_GEMS, "t", "t", "t"), "old",
                CachedSession.hashKey(PRIV)));

        JsonNode r = tutorialRecruit();
        assertEquals(200, r.get("status").asInt());
        assertEquals("money", r.at("/payload/currency").asText(), "paid in gold, whatever the portal");
        assertEquals(8000 - Tutorial.recruitCost(), r.at("/payload/money").asInt());
        assertEquals(START_GEMS, sessions.get(PUB).user().gems());
        assertEquals(1, r.at("/payload/draws").size());
        assertEquals(Tutorial.FAREWELL, tutorialSteps.steps.get(USER_ID));

        assertEquals(409, tutorialRecruit().get("status").asInt(), "only once");
    }

    @Test
    void theStepComesBackWhenTheSummonOfTheTutorialCannotBePaid() throws Exception {
        tutorialSteps.steps.put(USER_ID, Tutorial.SUMMON);

        JsonNode r = tutorialRecruit();
        assertEquals(402, r.get("status").asInt(), GOLD + " gold is not enough");
        assertEquals(Tutorial.SUMMON, tutorialSteps.steps.get(USER_ID), "the player may try again after the sale");
    }

    @Test
    void aSummonOfTheTutorialThatFailsOncePaidIsNotPaidTwice() throws Exception {
        tutorialSteps.steps.put(USER_ID, Tutorial.SUMMON);
        sessions.put(PUB, new CachedSession(new UserInfo(USER_ID, PUB, 20000, START_GEMS, "t", "t", "t"), "old",
                CachedSession.hashKey(PRIV)));
        RecruitEndpoints failing = new RecruitEndpoints(new RecruitService(crewStore, characters, users, lock, MULTI,
                random, (publicKey, amounts) -> Uni.createFrom().failure(new IllegalStateException("quests"))),
                portals);
        failing.users = users;
        failing.tutorials = tutorialSteps.service();

        assertThrows(IllegalStateException.class, () -> call(failing.tutorialRecruit(), "{\"user\":\"" + PUB
                + "\",\"private_key\":\"" + PRIV + "\",\"portal\":\"" + PORTAL + "\"}"));
        assertEquals(Tutorial.FAREWELL, tutorialSteps.steps.get(USER_ID));
        assertEquals(409, tutorialRecruit().get("status").asInt());
        assertEquals(20000 - Tutorial.recruitCost(), sessions.get(PUB).user().money(), "debited once");
    }

    @Test
    void anOlderAccountHasNoSummonOfTheTutorial() throws Exception {
        assertEquals(409, tutorialRecruit().get("status").asInt());
    }

    // ---- getPortals

    @Test
    void thePortalsAreDescribedWithTheirRatesAndCharacters() throws Exception {
        JsonNode r = call(endpoints.getPortals(), "{}");
        assertEquals(200, r.get("status").asInt());
        JsonNode portals = r.at("/payload/portals");
        assertEquals(1, portals.size());
        JsonNode portal = portals.get(0);
        assertEquals(PORTAL, portal.get("id").asText());
        assertEquals("Masterpack vol. 1", portal.get("name").asText());
        assertEquals(COST, portal.get("cost").asInt());
        assertEquals("gems", portal.get("currency").asText());
        assertEquals(MULTI, portal.get("multi").asInt());
        assertTrue(portal.get("image").isNull(), "the animated rings");
        assertEquals(20, portal.get("characters").size());
        assertEquals("SSS", portal.at("/characters/19/rank").asText());
        assertEquals(22, portal.at("/characters/19/stats/for").asInt());
        assertEquals(0.1, portal.at("/characters/19/rate").asDouble(), 1e-9);
        assertEquals(4.25, portal.at("/characters/10/rate").asDouble(), 1e-9);

        JsonNode rates = portal.get("rates");
        assertEquals(7, rates.size());
        assertEquals("SSS", rates.at("/0/rank").asText());
        assertEquals(0.1, rates.at("/0/percent").asDouble(), 1e-9);
        assertEquals("D", rates.at("/6/rank").asText());
        double total = 0;
        for (JsonNode rate : rates) {
            total += rate.get("percent").asDouble();
        }
        assertEquals(100.0, total, 1e-9);
    }

    // ---- recruit

    @Test
    void aNewCharacterJoinsTheCrew() throws Exception {
        nextDraw(20);
        JsonNode r = recruit(1);
        assertEquals(200, r.get("status").asInt());
        JsonNode draws = r.at("/payload/draws");
        assertEquals(1, draws.size());
        assertEquals(20, draws.at("/0/num").asInt());
        assertEquals("Malphas le Cornu", draws.at("/0/name").asText());
        assertEquals("SSS", draws.at("/0/rank").asText());
        assertTrue(draws.at("/0/isNew").asBoolean());
        assertEquals(1, draws.at("/0/copies").asInt());

        assertEquals("gems", r.at("/payload/currency").asText());
        assertEquals(START_GEMS - COST, r.at("/payload/gems").asInt());
        assertTrue(r.at("/payload/money").isMissingNode());
        assertEquals(START_GEMS - COST, gems());
        assertEquals(GOLD, sessions.get(PUB).user().money(), "this portal is paid in gems, not in gold");

        JsonNode list = r.at("/payload/characters");
        assertEquals(4, list.size());
        assertEquals(20, list.at("/3/num").asInt());
        assertEquals("SSS", list.at("/3/rank").asText());
        assertTrue(list.at("/3/equipment").isEmpty());
        assertTrue(list.at("/3/expeditionId").isNull());

        assertTrue(crews.cache.get(PUB).owns(20));
        assertTrue(crews.cache.get(PUB).dirty());
        assertTrue(sessions.get(PUB).dirty(), "the next synchronization must write the character");
        assertFalse(crews.database.get(PUB).containsKey(20), "only Redis is written");
    }

    @Test
    void aCharacterTheUserAlreadyHasIsADuplicate() throws Exception {
        // the characters of rank D are 2, 3, 4, 5 and 6: the first one is a character every user starts with
        nextDraw(2);
        JsonNode r = recruit(1);
        assertEquals(200, r.get("status").asInt());
        assertEquals(2, r.at("/payload/draws/0/num").asInt());
        assertFalse(r.at("/payload/draws/0/isNew").asBoolean());
        assertEquals(2, r.at("/payload/draws/0/copies").asInt());
        assertEquals(3, r.at("/payload/characters").size(), "no character was added");
        assertEquals(2, r.at("/payload/characters/1/copies").asInt());
        assertEquals(1, r.at("/payload/characters/0/copies").asInt());
        assertEquals(START_GEMS - COST, gems(), "a duplicate is paid too");
        assertEquals(1, r.at("/payload/draws/0/duplicates").asInt());
        assertEquals(0, r.at("/payload/draws/0/tiersReached").size(), "a D reaches its first tier at 10 duplicates");
    }

    @Test
    void aDuplicateThatReachesATierSaysWhatItGave() throws Exception {
        // Malphas (SSS): +2 % at 1 duplicate, thorns at 2, +3 % at 3
        nextDraw(20);
        nextDraw(20);
        nextDraw(20);
        nextDraw(20);
        JsonNode draws = recruit(MULTI).at("/payload/draws");
        assertTrue(draws.at("/0/isNew").asBoolean());
        assertEquals(0, draws.at("/0/tiersReached").size(), "the first copy is no duplicate");
        assertEquals(1, draws.at("/1/duplicates").asInt());
        assertEquals(2.0, draws.at("/1/tiersReached/0/statsPercent").asDouble());
        assertEquals("thorns_1", draws.at("/2/tiersReached/0/skill").asText());
        assertEquals(3.0, draws.at("/3/tiersReached/0/statsPercent").asDouble());
        assertEquals(5.0, draws.at("/3/statsPercent").asDouble(), 1e-9);

        JsonNode malphas = null;
        for (JsonNode c : call(characterEndpoints.getCharacters(),
                "{\"user\":\"" + PUB + "\",\"private_key\":\"" + PRIV + "\"}").at("/payload/characters")) {
            if (c.get("num").asInt() == 20) {
                malphas = c;
            }
        }
        assertNotNull(malphas);
        assertEquals(3, malphas.get("duplicates").asInt());
        assertEquals(5.0, malphas.get("statsPercent").asDouble(), 1e-9);
        // 22, 22, 18, 26 at level 1, +5 %
        assertEquals(Map.of("for", 23, "con", 23, "agi", 19, "luk", 27),
                mapper.convertValue(malphas.get("stats"), Map.class));
        assertTrue(malphas.get("skills").toString().contains("thorns"), "its duplicates gave it thorns");
        assertFalse(malphas.get("skills").toString().contains("berserk"), "berserk takes 4 duplicates");
    }

    @Test
    void tenDrawsAreMadeAtOnce() throws Exception {
        nextDraw(18);
        nextDraw(18);
        nextDraw(4);
        JsonNode r = recruit(MULTI);
        assertEquals(200, r.get("status").asInt());
        JsonNode draws = r.at("/payload/draws");
        assertEquals(MULTI, draws.size());
        assertEquals(18, draws.at("/0/num").asInt());
        assertTrue(draws.at("/0/isNew").asBoolean());
        assertEquals(18, draws.at("/1/num").asInt(), "the same character twice in the same request");
        assertFalse(draws.at("/1/isNew").asBoolean());
        assertEquals(2, draws.at("/1/copies").asInt());
        assertEquals(4, draws.at("/2/num").asInt());
        assertEquals(START_GEMS - MULTI * COST, gems());

        Set<Integer> owned = new HashSet<>();
        r.at("/payload/characters").forEach(c -> owned.add(c.get("num").asInt()));
        Set<Integer> expected = new HashSet<>(Set.of(1, 2, 3));
        draws.forEach(d -> expected.add(d.get("num").asInt()));
        assertEquals(expected, owned);
        assertEquals(owned, crews.cache.get(PUB).characters().keySet());
    }

    @Test
    void nothingIsDrawnWithoutEnoughGems() throws Exception {
        assertEquals(200, recruit(MULTI).get("status").asInt());
        int left = gems();
        assertEquals(START_GEMS - MULTI * COST, left);
        Map<Integer, Map<Integer, Integer>> before = crews.cache.get(PUB).characters();

        JsonNode r = recruit(MULTI);
        assertEquals(402, r.get("status").asInt());
        assertEquals(left, r.at("/payload/gems").asInt());
        assertEquals(left, gems());
        assertEquals(before, crews.cache.get(PUB).characters());
        assertEquals(200, recruit(1).get("status").asInt(), "one draw is still affordable");
    }

    @Test
    void recruitChecksItsParameters() throws Exception {
        assertEquals(401, recruit("bad", ",\"portal\":\"" + PORTAL + "\",\"count\":1").get("status").asInt());
        assertEquals(400, recruit(PRIV, ",\"count\":1").get("status").asInt(), "a portal is needed");
        assertEquals(404, recruit(PRIV, ",\"portal\":\"nope\",\"count\":1").get("status").asInt());
        assertEquals(400, recruit(0).get("status").asInt());
        assertEquals(400, recruit(5).get("status").asInt(), "one draw or ten, nothing else");
        assertEquals(400, recruit(-1).get("status").asInt());
        assertEquals(400, recruit(PRIV, ",\"portal\":\"" + PORTAL + "\",\"count\":\"1\"").get("status").asInt());
        assertEquals(400, call(endpoints.recruit(), "{\"user\":\"" + PUB + "\",\"portal\":\"" + PORTAL + "\"}")
                .get("status").asInt());
        assertTrue(sessions.isEmpty() || gems() == START_GEMS, "nothing was paid");

        assertEquals(200, recruit(PRIV, ",\"portal\":\"" + PORTAL + "\"").get("status").asInt(), "one draw by default");
        assertEquals(START_GEMS - COST, gems());
    }

    // ---- portals changed from Maestro

    private Portal savePortal(String json) throws Exception {
        return portals.save(Portal.parse(mapper.readTree(json))).await().indefinitely();
    }

    @Test
    void aPortalPaidInGoldTakesGoldAndOnlyGivesItsCharacters() throws Exception {
        Portal gold = savePortal("{\"code\":\"or\",\"name\":\"Portail d'or\",\"image\":\"https://x/or.png\",\"cost\":600,"
                + "\"currency\":\"money\",\"sortOrder\":-1,\"characters\":[{\"num\":18,\"rate\":10},{\"num\":4,\"rate\":90}]}");
        JsonNode listed = call(endpoints.getPortals(), "{}").at("/payload/portals");
        assertEquals(2, listed.size());
        assertEquals("or", listed.at("/0/id").asText(), "listed by sortOrder");
        assertEquals("money", listed.at("/0/currency").asText());
        assertEquals("https://x/or.png", listed.at("/0/image").asText());
        assertEquals(2, listed.at("/0/rates").size(), "only its ranks: S then D");
        assertEquals("S", listed.at("/0/rates/0/rank").asText());
        assertEquals(10.0, listed.at("/0/rates/0/percent").asDouble(), 1e-9);

        nextDraw(gold, 18);
        JsonNode r = recruit(PRIV, ",\"portal\":\"or\",\"count\":1");
        assertEquals(200, r.get("status").asInt());
        assertEquals(18, r.at("/payload/draws/0/num").asInt());
        assertEquals("money", r.at("/payload/currency").asText());
        assertEquals(GOLD - 600, r.at("/payload/money").asInt());
        assertEquals(GOLD - 600, sessions.get(PUB).user().money());
        assertEquals(START_GEMS, gems(), "no gem was spent");

        Set<Integer> drawn = new HashSet<>();
        for (int i = 0; i < 5; i++) {
            recruit(PRIV, ",\"portal\":\"or\",\"count\":1").at("/payload/draws").forEach(d -> drawn.add(d.get("num").asInt()));
        }
        assertTrue(Set.of(4, 18).containsAll(drawn), "only the characters of the portal: " + drawn);

        JsonNode poor = recruit(PRIV, ",\"portal\":\"or\",\"count\":" + MULTI);
        assertEquals(402, poor.get("status").asInt(), "10 x 600 is more gold than left");
        assertEquals("money", poor.at("/payload/currency").asText());
        assertEquals(GOLD - 6 * 600, poor.at("/payload/money").asInt());
    }

    @Test
    void aDisabledPortalIsNeitherListedNorSummoned() throws Exception {
        savePortal("{\"code\":\"masterpack1\",\"name\":\"Masterpack vol. 1\",\"cost\":100,\"enabled\":false,"
                + "\"characters\":[{\"num\":1,\"rate\":100}]}");
        assertEquals(0, call(endpoints.getPortals(), "{}").at("/payload/portals").size());
        assertEquals(404, recruit(1).get("status").asInt());
        assertTrue(sessions.isEmpty(), "nothing was paid");
        assertFalse(portalStore.database.get(PORTAL).enabled(), "written to the database at once");
    }

    // ---- with the rest of the characters

    @Test
    void onlyACharacterOfTheCrewCanBeEquipped() throws Exception {
        String equip = "{\"user\":\"" + PUB + "\",\"private_key\":\"" + PRIV + "\",\"character\":20,\"slot\":3,\"item\":10}";
        assertEquals(404, call(characterEndpoints.equipItem(), equip).get("status").asInt(), "not recruited yet");

        nextDraw(20);
        recruit(1);
        JsonNode r = call(characterEndpoints.equipItem(), equip);
        assertEquals(200, r.get("status").asInt());
        assertEquals(10, r.at("/payload/characters/3/equipment/3/id").asInt());
    }

    @Test
    void theSynchronizationWritesTheRecruitsToTheDatabase() throws Exception {
        nextDraw(20);
        nextDraw(20);
        recruit(1);
        recruit(1);
        CacheSyncService sync = new CacheSyncService(userCache, itemCache, userRepo, itemRepo, lock, crewStore,
                Duration.ofMinutes(3), Duration.ofHours(1));
        // idle for long enough: written, then dropped from Redis
        sync.syncDue(Instant.now().plus(Duration.ofHours(2))).await().indefinitely();

        assertEquals(Set.of(1, 2, 3, 20), crews.database.get(PUB).keySet());
        assertEquals(2, crews.copies.get(PUB).get(20));
        assertTrue(crews.cache.isEmpty());

        // read again from the database at the next request
        JsonNode list = call(characterEndpoints.getCharacters(),
                "{\"user\":\"" + PUB + "\",\"private_key\":\"" + PRIV + "\"}").at("/payload/characters");
        assertEquals(4, list.size());
        assertEquals(20, list.at("/3/num").asInt());
        assertEquals(2, list.at("/3/copies").asInt());
    }
}
