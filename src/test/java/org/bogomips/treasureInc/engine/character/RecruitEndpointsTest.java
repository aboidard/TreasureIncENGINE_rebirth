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

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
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
        return portals.save(Portal.parse(mapper.readTree(json), null)).await().indefinitely();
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

    // ---- the guarantee

    /** A portal in gems with 3 % of SS or better: the count of its guarantee, its tokens, its characters at will. */
    private Portal pityPortal(int draws, int tokens) throws Exception {
        return savePortal("{\"code\":\"pacte\",\"name\":\"Le Pacte\",\"cost\":0,\"pityRank\":\"SS\",\"pityDraws\":" + draws
                + ",\"tokens\":" + tokens + ",\"characters\":[{\"num\":2,\"rate\":90},{\"num\":18,\"rate\":7},"
                + "{\"num\":19,\"rate\":2},{\"num\":20,\"rate\":1}]}");
    }

    private JsonNode summon(int count) throws Exception {
        return recruit(PRIV, ",\"portal\":\"pacte\",\"count\":" + count).get("payload");
    }

    private void unlucky(Portal portal, int draws) {
        for (int i = 0; i < draws; i++) {
            nextDraw(portal, 2);
        }
    }

    @Test
    void theEightiethDrawWithoutASsGivesOne() throws Exception {
        Portal portal = pityPortal(80, 0);
        unlucky(portal, 79);
        JsonNode r = null;
        for (int i = 0; i < 7; i++) {
            r = summon(MULTI);
        }
        for (int i = 0; i < 9; i++) {
            r = summon(1);
        }
        assertEquals(79, r.get("pity").asInt());
        assertFalse(r.at("/draws/0/guaranteed").asBoolean(true));

        // the rolls of the guarantee are among 2 % + 1 %: the last one is Malphas, the first one the Baron
        script.add(2999);
        r = summon(1);
        assertEquals(20, r.at("/draws/0/num").asInt());
        assertTrue(r.at("/draws/0/guaranteed").asBoolean());
        assertEquals(0, r.get("pity").asInt(), "it starts again");
        assertEquals(0, crews.cache.get(PUB).summons().pity("pacte"));
        assertEquals(3000, portal.guaranteedWeight());
        assertEquals(19, portal.drawGuaranteed(1999).num());
        assertEquals(20, portal.drawGuaranteed(2000).num());
    }

    @Test
    void theGuaranteeFallsInTheMiddleOfTenDraws() throws Exception {
        Portal portal = pityPortal(14, 0);
        unlucky(portal, 13);
        script.add(0);
        unlucky(portal, 6);
        assertEquals(10, summon(MULTI).get("pity").asInt());
        JsonNode r = summon(MULTI);
        for (int i = 0; i < MULTI; i++) {
            assertEquals(i == 3, r.at("/draws/" + i + "/guaranteed").asBoolean(), "draw " + i);
        }
        assertEquals(19, r.at("/draws/3/num").asInt());
        assertEquals(6, r.get("pity").asInt(), "the next ones count for the next guarantee");
    }

    @Test
    void aLuckySsStartsTheCountAgainAndAnSDoesNot() throws Exception {
        Portal portal = pityPortal(80, 0);
        unlucky(portal, 4);
        nextDraw(portal, 18);
        for (int i = 0; i < 5; i++) {
            summon(1);
        }
        assertEquals(5, crews.cache.get(PUB).summons().pity("pacte"));
        nextDraw(portal, 20);
        JsonNode r = summon(1);
        assertEquals(0, r.get("pity").asInt());
        assertFalse(r.at("/draws/0/guaranteed").asBoolean(), "luck, not the guarantee");
    }

    @Test
    void aThresholdLoweredBelowTheCountGuaranteesTheNextDraw() throws Exception {
        unlucky(pityPortal(80, 0), 50);
        for (int i = 0; i < 5; i++) {
            summon(MULTI);
        }
        pityPortal(30, 0);
        script.add(0);
        assertTrue(summon(1).at("/draws/0/guaranteed").asBoolean());
    }

    @Test
    void eachPortalHasItsOwnCountKeptWhileItIsClosed() throws Exception {
        Portal portal = pityPortal(80, 0);
        unlucky(portal, 3);
        for (int i = 0; i < 3; i++) {
            summon(1);
        }
        nextDraw(2);
        assertEquals(0, recruit(1).at("/payload/pity").asInt(), "no guarantee in the other portal: nothing is counted");
        assertEquals(Map.of("pacte", 3), crews.cache.get(PUB).summons().pity());
        portals.delete("pacte").await().indefinitely();
        nextDraw(2);
        recruit(1);
        portal = pityPortal(80, 0);
        unlucky(portal, 1);
        assertEquals(4, summon(1).get("pity").asInt());
    }

    @Test
    void theSummonOfTheTutorialCountsAndBringsTokens() throws Exception {
        savePortal("{\"code\":\"masterpack1\",\"name\":\"M\",\"cost\":100,\"pityRank\":\"SS\",\"pityDraws\":300,\"tokens\":1,"
                + "\"characters\":[{\"num\":2,\"rate\":99.5},{\"num\":19,\"rate\":0.5}]}");
        tutorialSteps.steps.put(USER_ID, Tutorial.SUMMON);
        sessions.put(PUB, new CachedSession(new UserInfo(USER_ID, PUB, 8000, START_GEMS, "t", "t", "t"), "old",
                CachedSession.hashKey(PRIV)));
        script.add(0);
        JsonNode r = tutorialRecruit().get("payload");
        assertEquals(1, r.get("pity").asInt());
        assertEquals(1, r.get("tokens").asInt());
        assertEquals(1, r.get("tokensEarned").asInt());
    }

    /** The share of SS or better over many draws, the guarantee included, in percent. */
    private double measured(double rate, int threshold) throws Exception {
        savePortal("{\"code\":\"pacte\",\"name\":\"P\",\"cost\":0,\"pityRank\":\"SS\",\"pityDraws\":" + threshold
                + ",\"characters\":[{\"num\":2,\"rate\":" + (100 - rate) + "},{\"num\":19,\"rate\":" + rate + "}]}");
        Portal portal = portals.openPortal("pacte");
        int draws = 2_000_000;
        int got = 0;
        int since = 0;
        int longest = 0;
        // 1000 draws at once rather than 10: the same code, fewer replies to build
        RecruitService many = new RecruitService(crewStore, characters, users, lock, 1000, random);
        for (int i = 0; i < draws; i += 1000) {
            for (RecruitService.Draw d : many.recruit(PUB, PRIV, portal, 1000).await().indefinitely().draws()) {
                since++;
                longest = Math.max(longest, since);
                if (d.character().rank() == Rank.SS) {
                    got++;
                    since = 0;
                }
            }
        }
        assertEquals(threshold, longest, "never later than the threshold");
        return got * 100.0 / draws;
    }

    @Test
    void theRealChancesAreThoseOfTheSpecification() throws Exception {
        assertEquals(3.29, measured(3, 80), 0.06);
        assertEquals(0.64, measured(0.5, 300), 0.03);
    }

    @Test
    void thePortalsTellTheirGuaranteeAndTheirTokens() throws Exception {
        pityPortal(80, 10);
        JsonNode list = call(endpoints.getPortals(), "{}").at("/payload/portals");
        assertTrue(list.at("/0/pity").isNull(), "none in the masterpack");
        assertEquals(0, list.at("/0/tokens").asInt());
        assertEquals("SS", list.at("/1/pity/rank").asText());
        assertEquals(80, list.at("/1/pity/draws").asInt());
        assertEquals(10, list.at("/1/tokens").asInt());
    }

    // ---- the tokens

    private static final Instant NOW = Instant.parse("2027-01-15T12:00:00Z");
    private final SummonEndpoints summons = new SummonEndpoints(new SummonService(crewStore, characters, users, lock,
            portals, prices(Map.of("A", 200, "S", 500, "SS", 1000, "SSS", 2000)), Clock.fixed(NOW, ZoneOffset.UTC)));

    private JsonNode getSummons() throws Exception {
        return call(summons.getSummons(), "{\"user\":\"" + PUB + "\",\"private_key\":\"" + PRIV + "\"}").get("payload");
    }

    private JsonNode exchange(int num, int copies) throws Exception {
        return call(summons.exchangeCharacter(), "{\"user\":\"" + PUB + "\",\"private_key\":\"" + PRIV + "\",\"num\":" + num
                + ",\"copies\":" + copies + "}");
    }

    /** The user as the database has it, with these tokens. */
    private void tokens(int tokens, Map<String, Integer> pity) {
        crews.cache.clear();
        crews.summons.put(PUB, new CrewStore.Summons(tokens, pity));
    }

    @Test
    void theDrawsBringTheTokensOfTheirPortal() throws Exception {
        unlucky(pityPortal(80, 10), 11);
        assertEquals(10, summon(1).get("tokens").asInt());
        JsonNode r = summon(MULTI);
        assertEquals(110, r.get("tokens").asInt());
        assertEquals(100, r.get("tokensEarned").asInt());
        nextDraw(2);
        r = recruit(1).get("payload");
        assertEquals(110, r.get("tokens").asInt(), "one balance for every portal");
        assertEquals(0, r.get("tokensEarned").asInt(), "the masterpack brings none");
        assertEquals(110, getSummons().get("tokens").asInt());
        assertEquals(11, getSummons().at("/pity/pacte").asInt());
    }

    @Test
    void aCharacterIsBoughtWithTokens() throws Exception {
        tokens(2500, Map.of("pacte", 12));
        List<String> offered = new java.util.ArrayList<>();
        getSummons().get("characters").forEach(c -> offered.add(c.get("num").asInt() + " " + c.get("rank").asText()
                + " " + c.get("price").asInt() + " " + c.get("copies").asInt() + "/" + c.get("maxCopies").asInt()));
        assertEquals(List.of("15 A 200 0/25", "16 A 200 0/25", "17 A 200 0/25", "18 S 500 0/11", "19 SS 1000 0/5",
                "20 SSS 2000 0/5"), offered, "from A up, once each");

        JsonNode r = exchange(20, 0);
        assertEquals(200, r.get("status").asInt(), r.toString());
        r = r.get("payload");
        assertEquals(20, r.at("/draw/num").asInt());
        assertTrue(r.at("/draw/isNew").asBoolean());
        assertFalse(r.at("/draw/guaranteed").asBoolean());
        assertEquals(2000, r.get("price").asInt());
        assertEquals(500, r.get("tokens").asInt());
        assertEquals(500, r.at("/summons/tokens").asInt());
        assertEquals(4, r.get("characters").size());
        assertEquals(12, r.at("/summons/pity/pacte").asInt(), "no draw: the guarantee stays where it was");
        assertEquals(START_GEMS, gems());
        assertTrue(sessions.get(PUB).dirty(), "the next synchronization must write it");
    }

    @Test
    void anOrderSentTwiceIsPaidOnce() throws Exception {
        tokens(4000, Map.of());
        assertEquals(200, exchange(19, 0).get("status").asInt());
        JsonNode again = exchange(19, 0);
        assertEquals(409, again.get("status").asInt());
        assertEquals(3000, again.at("/payload/tokens").asInt());
        assertEquals(1, crews.cache.get(PUB).copies(19));

        JsonNode duplicate = exchange(19, 1);
        assertEquals(200, duplicate.get("status").asInt(), "a duplicate on purpose");
        assertFalse(duplicate.at("/payload/draw/isNew").asBoolean());
        assertEquals(1, duplicate.at("/payload/draw/duplicates").asInt());
        assertEquals(1, duplicate.at("/payload/draw/tiersReached").size(), "it counts for its tiers");
        assertEquals(2000, duplicate.at("/payload/tokens").asInt());
    }

    @Test
    void nothingIsBoughtWithoutEnoughTokens() throws Exception {
        tokens(999, Map.of());
        JsonNode r = exchange(19, 0);
        assertEquals(402, r.get("status").asInt());
        assertEquals(1000, r.at("/payload/price").asInt());
        assertEquals(999, r.at("/payload/tokens").asInt());
        assertFalse(crews.cache.get(PUB).owns(19));
        assertEquals(999, crews.cache.get(PUB).summons().tokens());
    }

    @Test
    void aCharacterWithEveryTierIsNotBoughtAnyMore() throws Exception {
        tokens(20000, Map.of());
        for (int copies = 0; copies < 5; copies++) {
            assertEquals(200, exchange(20, copies).get("status").asInt(), copies + " copies");
        }
        assertEquals(410, exchange(20, 5).get("status").asInt());
        assertEquals(10000, crews.cache.get(PUB).summons().tokens());
        assertEquals(5, crews.cache.get(PUB).copies(20));
    }

    @Test
    void aCharacterEntersTheExchangeAtItsDate() throws Exception {
        tokens(10000, Map.of());
        String corvina = "{\"code\":\"corbeau\",\"name\":\"C\",\"cost\":100,\"characters\":[{\"num\":2,\"rate\":97},"
                + "{\"num\":21,\"rate\":3,\"exchangeFrom\":\"%s\"}]}";
        savePortal(corvina.formatted("2027-01-15T12:00:01Z"));
        assertEquals(404, exchange(21, 0).get("status").asInt(), "one second too early");
        assertEquals(404, exchange(2, 1).get("status").asInt(), "a D has no price");
        assertEquals(404, exchange(99, 0).get("status").asInt());

        // another open portal without a date is enough
        savePortal("{\"code\":\"autre\",\"name\":\"A\",\"cost\":100,\"characters\":[{\"num\":21,\"rate\":100}]}");
        assertEquals(200, exchange(21, 0).get("status").asInt());
        portals.delete("autre").await().indefinitely();
        assertEquals(404, exchange(21, 1).get("status").asInt());

        savePortal(corvina.formatted("2027-01-15T12:00:00Z"));
        assertEquals(200, exchange(21, 1).get("status").asInt());
        savePortal(corvina.formatted("2027-01-15T12:00:00Z").replace("\"cost\"", "\"enabled\":false,\"cost\""));
        assertEquals(404, exchange(21, 2).get("status").asInt(), "the portal is closed");
        assertEquals(8000, crews.cache.get(PUB).summons().tokens());
    }

    @Test
    void theExchangeChecksItsParameters() throws Exception {
        assertEquals(400, exchange(0, 0).get("status").asInt());
        assertEquals(400, exchange(20, -1).get("status").asInt());
        assertEquals(400, call(summons.exchangeCharacter(), "{\"user\":\"" + PUB + "\",\"private_key\":\"" + PRIV
                + "\",\"num\":20}").get("status").asInt(), "the copies are needed");
        assertEquals(400, call(summons.getSummons(), "{}").get("status").asInt());
        assertEquals(401, call(summons.getSummons(), "{\"user\":\"" + PUB + "\",\"private_key\":\"bad\"}")
                .get("status").asInt());
        assertEquals(401, call(summons.exchangeCharacter(), "{\"user\":\"" + PUB
                + "\",\"private_key\":\"bad\",\"num\":20,\"copies\":0}").get("status").asInt());
    }

    @Test
    void anExchangeCountsForNoQuest() throws Exception {
        tokens(2000, Map.of());
        List<Map<?, ?>> counted = new java.util.ArrayList<>();
        CharacterService tracked = new CharacterService(crewStore, items, users, lock,
                publicKey -> Uni.createFrom().item(Map.of()), (publicKey, amounts) -> {
            counted.add(amounts);
            return Uni.createFrom().voidItem();
        });
        SummonService service = new SummonService(crewStore, tracked, users, lock, portals, prices(Map.of("SSS", 2000)),
                "Europe/Paris");
        assertEquals(SummonService.Status.OK, service.exchange(PUB, PRIV, 20, 0).await().indefinitely().status());
        assertTrue(counted.isEmpty());
    }

    // ---- the daily discount

    /** The time of the discounts, in Paris: 2027-01-15 at 23:30. */
    private Instant time = Instant.parse("2027-01-15T22:30:00Z");
    private final Clock paris = new Clock() {
        public java.time.ZoneId getZone() {
            return java.time.ZoneId.of("Europe/Paris");
        }

        public Clock withZone(java.time.ZoneId zone) {
            throw new UnsupportedOperationException();
        }

        public Instant instant() {
            return time;
        }
    };
    private final RecruitEndpoints daily = new RecruitEndpoints(new RecruitService(crewStore, characters, users, lock, MULTI,
            random, org.bogomips.treasureInc.engine.quest.QuestTracker.NONE, paris), portals);
    private final SummonEndpoints dailySummons = new SummonEndpoints(new SummonService(crewStore, characters, users, lock,
            portals, prices(Map.of("SSS", 2000)), paris));

    private static String discountPortal(String code, int cost, String more) {
        return "{\"code\":\"" + code + "\",\"name\":\"P\",\"cost\":" + cost + more
                + ",\"characters\":[{\"num\":2,\"rate\":99},{\"num\":19,\"rate\":1}]}";
    }

    private JsonNode discounted(String portal, String fields) throws Exception {
        return call(daily.recruit(), "{\"user\":\"" + PUB + "\",\"private_key\":\"" + PRIV + "\",\"portal\":\"" + portal
                + "\"" + fields + "}");
    }

    private List<String> discountsLeft() throws Exception {
        List<String> left = new java.util.ArrayList<>();
        call(dailySummons.getSummons(), "{\"user\":\"" + PUB + "\",\"private_key\":\"" + PRIV + "\"}")
                .at("/payload/discounts").forEach(code -> left.add(code.asText()));
        return left;
    }

    @Test
    void theDiscountIsOneDrawADayInEachPortalAtATenthOfThePrice() throws Exception {
        savePortal(discountPortal("a", 100, ",\"dailyDiscount\":true,\"tokens\":10,\"pityRank\":\"SS\",\"pityDraws\":80"));
        savePortal(discountPortal("b", 105, ",\"dailyDiscount\":true"));
        assertEquals(List.of("a", "b"), discountsLeft(), "the masterpack has none");
        unlucky(portals.openPortal("a"), 1);

        JsonNode r = discounted("a", ",\"discount\":true");
        assertEquals(200, r.get("status").asInt(), r.toString());
        assertEquals(1, r.at("/payload/draws").size());
        assertEquals(START_GEMS - 10, r.at("/payload/gems").asInt());
        assertEquals(10, r.at("/payload/tokens").asInt(), "a draw like the others");
        assertEquals(1, r.at("/payload/pity").asInt());
        assertEquals(List.of("b"), discountsLeft());

        assertEquals(409, discounted("a", ",\"discount\":true").get("status").asInt());
        assertEquals(START_GEMS - 10, gems(), "nothing was paid");
        assertEquals(START_GEMS - 110, discounted("a", "").at("/payload/gems").asInt(), "then the usual price");
        assertEquals(START_GEMS - 121, discounted("b", ",\"discount\":true").at("/payload/gems").asInt(), "rounded up");
        assertEquals(List.of(), discountsLeft());

        time = Instant.parse("2027-01-15T23:00:00Z");
        assertEquals(List.of("a", "b"), discountsLeft(), "midnight in Paris");
        assertEquals(200, discounted("a", ",\"discount\":true").get("status").asInt());
        assertEquals(Map.of("a", "2027-01-16"), crews.cache.get(PUB).summons().discounts(), "the day before is forgotten");
    }

    @Test
    void thePriceIsTheUsualOneUntilTheDiscountIsAskedFor() throws Exception {
        savePortal(discountPortal("a", 100, ",\"dailyDiscount\":true"));
        assertEquals(START_GEMS - 100, discounted("a", "").at("/payload/gems").asInt());
        assertEquals(List.of("a"), discountsLeft(), "still to use");
        assertEquals(400, discounted("a", ",\"discount\":true,\"count\":10").get("status").asInt(), "one draw only");
        assertEquals(400, discounted("a", ",\"discount\":\"yes\"").get("status").asInt());
        assertEquals(409, discounted(PORTAL, ",\"discount\":true").get("status").asInt(), "no discount there");
        assertEquals(401, call(daily.recruit(), "{\"user\":\"" + PUB + "\",\"private_key\":\"bad\",\"portal\":\"a\","
                + "\"discount\":true}").get("status").asInt());
        assertEquals(START_GEMS - 100, gems());
        JsonNode list = call(daily.getPortals(), "{}").at("/payload/portals");
        for (JsonNode portal : list) {
            assertEquals(portal.get("id").asText().equals("a") ? "10" : "null", portal.get("discountCost").asText());
        }
    }

    @Test
    void aPlayerWhoCannotPayKeepsItsDiscount() throws Exception {
        savePortal(discountPortal("a", 20000, ",\"dailyDiscount\":true"));
        assertEquals(402, discounted("a", ",\"discount\":true").get("status").asInt(), "2000 gems");
        assertEquals(List.of("a"), discountsLeft());
    }

    @Test
    void theDiscountUsedSurvivesTheLossOfRedis() throws Exception {
        savePortal(discountPortal("a", 100, ",\"dailyDiscount\":true"));
        discounted("a", ",\"discount\":true");
        crewStore.sync(PUB, USER_ID).await().indefinitely();
        CrewStore.Crew saved = crews.cache.get(PUB);
        assertEquals(saved, mapper.readValue(mapper.writeValueAsString(saved), CrewStore.Crew.class), "as Redis keeps it");
        crews.cache.clear();
        assertEquals(409, discounted("a", ",\"discount\":true").get("status").asInt());
    }

    // ---- how they are kept

    @Test
    void theTokensAndTheGuaranteesSurviveTheLossOfRedis() throws Exception {
        unlucky(pityPortal(80, 10), 3);
        for (int i = 0; i < 3; i++) {
            summon(1);
        }
        assertNull(crews.summons.get(PUB), "only Redis is written");
        CacheSyncService sync = new CacheSyncService(userCache, itemCache, userRepo, itemRepo, lock, crewStore,
                Duration.ofMinutes(3), Duration.ofHours(1));
        sync.syncDue(Instant.now().plus(Duration.ofHours(2))).await().indefinitely();
        assertTrue(crews.cache.isEmpty());
        assertEquals(new CrewStore.Summons(30, Map.of("pacte", 3)), crews.summons.get(PUB));
        assertEquals(30, getSummons().get("tokens").asInt());
        unlucky(portals.openPortal("pacte"), 1);
        assertEquals(4, summon(1).get("pity").asInt());
    }

    @Test
    void anEntryOfAnOlderEngineKeepsWhatTheDatabaseHas() throws Exception {
        CrewStore.Crew old = mapper.readValue("{\"characters\":{\"1\":{},\"2\":{},\"3\":{}},\"copies\":{\"1\":2},\"xp\":{},"
                + "\"dirty\":true}", CrewStore.Crew.class);
        assertNull(old.summons());
        crews.cache.put(PUB, old);
        assertEquals(0, getSummons().get("tokens").asInt(), "nothing in the database either");

        tokens(70, Map.of("pacte", 5));
        crews.cache.put(PUB, old);
        crewStore.sync(PUB, USER_ID).await().indefinitely();
        assertEquals(70, crews.summons.get(PUB).tokens(), "written without them: the database keeps them");
        assertEquals(70, getSummons().get("tokens").asInt());
        unlucky(pityPortal(80, 10), 1);
        JsonNode r = summon(1);
        assertEquals(80, r.get("tokens").asInt());
        assertEquals(6, r.get("pity").asInt());

        CrewStore.Crew saved = crews.cache.get(PUB);
        assertEquals(saved, mapper.readValue(mapper.writeValueAsString(saved), CrewStore.Crew.class), "as Redis keeps it");
    }

    @Test
    void wearingAnItemLosesNoToken() throws Exception {
        tokens(70, Map.of("pacte", 5));
        assertEquals(200, call(characterEndpoints.equipItem(), "{\"user\":\"" + PUB + "\",\"private_key\":\"" + PRIV
                + "\",\"character\":1,\"slot\":3,\"item\":10}").get("status").asInt());
        characters.gainXpLocked(PUB, 1, 50).await().indefinitely();
        assertEquals(new CrewStore.Summons(70, Map.of("pacte", 5)), crews.cache.get(PUB).summons());
    }

    // ---- the stars, and the duplicates in excess

    private static SummonConfig prices(Map<String, Integer> prices) {
        return config(prices, false, Map.of());
    }

    private static SummonConfig config(Map<String, Integer> prices, boolean convert, Map<String, Integer> tokens) {
        return new SummonConfig() {
            public Map<String, Integer> prices() {
                return prices;
            }

            public boolean convertDuplicates() {
                return convert;
            }

            public Map<String, Integer> duplicateTokens() {
                return tokens;
            }
        };
    }

    private static final Map<String, Integer> SCALE = Map.of("D", 1, "C", 2, "B", 5, "A", 20, "S", 50, "SS", 100,
            "SSS", 200);

    /** The endpoints of an engine whose conversion is on, on the same players. */
    private class Converting {
        final List<Map<?, ?>> counted = new java.util.ArrayList<>();
        final CharacterService crew;
        final RecruitEndpoints recruits;
        final SummonEndpoints summons;
        final CharacterEndpoints characters;

        Converting(UserService.Lock lock) {
            this(lock, config(Map.of("SSS", 2000), true, SCALE));
        }

        Converting(UserService.Lock lock, SummonConfig config) {
            crew = new CharacterService(crewStore, items, users, lock, publicKey -> Uni.createFrom().item(Map.of()),
                    org.bogomips.treasureInc.engine.quest.QuestTracker.NONE, config);
            recruits = new RecruitEndpoints(new RecruitService(crewStore, crew, users, lock, MULTI, random,
                    (publicKey, amounts) -> {
                        counted.add(amounts);
                        return Uni.createFrom().voidItem();
                    }), portals);
            summons = new SummonEndpoints(new SummonService(crewStore, crew, users, lock, portals, config,
                    Clock.fixed(NOW, ZoneOffset.UTC)));
            characters = new CharacterEndpoints(crew);
        }

        JsonNode summon(int count) throws Exception {
            return call(recruits.recruit(), "{" + CREDENTIALS + ",\"portal\":\"pacte\",\"count\":" + count + "}").get("payload");
        }

        JsonNode summons() throws Exception {
            return call(summons.getSummons(), "{" + CREDENTIALS + "}").get("payload");
        }

        JsonNode character(int num) throws Exception {
            for (JsonNode one : call(characters.getCharacters(), "{" + CREDENTIALS + "}").at("/payload/characters")) {
                if (one.get("num").asInt() == num) {
                    return one;
                }
            }
            return null;
        }
    }

    private static final String CREDENTIALS = "\"user\":\"" + PUB + "\",\"private_key\":\"" + PRIV + "\"";

    /** The user as the database has it, with these copies of its characters. */
    private void owns(Map<Integer, Integer> copies) {
        crews.cache.clear();
        Map<Integer, Map<Integer, Integer>> equipment = new java.util.TreeMap<>();
        copies.keySet().forEach(num -> equipment.put(num, Map.of()));
        crews.database.put(PUB, equipment);
        crews.copies.put(PUB, new java.util.TreeMap<>(copies));
    }

    private static Info withTiers(CharacterCatalog.Tier... tiers) {
        return new Info(1, "x", Rank.C, null, 1, 1, 1, 1, List.of(), List.of(tiers));
    }

    @Test
    void theStarsAreSpreadOverTheTiers() {
        Map<Rank, List<Integer>> expected = Map.of(Rank.SSS, List.of(1, 2, 3, 4), Rank.SS, List.of(1, 2, 3, 4),
                Rank.S, List.of(4, 6, 8, 10), Rank.A, List.of(8, 12, 20, 24), Rank.B, List.of(15, 25, 35, 45),
                Rank.C, List.of(21, 35, 56, 70), Rank.D, List.of(30, 50, 80, 100));
        for (Info c : CharacterCatalog.defaults()) {
            assertEquals(expected.get(c.rank()), c.starsAt(), c.name());
            assertEquals(c.maxCopies() - 1, c.starsAt().get(3), "the last star is the last tier");
        }
        Info d = CharacterCatalog.get(2);
        assertEquals(0, d.stars(29));
        assertEquals(1, d.stars(30));
        assertEquals(4, d.stars(500));
        assertEquals(20, d.starsMap(30).get("nextStarIn"));
        assertNull(d.starsMap(100).get("nextStarIn"));
    }

    @Test
    void aCharacterWithFewTiersHasFewerStars() {
        assertEquals(List.of(), withTiers().starsAt());
        assertEquals(1, withTiers().maxCopies());
        assertEquals(0, withTiers().starsMap(7).get("stars"));
        assertNull(withTiers().starsMap(7).get("nextStarIn"));
        CharacterCatalog.Tier three = CharacterCatalog.Tier.stats(3, 1);
        CharacterCatalog.Tier nine = CharacterCatalog.Tier.stats(9, 1);
        assertEquals(List.of(3), withTiers(three).starsAt());
        assertEquals(List.of(3, 9), withTiers(nine, three).starsAt());
        assertEquals(List.of(3, 9), withTiers(nine, three, CharacterCatalog.Tier.skill(9, Skill.THORNS_1)).starsAt(),
                "two gifts at the same number of duplicates are one star");
    }

    @Test
    void aDrawTellsTheStarItLitAndWhatIsLeftBeforeTheNextOne() throws Exception {
        Portal portal = pityPortal(80, 0);
        owns(Map.of(1, 1, 2, 30, 3, 1, 18, 2));
        nextDraw(portal, 2);
        nextDraw(portal, 2);
        nextDraw(portal, 18);
        JsonNode draws = mapper.createArrayNode().add(summon(1).at("/draws/0")).add(summon(1).at("/draws/0"))
                .add(summon(1).at("/draws/0"));
        assertTrue(draws.at("/0/starGained").asBoolean(), "the 30th duplicate of a D");
        assertEquals(1, draws.at("/0/stars").asInt());
        assertEquals("[30,50,80,100]", draws.at("/0/starsAt").toString());
        assertEquals(20, draws.at("/0/nextStarIn").asInt());
        assertFalse(draws.at("/1/starGained").asBoolean());
        assertEquals(19, draws.at("/1/nextStarIn").asInt());
        assertEquals(2.0, draws.at("/2/tiersReached/0/statsPercent").asDouble(), "a tier of a S without a star");
        assertFalse(draws.at("/2/starGained").asBoolean());
        assertEquals(0, draws.at("/2/stars").asInt());
        assertEquals(0, draws.at("/2/duplicateTokens").asInt());
    }

    @Test
    void aDuplicateInExcessBecomesTokensWithoutReplayingTheLastTier() throws Exception {
        Portal portal = pityPortal(80, 10);
        owns(Map.of(1, 1, 2, 1, 3, 1, 20, 5));
        Converting engine = new Converting(lock);
        unlucky(portal, 3);
        for (int i = 0; i < 3; i++) {
            engine.summon(1);
        }
        nextDraw(portal, 20);
        JsonNode r = engine.summon(1);
        JsonNode draw = r.at("/draws/0");
        assertEquals(200, draw.get("duplicateTokens").asInt());
        assertEquals(5, draw.get("copies").asInt(), "no more copy");
        assertEquals(0, draw.get("tiersReached").size(), "the last tier is not given again");
        assertFalse(draw.get("starGained").asBoolean());
        assertEquals(4, draw.get("stars").asInt());
        assertTrue(draw.get("nextStarIn").isNull());
        assertEquals(10, r.get("tokensEarned").asInt(), "what the portal gives, apart");
        assertEquals(200, r.get("duplicateTokens").asInt());
        assertEquals(240, r.get("tokens").asInt());
        assertEquals(0, r.get("pity").asInt(), "it counts for the guarantee");
        assertEquals(List.of(Map.of(org.bogomips.treasureInc.engine.quest.QuestCatalog.Metric.RECRUITS, 1)),
                engine.counted.subList(3, 4), "and for the quest");
        assertEquals(5, crews.cache.get(PUB).copies(20));
        assertEquals(240, crews.cache.get(PUB).summons().tokens());
    }

    @Test
    void tenDrawsAreConvertedOneByOne() throws Exception {
        Portal portal = pityPortal(80, 1);
        owns(Map.of(1, 1, 2, 99, 3, 1, 20, 4));
        nextDraw(portal, 20);
        nextDraw(portal, 20);
        unlucky(portal, 2);
        unlucky(portal, 2);
        nextDraw(portal, 18);
        nextDraw(portal, 18);
        nextDraw(portal, 20);
        unlucky(portal, 1);
        JsonNode r = new Converting(lock).summon(MULTI);
        List<Integer> tokens = new java.util.ArrayList<>();
        List<Boolean> stars = new java.util.ArrayList<>();
        r.get("draws").forEach(d -> {
            tokens.add(d.get("duplicateTokens").asInt());
            stars.add(d.get("starGained").asBoolean());
        });
        assertEquals(List.of(0, 200, 0, 0, 1, 1, 0, 0, 200, 1), tokens);
        assertEquals(List.of(true, false, false, true, false, false, false, false, false, false), stars);
        assertEquals(403, r.get("duplicateTokens").asInt());
        assertEquals(413, r.get("tokens").asInt());
        assertEquals(101, crews.cache.get(PUB).copies(2));
        assertEquals(5, crews.cache.get(PUB).copies(20));
    }

    @Test
    void theOldDuplicatesAreConvertedOnceEvenIfTheTiersAreLowered() throws Exception {
        owns(Map.of(1, 1, 2, 151, 3, 1, 20, 7));
        crews.summons.put(PUB, new CrewStore.Summons(30, Map.of("pacte", 4)));
        assertEquals(0, getSummons().get("convertedTokens").asInt(), "switched off");
        assertEquals(151, crews.cache.get(PUB).copies(2));
        Converting engine = new Converting(lock);
        try {
            JsonNode brok = engine.character(2);
            assertEquals(101, brok.get("copies").asInt(), "back to its last tier");
            assertEquals(4, brok.get("stars").asInt());
            assertEquals(5, crews.cache.get(PUB).copies(20));
            assertEquals(30 + 50 + 400, crews.cache.get(PUB).summons().tokens());
            assertEquals(4, crews.cache.get(PUB).summons().pity("pacte"));
            assertTrue(crews.cache.get(PUB).dirty());
            assertTrue(sessions.get(PUB).dirty(), "the next synchronization must write it");

            CharacterCatalog.replace(List.of(new Info(2, "Brok", Rank.D, null, 1, 1, 1, 1, List.of(),
                    List.of(CharacterCatalog.Tier.stats(10, 1)))));
            assertEquals(101, engine.character(2).get("copies").asInt(), "nothing is converted again");
            assertEquals(480, engine.summons().get("tokens").asInt());

            // written, forgotten by Redis, read again
            new CacheSyncService(userCache, itemCache, userRepo, itemRepo, lock, crewStore, Duration.ofMinutes(3),
                    Duration.ofHours(1)).syncDue(Instant.now().plus(Duration.ofHours(2))).await().indefinitely();
            assertTrue(crews.cache.isEmpty());
            assertEquals(101, engine.character(2).get("copies").asInt());
            assertEquals(480, engine.summons().get("tokens").asInt());
        } finally {
            CharacterCatalog.reset();
        }
    }

    @Test
    void thePlayerIsToldOnceWhatItsOldDuplicatesBrought() throws Exception {
        owns(Map.of(1, 1, 2, 151, 3, 1));
        Converting engine = new Converting(lock);
        assertEquals(50, engine.summons().get("convertedTokens").asInt());
        assertEquals(50, engine.summons().get("convertedTokens").asInt(), "until it is read");
        String seen = "{" + CREDENTIALS + "}";
        assertEquals(200, call(engine.summons.conversionSeen(), seen).get("status").asInt());
        assertEquals(200, call(engine.summons.conversionSeen(), seen).get("status").asInt());
        assertEquals(0, engine.summons().get("convertedTokens").asInt());
        assertEquals(50, engine.summons().get("tokens").asInt());
        assertEquals(401, call(engine.summons.conversionSeen(), seen.replace(PRIV, "bad")).get("status").asInt());
        assertEquals(400, call(engine.summons.conversionSeen(), "{}").get("status").asInt());
    }

    @Test
    void twoReadingsAtOnceCreditOnce() throws Exception {
        owns(Map.of(1, 1, 2, 151, 3, 1));
        crews.delay = Duration.ofMillis(20);
        UserService.Lock queue = new UserService.Lock() {
            private Uni<?> last = Uni.createFrom().voidItem();

            public synchronized <T> Uni<T> withLock(String publicKey, Supplier<Uni<T>> action) {
                Uni<T> next = last.onItemOrFailure().transformToUni((v, e) -> action.get()).memoize().indefinitely();
                last = next;
                return next;
            }
        };
        // two engines, each with its own services, as after a deployment
        Converting one = new Converting(queue);
        Converting other = new Converting(queue);
        Uni.join().all(one.crew.list(PUB, PRIV), other.crew.list(PUB, PRIV), one.crew.list(PUB, PRIV)).andFailFast()
                .await().atMost(Duration.ofSeconds(5));
        assertEquals(50, crews.cache.get(PUB).summons().tokens());
        assertEquals(50, crews.cache.get(PUB).summons().convertedTokens());
        assertEquals(101, crews.cache.get(PUB).copies(2));
    }

    @Test
    void anEntryRewrittenByAnOlderEngineTakesTheMarkOfTheDatabase() throws Exception {
        owns(Map.of(1, 1, 2, 101, 3, 1));
        Converting engine = new Converting(lock);
        engine.character(2);
        crews.summons.put(PUB, new CrewStore.Summons(7, Map.of(), Map.of(), true, 7));
        // the older engine knows neither converted nor convertedTokens, and counts without a limit
        crews.cache.put(PUB, mapper.readValue("{\"characters\":{\"1\":{},\"2\":{},\"3\":{}},\"copies\":{\"2\":103},"
                + "\"dirty\":true,\"summons\":{\"tokens\":9,\"pity\":{},\"discounts\":{}}}", CrewStore.Crew.class));
        assertEquals(103, engine.character(2).get("copies").asInt(), "already converted: these two stay");
        assertEquals(9, engine.summons().get("tokens").asInt());
        assertEquals(7, engine.summons().get("convertedTokens").asInt());
        assertEquals(Boolean.TRUE, crews.cache.get(PUB).summons().converted());
    }

    @Test
    void aRankWithoutAValueKeepsItsDuplicatesAndAWrongScaleStopsTheEngine() throws Exception {
        Portal portal = pityPortal(80, 0);
        owns(Map.of(1, 1, 2, 151, 3, 1, 20, 5));
        Converting engine = new Converting(lock, config(Map.of(), true, Map.of("SSS", 200)));
        unlucky(portal, 1);
        JsonNode r = engine.summon(1);
        assertEquals(152, r.at("/draws/0/copies").asInt());
        assertEquals(0, r.get("duplicateTokens").asInt());
        assertThrows(IllegalArgumentException.class, () -> ExtraDuplicates.of(config(Map.of(), false, Map.of("Z", 1))));
        assertThrows(IllegalArgumentException.class, () -> ExtraDuplicates.of(config(Map.of(), true, Map.of("D", 0))));
        assertFalse(ExtraDuplicates.of(config(Map.of(), true, Map.of())).on(), "an empty scale: off");
        assertFalse(ExtraDuplicates.of(config(Map.of(), false, SCALE)).on());
    }

    @Test
    void theOffersTellTheStars() throws Exception {
        owns(Map.of(1, 1, 2, 1, 3, 1, 15, 13));
        for (JsonNode offer : getSummons().get("characters")) {
            int num = offer.get("num").asInt();
            assertEquals(num == 15 ? 2 : 0, offer.get("stars").asInt());
            assertEquals(num == 15 ? 8 : offer.at("/starsAt/0").asInt(), offer.get("nextStarIn").asInt(), offer.toString());
        }
    }
}
