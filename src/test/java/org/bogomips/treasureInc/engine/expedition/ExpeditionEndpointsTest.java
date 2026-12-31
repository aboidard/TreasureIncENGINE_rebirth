package org.bogomips.treasureInc.engine.expedition;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.smallrye.mutiny.Multi;
import io.smallrye.mutiny.Uni;
import org.bogomips.treasureInc.engine.character.CharacterService;
import org.bogomips.treasureInc.engine.character.CrewStore;
import org.bogomips.treasureInc.engine.character.InMemoryCrews;
import org.bogomips.treasureInc.engine.combat.Boss;
import org.bogomips.treasureInc.engine.combat.RaidCombat;
import org.bogomips.treasureInc.engine.events.EventService;
import org.bogomips.treasureInc.engine.events.GameEvent;
import org.bogomips.treasureInc.engine.expedition.ExpeditionService.Expedition;
import org.bogomips.treasureInc.engine.boost.InMemoryXpBoosts;
import org.bogomips.treasureInc.engine.boost.XpBoostService;
import org.bogomips.treasureInc.engine.item.ItemInfo;
import org.bogomips.treasureInc.engine.item.XpPotion;
import org.bogomips.treasureInc.engine.item.ItemService;
import org.bogomips.treasureInc.engine.item.ItemService.ItemList;
import org.bogomips.treasureInc.engine.item.ItemService.SellResult;
import org.bogomips.treasureInc.engine.item.TreasureMaps;
import org.bogomips.treasureInc.engine.messaging.RequestHandler;
import org.bogomips.treasureInc.engine.quest.QuestCatalog.Metric;
import org.bogomips.treasureInc.engine.quest.QuestTracker;
import org.bogomips.treasureInc.engine.story.InMemoryStory;
import org.bogomips.treasureInc.engine.tutorial.InMemoryTutorials;
import org.bogomips.treasureInc.engine.tutorial.Tutorial;
import org.bogomips.treasureInc.engine.user.UserInfo;
import org.bogomips.treasureInc.engine.user.UserService;
import org.bogomips.treasureInc.engine.user.UserService.CachedSession;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

class ExpeditionEndpointsTest {

    private static final String PUB = "12345678900";
    private static final String PRIV = "secret";
    private static final int START_MONEY = 100000;
    private static final int GRAPHICS_COUNT = 7;

    private final ObjectMapper mapper = new ObjectMapper();
    private final Map<String, CachedSession> sessions = new HashMap<>();
    private final Map<String, ItemList> itemLists = new HashMap<>();
    /** Dug cases by "user/location/case", expeditions by "user/id". */
    private final Map<String, Integer> digs = new HashMap<>();
    private final Map<String, Expedition> stored = new HashMap<>();
    private final List<String> locked = new ArrayList<>();
    private int sequence = 100;

    /** Only the credentials check is used: the session is opened from the database on the first call. */
    private final UserService.Repository userRepo = new UserService.Repository() {
        public Uni<UserInfo> login(String pub, String priv) {
            return authenticate(pub, priv);
        }

        public Uni<UserInfo> authenticate(String pub, String priv) {
            return Uni.createFrom().item(PUB.equals(pub) && PRIV.equals(priv)
                    ? new UserInfo(1, pub, START_MONEY, "t", "t", "t") : null);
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

    /** Single-threaded tests need no mutual exclusion; only records the keys it was asked to lock. */
    private final UserService.Lock lock = new UserService.Lock() {
        public <T> Uni<T> withLock(String publicKey, Supplier<Uni<T>> action) {
            locked.add(publicKey);
            return Uni.createFrom().deferred(action::get);
        }
    };

    private final ItemService.Repository itemRepo = new ItemService.Repository() {
        public Uni<ItemList> findByPublicKey(String publicKey) {
            return Uni.createFrom().item(new ItemList(true, List.of()));
        }

        public Uni<SellResult> sell(String publicKey, String privateKey, List<Integer> ids, int extraMoney) {
            throw new UnsupportedOperationException();
        }

        public Uni<List<Integer>> nextIds(int count) {
            List<Integer> ids = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                ids.add(++sequence);
            }
            return Uni.createFrom().item(ids);
        }

        public Uni<Void> insertAll(int userId, List<ItemInfo> items) {
            throw new UnsupportedOperationException();
        }

        public Uni<Void> updateAll(int userId, List<ItemInfo> items) {
            throw new UnsupportedOperationException();
        }

        public Uni<Void> deleteByIds(int userId, List<Integer> ids) {
            deleted.addAll(ids);
            return Uni.createFrom().voidItem();
        }
    };
    /** The item ids deleted from the database. */
    private final List<Integer> deleted = new ArrayList<>();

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

    private final ExpeditionService.Store store = new ExpeditionService.Store() {
        public Uni<Integer> dugRarity(String publicKey, String location, int caseId) {
            return Uni.createFrom().item(digs.get(digKey(location, caseId)));
        }

        public Uni<Void> putDug(String publicKey, String location, int caseId, int rarity) {
            digs.put(digKey(location, caseId), rarity);
            return Uni.createFrom().voidItem();
        }

        public Uni<Map<Integer, Integer>> dugRarities(String publicKey, String location) {
            Map<Integer, Integer> dug = new HashMap<>();
            digs.forEach((key, rarity) -> {
                if (key.startsWith(location + "/")) {
                    dug.put(Integer.valueOf(key.substring(location.length() + 1)), rarity);
                }
            });
            return Uni.createFrom().item(dug);
        }

        public Uni<Void> clearDug(String publicKey, String location, int caseId) {
            digs.remove(digKey(location, caseId));
            return Uni.createFrom().voidItem();
        }

        public Uni<Expedition> get(String publicKey, String expeditionId) {
            return Uni.createFrom().item(stored.get(expeditionId));
        }

        public Uni<List<Expedition>> list(String publicKey) {
            return Uni.createFrom().item(List.copyOf(stored.values()));
        }

        public Uni<Void> put(String publicKey, Expedition expedition) {
            stored.put(expedition.id(), expedition);
            return Uni.createFrom().voidItem();
        }

        public Uni<Void> remove(String publicKey, String expeditionId) {
            stored.remove(expeditionId);
            shownRuns.remove(expeditionId);
            return Uni.createFrom().voidItem();
        }

        public Uni<Void> putRun(String publicKey, String expeditionId, Map<String, Object> shown) {
            shownRuns.put(expeditionId, shown);
            return Uni.createFrom().voidItem();
        }

        public Uni<Map<String, Map<String, Object>>> runs(String publicKey) {
            return Uni.createFrom().item(Map.copyOf(shownRuns));
        }
    };
    /** What the client shows of the expeditions under way, by id. */
    private final Map<String, Map<String, Object>> shownRuns = new HashMap<>();

    private final UserService users = new UserService(userRepo, userCache, lock, 10000);
    private final InMemoryCrews crews = new InMemoryCrews(PUB, 1);
    private final CrewStore crewStore = crews.store();
    // no generated item is an equipment, unless a test builds its own service
    private final ItemService items = new ItemService(itemRepo, itemCache, users, lock, crewStore, GRAPHICS_COUNT, 4, 0);
    private final ExpeditionRules rules = new ExpeditionRules(ExpeditionRulesTest.config());
    private final CharacterService characters = new CharacterService(crewStore, items, users, lock,
            publicKey -> store.list(publicKey).map(ExpeditionService::busyCharacters));
    /** The luck charms always work with this generator, and never with the default one of the other tests. */
    private final Random luck = new Random() {
        @Override
        public int nextInt(int bound) {
            return bound == 100 ? luckRoll : super.nextInt(bound);
        }
    };
    private int luckRoll = 99;

    /** The events of the tests, by code; and the expeditions sent to them, by "publicKey/code/day". */
    private final Map<String, GameEvent> eventRows = new HashMap<>();
    private final Map<String, Integer> eventRuns = new HashMap<>();
    private static final Instant NOW = Instant.parse("2026-11-22T10:00:00Z");
    private final EventService events = new EventService(
            new EventService.Repository() {
                public Uni<List<GameEvent>> load() {
                    return Uni.createFrom().item(List.copyOf(eventRows.values()));
                }

                public Uni<GameEvent> save(GameEvent event) {
                    eventRows.put(event.code(), event);
                    return Uni.createFrom().item(event);
                }

                public Uni<Boolean> delete(String code) {
                    return Uni.createFrom().item(eventRows.remove(code) != null);
                }
            },
            new EventService.Mirror() {
                public Uni<List<GameEvent>> read() {
                    return Uni.createFrom().nullItem();
                }

                public Uni<Void> write(List<GameEvent> list) {
                    return Uni.createFrom().voidItem();
                }
            },
            new EventService.Runs() {
                public Uni<Integer> count(String publicKey, String code, LocalDate day) {
                    return Uni.createFrom().item(eventRuns.getOrDefault(publicKey + "/" + code + "/" + day, 0));
                }

                public Uni<Integer> add(String publicKey, String code, LocalDate day) {
                    return Uni.createFrom().item(eventRuns.merge(publicKey + "/" + code + "/" + day, 1, Integer::sum));
                }
            },
            Clock.fixed(NOW, ZoneId.of("Europe/Paris")));

    /** The time of the expeditions: it only moves when a test moves it (see {@link #open}). */
    private Instant now = NOW;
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

    private final ExpeditionService service = new ExpeditionService(store, users, items, lock, rules, characters,
            ExpeditionRulesTest.NO_OBSTACLE, luck).withEvents(events).withClock(clock);
    private final ExpeditionEndpoints endpoints = new ExpeditionEndpoints(service, rules, characters, events, users);

    /** The launch event: once a day, 1000 gems, no item. */
    private static final GameEvent LAUNCH = new GameEvent("lancement", "Lancement", null, "lancement", 1, "lac", 10, 1000, 0,
            0, 1, null, null, true, 0, null);

    // ---- events

    private JsonNode startEvent(String code) throws Exception {
        return call(endpoints.startEventExpedition(), "\"private_key\":\"" + PRIV + "\",\"event\":\"" + code
                + "\",\"character\":" + (nextCharacter++ % InMemoryCrews.COUNT + 1));
    }

    @Test
    void theOpenEventsAreListedWithWhatIsLeftToday() throws Exception {
        events.save(LAUNCH).await().indefinitely();
        events.save(new GameEvent("fini", "Fini", null, null, 2, "mine", 5, 10, 0, 0, 1, null,
                Instant.parse("2026-01-01T00:00:00Z"), true, 0, null)).await().indefinitely();
        events.save(new GameEvent("off", "Off", null, null, 2, "mine", 5, 10, 0, 0, 1, null, null, false, 0, null))
                .await().indefinitely();

        JsonNode r = call(endpoints.getEvents(), "\"private_key\":\"" + PRIV + "\"");
        assertEquals(200, r.get("status").asInt());
        JsonNode list = r.at("/payload/events");
        assertEquals(1, list.size(), "only the open events");
        assertEquals("lancement", list.get(0).get("code").asText());
        assertEquals(1000, list.get(0).at("/rewards/gems").asInt());
        assertEquals(1, list.get(0).get("remainingToday").asInt());
        assertEquals("lac", list.get(0).get("biome").asText(), "the biome of the event, whatever its level");

        assertEquals(401, call(endpoints.getEvents(), "\"private_key\":\"bad\"").get("status").asInt());
    }

    @Test
    void theTranslationsOfAnEventAreReadCopiedAndSent() throws Exception {
        GameEvent event = GameEvent.parse(mapper.readTree("{\"code\":\"e\",\"name\":\"Nom\",\"level\":1,\"floors\":5,"
                + "\"nameEn\":\"Name\",\"namePt\":\"Nome\",\"descriptionEn\":\"Text\",\"descriptionPt\":\"Texto\"}"));
        assertEquals(List.of("Name", "Nome", "Text", "Texto"),
                List.of(event.nameEn(), event.namePt(), event.descriptionEn(), event.descriptionPt()));
        assertEquals(event, GameEvent.fromJson(mapper.valueToTree(event.toMap(Instant.EPOCH))));
        assertEquals("Nome", event.toPlayerMap(0).get("namePt"));
        assertEquals("Texto", event.toPlayerMap(0).get("descriptionPt"));
    }

    @Test
    void anEventIsFreeOnceADayAndItsChestGivesTheGems() throws Exception {
        events.save(LAUNCH).await().indefinitely();
        sessions.put(PUB, new CachedSession(new UserInfo(1, PUB, 0, "t", "t", "t"), "old", CachedSession.hashKey(PRIV)));

        JsonNode sent = startEvent("lancement");
        assertEquals(200, sent.get("status").asInt());
        assertEquals(0, sent.at("/payload/money").asInt(), "free");
        assertEquals(10, sent.at("/payload/floors").asInt());
        Expedition expedition = stored.get(sent.at("/payload/expeditionId").asText());
        assertEquals("event:lancement", expedition.location());

        assertEquals(429, startEvent("lancement").get("status").asInt(), "once a day");
        assertEquals(0, call(endpoints.getEvents(), "\"private_key\":\"" + PRIV + "\"")
                .at("/payload/events/0/remainingToday").asInt());

        JsonNode chest = open(expedition.id());
        assertEquals(200, chest.get("status").asInt());
        assertEquals(1000, chest.at("/payload/gems").asInt());
        assertEquals(0, chest.at("/payload/items").size());
        assertEquals(1000, sessions.get(PUB).user().gems());
        assertEquals(1000, chest.at("/payload/balance/gems").asInt());
        assertTrue(sessions.get(PUB).dirty(), "the gems must be written by the next synchronization");
    }

    @Test
    void aClosedOrUnknownEventIsRefused() throws Exception {
        events.save(new GameEvent("off", "Off", null, null, 2, "mine", 5, 10, 0, 0, 1, null, null, false, 0, null))
                .await().indefinitely();
        assertEquals(404, startEvent("off").get("status").asInt());
        assertEquals(404, startEvent("morgoth").get("status").asInt());
        assertTrue(stored.isEmpty());
    }

    @Test
    void anEventIsCheckedWhenMaestroSavesIt() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> GameEvent.parse(mapper.readTree(
                "{\"code\":\"x\",\"name\":\"X\",\"level\":4,\"floors\":10}")));
        assertThrows(IllegalArgumentException.class, () -> GameEvent.parse(mapper.readTree(
                "{\"code\":\"Bad Code\",\"name\":\"X\",\"level\":1,\"floors\":10}")));
        GameEvent e = GameEvent.parse(mapper.readTree("{\"code\":\"noel\",\"name\":\"Noël\",\"level\":3,"
                + "\"floors\":8,\"rewards\":{\"gems\":50,\"items\":3},\"start\":\"2026-12-24T00:00:00Z\"}"));
        assertEquals(50, e.rewardGems());
        assertEquals(3, e.rewardItems());
        assertEquals(1, e.maxPerDay(), "once a day unless told otherwise");
        assertTrue(e.enabled());
        assertFalse(e.open(NOW), "not started yet");
        assertEquals("mine", e.biome(), "the mine unless told otherwise");
    }

    @Test
    void theBiomeOfAnEventIsOneTheClientKnows() throws Exception {
        assertEquals("garden", GameEvent.parse(mapper.readTree(
                "{\"code\":\"x\",\"name\":\"X\",\"level\":1,\"biome\":\"Garden\",\"floors\":10}")).biome());
        assertThrows(IllegalArgumentException.class, () -> GameEvent.parse(mapper.readTree(
                "{\"code\":\"x\",\"name\":\"X\",\"level\":1,\"biome\":\"volcan\",\"floors\":10}")));
        // an event mirrored before the biomes existed is in the mine
        assertEquals("mine", GameEvent.fromJson(mapper.readTree("{\"code\":\"x\",\"level\":2}")).biome());
        assertEquals("lac", GameEvent.fromJson(mapper.valueToTree(LAUNCH.toMap(NOW))).biome());
    }

    // ---- raids

    /** A raid on Fulbubulg for 3 characters, free and without daily limit: 5000 gold, 5 items and a rare one. */
    private static GameEvent raid(String code, int level) {
        return new GameEvent(code, "Raid à Gardakan", null, "gardakan", level, "mine", 1, 0, 5000, 5, 0, null, null,
                true, 0, null, "Raid on Gardakan", "Raid em Gardakan", null, null, GameEvent.RAID, 3, "fulbubulg", "rare");
    }

    /** Each character of the tests wears an epic sword and an epic armor. */
    private void armParty() {
        List<ItemInfo> worn = new ArrayList<>();
        for (int num = 1; num <= 3; num++) {
            worn.add(new ItemInfo(2 * num - 1, "épée épique", "d", 91, 10, "epic", "t", "t", Map.of("slot", 3, "for", 30)));
            worn.add(new ItemInfo(2 * num, "armure épique", "d", 126, 10, "epic", "t", "t", Map.of("slot", 2, "con", 30)));
        }
        itemLists.put(PUB, new ItemList(true, worn));
        for (int num = 1; num <= 3; num++) {
            assertEquals(CharacterService.Status.OK,
                    characters.equip(PUB, PRIV, num, 3, 2 * num - 1).await().indefinitely().status());
            assertEquals(CharacterService.Status.OK,
                    characters.equip(PUB, PRIV, num, 2, 2 * num).await().indefinitely().status());
        }
    }

    private JsonNode startRaid(String code, String characters) throws Exception {
        return call(endpoints.startRaid(), "\"private_key\":\"" + PRIV + "\",\"event\":\"" + code
                + "\",\"characters\":" + characters);
    }

    @Test
    void theRaidsAreOnlyListedForAClientThatKnowsThem() throws Exception {
        events.save(LAUNCH).await().indefinitely();
        events.save(raid("gardakan", 2)).await().indefinitely();

        JsonNode older = call(endpoints.getEvents(), "\"private_key\":\"" + PRIV + "\"");
        assertEquals(1, older.at("/payload/events").size(), "an older client would send one character");
        assertEquals("expedition", older.at("/payload/events/0/kind").asText());

        JsonNode list = call(endpoints.getEvents(), "\"private_key\":\"" + PRIV + "\",\"raids\":true")
                .at("/payload/events");
        assertEquals(2, list.size());
        JsonNode raid = list.findParents("code").stream().filter(e -> e.get("code").asText().equals("gardakan"))
                .findFirst().orElseThrow();
        assertEquals("raid", raid.get("kind").asText());
        assertEquals(3, raid.get("partySize").asInt());
        assertEquals("fulbubulg", raid.get("boss").asText());
        assertEquals("rare", raid.at("/rewards/minRarity").asText());
        assertTrue(raid.get("remainingToday").isNull(), "no daily limit");
    }

    /** What a login tells of the expeditions under way. */
    private JsonNode underWay() {
        return mapper.valueToTree(service.underWay(PUB).await().indefinitely());
    }

    @Test
    void anExpeditionUnderWayIsToldAgainAsWhenItLeft() throws Exception {
        assertEquals(0, underWay().size());
        JsonNode sent = start("\"location\":\"Mordak\",\"difficulty\":3,\"character\":1");
        assertEquals(200, sent.get("status").asInt(), sent.toString());
        ObjectNode told = (ObjectNode) sent.get("payload").deepCopy();
        told.remove("money");

        JsonNode left = underWay();
        assertEquals(1, left.size());
        assertEquals(told.toString(), left.get(0).toString());
        assertFalse(left.get(0).has("loot"), "the items of the chest stay secret");
        // the floors last together as long as the expedition
        JsonNode floors = left.get(0).get("floorsMs");
        assertEquals(left.get(0).at("/run/floors").size(), floors.size());
        long total = 0;
        for (JsonNode floor : floors) {
            assertTrue(floor.asLong() > 0);
            total += floor.asLong();
        }
        Expedition expedition = stored.get(told.get("expeditionId").asText());
        long nominal = java.time.Duration.between(Instant.parse(expedition.createdAt()),
                Instant.parse(expedition.readyAt())).toMillis();
        assertEquals(nominal, total, floors.size() + 1.0);

        assertEquals(200, open(expedition.id()).get("status").asInt());
        assertEquals(0, underWay().size(), "its chest is opened");
        assertTrue(shownRuns.isEmpty());
    }

    @Test
    void aRaidUnderWayIsToldAgainWithItsFight() throws Exception {
        events.save(raid("gardakan", 1)).await().indefinitely();
        armParty();
        JsonNode sent = startRaid("gardakan", "[2,1,3]");
        JsonNode left = underWay();
        assertEquals(1, left.size());
        assertEquals(sent.at("/payload/raid"), left.at("/0/raid"));
        assertEquals("[2,1,3]", left.at("/0/characters").toString());
        assertEquals(1, left.at("/0/floorsMs").size());
    }

    @Test
    void anExpeditionOfAnOlderEngineIsLeftOutOfTheLogin() {
        stored.put("old", new Expedition("old", "mordak", 1, 0, 2, "t", 1, 10, 1, 0, 0));
        assertEquals(0, underWay().size());
    }

    @Test
    void aPartyOfThreeFightsTheBossAndStaysAwayUntilTheChestIsOpened() throws Exception {
        events.save(raid("gardakan", 1)).await().indefinitely();
        armParty();

        JsonNode sent = startRaid("gardakan", "[2,1,3]");
        assertEquals(200, sent.get("status").asInt(), sent.toString());
        assertEquals(0, sent.at("/payload/money").asInt() - START_MONEY, "free");
        JsonNode fight = sent.at("/payload/raid");
        assertEquals("fulbubulg", fight.at("/boss/kind").asText());
        assertEquals(3, fight.get("party").size());
        assertEquals(2, fight.at("/party/0/character").asInt(), "in the order of the party");
        assertTrue(fight.get("win").asBoolean(), "three well armed beginners beat the boss of the first level");
        assertEquals("[2,1,3]", sent.at("/payload/characters").toString());
        assertTrue(sent.at("/payload/timing/introMs").asInt() > 0);
        assertFalse(fight.get("events").isEmpty());

        Expedition expedition = stored.get(sent.at("/payload/expeditionId").asText());
        assertEquals(List.of(2, 1, 3), expedition.characters());
        assertEquals("event:gardakan", expedition.location());
        // the whole party is busy, whatever it is sent to
        assertEquals(409, startRaid("gardakan", "[1,2,3]").get("status").asInt());
        assertEquals(409, start("\"location\":\"Mordak\",\"difficulty\":1,\"character\":3").get("status").asInt());

        JsonNode chest = open(expedition.id());
        assertEquals(200, chest.get("status").asInt());
        assertEquals(5000, chest.at("/payload/money").asInt());
        JsonNode found = chest.at("/payload/items");
        assertEquals(6, found.size(), "5 items, and the rare one");
        assertTrue(java.util.stream.StreamSupport.stream(found.spliterator(), false)
                .anyMatch(item -> GameEvent.RARITIES.indexOf(item.get("rarity").asText()) >= 2), found.toString());
        assertEquals(3, chest.at("/payload/xps").size(), "every character of the party earns its experience");
        assertEquals(2, chest.at("/payload/xps/0/character").asInt());
        assertEquals(chest.at("/payload/xps/0/gained").asInt(), chest.at("/payload/xps/2/gained").asInt());
        assertEquals(2, chest.at("/payload/xp/character").asInt(), "an older client shows the first one");

        assertEquals(200, startRaid("gardakan", "[1,2,3]").get("status").asInt(), "back home: they can go again");
    }

    @Test
    void thePoulePhoqueGivesAnUncommonItemAndTwiceTheExperienceOfAnExpedition() throws Exception {
        events.save(new GameEvent("poule", "Raid du Poule-phoque", null, null, 1, "mine", 1, 0, 0, 0, 0, null, null,
                true, 0, null, null, null, null, null, GameEvent.RAID, 3, "poule_phoque", "uncommon")).await().indefinitely();
        armParty();

        JsonNode sent = startRaid("poule", "[1,2,3]");
        assertEquals(200, sent.get("status").asInt(), sent.toString());
        assertEquals("poule_phoque", sent.at("/payload/raid/boss/kind").asText());
        assertTrue(sent.at("/payload/raid/win").asBoolean());
        JsonNode chest = open(sent.at("/payload/expeditionId").asText());
        JsonNode found = chest.at("/payload/items");
        assertEquals(1, found.size(), "only the promised item");
        assertTrue(GameEvent.RARITIES.indexOf(found.at("/0/rarity").asText()) >= 1, found.toString());
        for (JsonNode xp : chest.at("/payload/xps")) {
            assertEquals(200, xp.get("gained").asInt(), "an expedition of 10 floors at level 1 gives 100");
        }
    }

    @Test
    void theCrabeCoffreGivesTwoUncommonItemsOneOutOfTenRare() throws Exception {
        // level 1: the armed beginners beat it; the chances of its chest are its own, whatever the level
        events.save(new GameEvent("crabe", "Raid du Crabe-coffre", null, null, 1, "mine", 1, 0, 0, 2, 0, null, null,
                true, 0, null, null, null, null, null, GameEvent.RAID, 3, "crabe_coffre", null)).await().indefinitely();
        armParty();
        int rare = 0;
        int total = 0;
        for (int i = 0; i < 500; i++) {
            JsonNode sent = startRaid("crabe", "[1,2,3]");
            assertEquals(200, sent.get("status").asInt(), sent.toString());
            assertTrue(sent.at("/payload/raid/win").asBoolean());
            JsonNode chest = open(sent.at("/payload/expeditionId").asText());
            assertEquals(2, chest.at("/payload/items").size());
            for (JsonNode item : chest.at("/payload/items")) {
                String rarity = item.get("rarity").asText();
                assertTrue(rarity.equals("uncommon") || rarity.equals("rare"), rarity);
                rare += rarity.equals("rare") ? 1 : 0;
                total++;
            }
        }
        // 1000 items: 100 rare ones expected, 9.5 of standard deviation
        assertEquals(1000, total);
        assertTrue(rare > 50 && rare < 150, "one out of ten: " + rare);
    }

    @Test
    void theCrabeCoffreGivesHalfMoreExperienceThanAnExpedition() throws Exception {
        events.save(new GameEvent("crabe", "Raid du Crabe-coffre", null, null, 1, "mine", 1, 0, 0, 2, 0, null, null,
                true, 0, null, null, null, null, null, GameEvent.RAID, 3, "crabe_coffre", null)).await().indefinitely();
        armParty();
        JsonNode sent = startRaid("crabe", "[1,2,3]");
        for (JsonNode xp : open(sent.at("/payload/expeditionId").asText()).at("/payload/xps")) {
            assertEquals(150, xp.get("gained").asInt(), "an expedition of 10 floors at level 1 gives 100");
        }
    }

    @Test
    void aPartyBeatenByTheBossBringsBackAnEmptyChest() throws Exception {
        events.save(raid("gardakan", 3)).await().indefinitely();
        JsonNode sent = startRaid("gardakan", "[1,2,3]");
        assertEquals(200, sent.get("status").asInt());
        assertFalse(sent.at("/payload/raid/win").asBoolean(), "beginners cannot beat the boss of the third level");
        assertTrue(sent.at("/payload/raid/chest").isNull());

        JsonNode chest = open(sent.at("/payload/expeditionId").asText());
        assertEquals(200, chest.get("status").asInt());
        assertEquals(0, chest.at("/payload/items").size());
        assertEquals(0, chest.at("/payload/money").asInt());
        assertEquals(0, chest.at("/payload/floorsCompleted").asInt());
        assertEquals(1, chest.at("/payload/floors").asInt());
        assertEquals(3, chest.at("/payload/xps").size(), "each character still earns what the fight taught it");
        int max = sent.at("/payload/raid/boss/hp").asInt();
        int taken = max - sent.at("/payload/raid/bossHp").asInt();
        assertEquals((int) (300L * taken * 50 / (100L * max)), chest.at("/payload/xps/0/gained").asInt());
    }

    @Test
    void aLostRaidEarnsUpToHalfTheExperienceInProportionToTheLifeTakenFromTheBoss() {
        Boss boss = Boss.of(Boss.FULBUBULG, 3, 3);
        assertEquals(200, ExpeditionService.raidXp(200, lostWith(0, true), boss), "a victory gives everything");
        assertEquals(0, ExpeditionService.raidXp(200, lostWith(boss.hp(), false), boss), "the boss is unhurt");
        assertEquals(50, ExpeditionService.raidXp(200, lostWith(boss.hp() / 2, false), boss));
        assertEquals(75, ExpeditionService.raidXp(200, lostWith(boss.hp() / 4, false), boss));
        assertTrue(ExpeditionService.raidXp(200, lostWith(1, false), boss) < 100, "always less than half a victory");
    }

    private static RaidCombat.Result lostWith(int bossHp, boolean win) {
        return new RaidCombat.Result(win, 1000, bossHp, List.of(), List.of());
    }

    @Test
    void aRaidAsksForExactlyItsPartyOfDifferentCharacters() throws Exception {
        events.save(raid("gardakan", 1)).await().indefinitely();
        events.save(LAUNCH).await().indefinitely();
        assertEquals(400, startRaid("gardakan", "[1,2]").get("status").asInt(), "too few");
        assertEquals(3, startRaid("gardakan", "[1,2]").at("/payload/partySize").asInt());
        assertEquals(400, startRaid("gardakan", "[1,1,2]").get("status").asInt(), "the same one twice");
        assertEquals(400, startRaid("gardakan", "[1,2,3,4]").get("status").asInt(), "too many");
        assertEquals(400, startRaid("gardakan", "3").get("status").asInt());
        assertEquals(404, startRaid("morgoth", "[1,2,3]").get("status").asInt());
        assertEquals(400, startRaid("lancement", "[1,2,3]").get("status").asInt(), "not a raid");
        assertEquals(400, startEvent("gardakan").get("status").asInt(), "a raid is not sent one character");
        assertEquals(404, startRaid("gardakan", "[1,2,5]").get("status").asInt(), "a character the user does not have");
        assertTrue(stored.isEmpty());
    }

    @Test
    void aRaidIsCheckedWhenMaestroSavesIt() throws Exception {
        GameEvent e = GameEvent.parse(mapper.readTree("{\"code\":\"gardakan\",\"name\":\"Raid\",\"level\":2,"
                + "\"kind\":\"raid\",\"floors\":7,\"rewards\":{\"money\":5000,\"items\":5,\"minRarity\":\"Rare\"}}"));
        assertTrue(e.raid());
        assertEquals(1, e.floors(), "a raid is one fight");
        assertEquals(3, e.partySize());
        assertEquals("fulbubulg", e.boss());
        assertEquals("rare", e.rewardMinRarity());
        assertEquals(e, GameEvent.fromJson(mapper.valueToTree(e.toMap(NOW))), "mirrored in Redis as it is");

        GameEvent expedition = GameEvent.parse(mapper.readTree(
                "{\"code\":\"x\",\"name\":\"X\",\"level\":1,\"floors\":10,\"partySize\":3}"));
        assertFalse(expedition.raid());
        assertEquals(1, expedition.partySize(), "one character goes down the floors");
        assertNull(expedition.boss());
        assertNull(expedition.rewardMinRarity());

        assertThrows(IllegalArgumentException.class, () -> GameEvent.parse(mapper.readTree(
                "{\"code\":\"x\",\"name\":\"X\",\"level\":1,\"kind\":\"siege\"}")));
        assertThrows(IllegalArgumentException.class, () -> GameEvent.parse(mapper.readTree(
                "{\"code\":\"x\",\"name\":\"X\",\"level\":1,\"kind\":\"raid\",\"boss\":\"smaug\"}")));
        assertThrows(IllegalArgumentException.class, () -> GameEvent.parse(mapper.readTree(
                "{\"code\":\"x\",\"name\":\"X\",\"level\":1,\"kind\":\"raid\",\"partySize\":7}")));
        assertThrows(IllegalArgumentException.class, () -> GameEvent.parse(mapper.readTree(
                "{\"code\":\"x\",\"name\":\"X\",\"level\":1,\"floors\":3,\"rewards\":{\"minRarity\":\"mythic\"}}")));
        // an event mirrored before the raids is an expedition of one character
        GameEvent old = GameEvent.fromJson(mapper.readTree("{\"code\":\"x\",\"level\":2}"));
        assertFalse(old.raid());
        assertEquals(1, old.partySize());
    }

    @Test
    void theChestOfAnEventMayPromiseAnItemOfAtLeastARarity() throws Exception {
        events.save(new GameEvent("noel", "Noël", null, null, 1, "mine", 3, 0, 0, 2, 0, null, null, true, 0, null,
                null, null, null, null, GameEvent.EXPEDITION, 1, null, "epic")).await().indefinitely();
        JsonNode sent = startEvent("noel");
        assertEquals(200, sent.get("status").asInt());
        JsonNode found = open(sent.at("/payload/expeditionId").asText()).at("/payload/items");
        assertEquals(3, found.size(), "2 items, and the promised one");
        assertTrue(java.util.stream.StreamSupport.stream(found.spliterator(), false)
                .anyMatch(item -> GameEvent.RARITIES.indexOf(item.get("rarity").asText()) >= 3), found.toString());
    }

    private int nextCharacter;

    private static String digKey(String location, int caseId) {
        return location + "/" + caseId;
    }

    private JsonNode call(RequestHandler handler, String fields) throws Exception {
        JsonNode params = mapper.readTree("{\"user\":\"" + PUB + "\"," + fields + "}");
        return mapper.valueToTree(handler.handle(params).await().indefinitely());
    }

    private JsonNode dig(String fields) throws Exception {
        return call(endpoints.digCase(), "\"private_key\":\"" + PRIV + "\"," + fields);
    }

    /** Sent with the next character, unless the fields name one: the tests have 3 of them. */
    private JsonNode start(String fields) throws Exception {
        String character = fields.contains("\"character\"") ? ""
                : ",\"character\":" + (nextCharacter++ % InMemoryCrews.COUNT + 1);
        return call(endpoints.startExpedition(), "\"private_key\":\"" + PRIV + "\"," + fields + character);
    }

    /** Opens the chest once every expedition is back: an hour later. */
    private JsonNode open(String expeditionId) throws Exception {
        now = now.plus(Duration.ofHours(1));
        return openNow(expeditionId);
    }

    private JsonNode openNow(String expeditionId) throws Exception {
        return call(endpoints.generateItemsForUser(),
                "\"private_key\":\"" + PRIV + "\",\"expedition_id\":\"" + expeditionId + "\"");
    }

    private int money() {
        return sessions.get(PUB).user().money();
    }

    // ---- digCase

    private static final int DIG_COST = ExpeditionRulesTest.DIG_COST;

    @Test
    void digPaysAndKeepsTheRarity() throws Exception {
        JsonNode r = dig("\"location\":\"Mordak\",\"case_id\":3");
        assertEquals(200, r.get("status").asInt());
        int rarity = r.at("/payload/rarity").asInt(-1);
        assertTrue(rarity >= 0 && rarity <= 4, "rarity " + rarity);
        assertEquals(START_MONEY - DIG_COST, r.at("/payload/money").asInt());
        assertEquals(DIG_COST, r.at("/payload/cost").asInt());
        assertEquals(START_MONEY - DIG_COST, money());
        assertEquals(rarity, digs.get("mordak/3"));
        assertEquals(List.of(PUB), locked);
    }

    @Test
    void theCostSentByTheClientIsIgnored() throws Exception {
        assertEquals(200, dig("\"location\":\"mordak\",\"case_id\":0,\"cost\":0").get("status").asInt());
        assertEquals(START_MONEY - DIG_COST, money(), "a free dig is not free");
        assertEquals(200, dig("\"location\":\"mordak\",\"case_id\":1,\"cost\":5000").get("status").asInt());
        assertEquals(START_MONEY - 2 * DIG_COST, money(), "nor is an expensive one dearer");
        assertEquals(200, dig("\"location\":\"mordak\",\"case_id\":2,\"cost\":-1").get("status").asInt());
        assertEquals(START_MONEY - 3 * DIG_COST, money());
    }

    @RepeatedTest(20)
    void diggingACaseAgainIsFreeAndKeepsTheRarity() throws Exception {
        int first = dig("\"location\":\"mordak\",\"case_id\":3").at("/payload/rarity").asInt();

        JsonNode again = dig("\"location\":\"mordak\",\"case_id\":3");
        assertEquals(200, again.get("status").asInt());
        assertEquals(first, again.at("/payload/rarity").asInt());
        assertEquals(START_MONEY - DIG_COST, again.at("/payload/money").asInt());
        assertEquals(START_MONEY - DIG_COST, money());
    }

    @Test
    void theSameCaseOfAnotherLocationIsAnotherCase() throws Exception {
        dig("\"location\":\"mordak\",\"case_id\":3");
        dig("\"location\":\"gardakan\",\"case_id\":3");
        assertEquals(START_MONEY - 2 * DIG_COST, money());
    }

    @Test
    void digRefusesWhenTooPoor() throws Exception {
        sessions.put(PUB, new CachedSession(new UserInfo(1, PUB, DIG_COST - 1, "t", "t", "t"), "old",
                CachedSession.hashKey(PRIV)));
        JsonNode r = dig("\"location\":\"mordak\",\"case_id\":3");
        assertEquals(402, r.get("status").asInt());
        assertEquals(DIG_COST - 1, r.at("/payload/money").asInt());
        assertEquals(DIG_COST - 1, money());
        assertTrue(digs.isEmpty(), "the case stays to dig");
    }

    @Test
    void digChecksItsParameters() throws Exception {
        RequestHandler h = endpoints.digCase();
        assertEquals(401, call(h, "\"private_key\":\"bad\",\"location\":\"mordak\",\"case_id\":1,\"cost\":1").get("status").asInt());
        assertEquals(400, dig("\"location\":\"morgoth\",\"case_id\":1,\"cost\":1").get("status").asInt());
        assertEquals(400, dig("\"case_id\":1,\"cost\":1").get("status").asInt());
        assertEquals(400, dig("\"location\":\"mordak\",\"cost\":1").get("status").asInt());
        assertEquals(400, dig("\"location\":\"mordak\",\"case_id\":null,\"cost\":1").get("status").asInt());
        assertEquals(400, dig("\"location\":\"mordak\",\"case_id\":-1,\"cost\":1").get("status").asInt());
        assertEquals(400, dig("\"location\":\"mordak\",\"case_id\":24,\"cost\":1").get("status").asInt());
        assertEquals(400, dig("\"location\":\"mordak\",\"case_id\":\"1\"").get("status").asInt());
        assertTrue(digs.isEmpty());
    }

    // ---- startExpedition

    @Test
    void startPaysAndStoresTheExpedition() throws Exception {
        digs.put("gardakan/5", 2);

        JsonNode r = start("\"location\":\"Gardakan\",\"difficulty\":5,\"case_id\":5");
        assertEquals(200, r.get("status").asInt());
        assertEquals(START_MONEY - 1000, r.at("/payload/money").asInt());
        assertEquals(START_MONEY - 1000, money());
        assertTrue(sessions.get(PUB).dirty(), "the debit must be written by the next synchronization");
        assertEquals(8, r.at("/payload/itemCount").asInt());

        Expedition expedition = stored.get(r.at("/payload/expeditionId").asText());
        assertEquals("gardakan", expedition.location());
        assertEquals(5, expedition.difficulty());
        assertEquals(2, expedition.rarity());
        assertEquals(8, expedition.itemCount());
    }

    @Test
    void startForgetsItsDugCaseOnly() throws Exception {
        digs.put("gardakan/5", 2);
        digs.put("gardakan/6", 1);
        digs.put("mordak/5", 4);

        start("\"location\":\"gardakan\",\"difficulty\":1,\"case_id\":5");

        assertEquals(Map.of("gardakan/6", 1, "mordak/5", 4), digs, "the scout goes with the expedition");
    }

    @Test
    void startWithoutACaseHasNoRarity() throws Exception {
        JsonNode r = start("\"location\":\"mordak\",\"difficulty\":10");
        assertEquals(200, r.get("status").asInt());
        assertEquals(8, r.at("/payload/itemCount").asInt());
    }

    @Test
    void startWithACaseThatWasNotDugHasNoRarity() throws Exception {
        JsonNode r = start("\"location\":\"mordak\",\"difficulty\":10,\"case_id\":4");
        assertEquals(200, r.get("status").asInt());
        assertEquals(8, r.at("/payload/itemCount").asInt());
    }

    @Test
    void startRefusesWhenTooPoor() throws Exception {
        sessions.put(PUB, new CachedSession(new UserInfo(1, PUB, 999, "t", "t", "t"), "old", CachedSession.hashKey(PRIV)));
        digs.put("gardakan/5", 2);

        JsonNode r = start("\"location\":\"gardakan\",\"difficulty\":5,\"case_id\":5");
        assertEquals(402, r.get("status").asInt());
        assertEquals(999, r.at("/payload/money").asInt());
        assertEquals(999, money());
        assertFalse(sessions.get(PUB).dirty());
        assertTrue(stored.isEmpty());
        assertEquals(2, digs.get("gardakan/5"), "the case is still dug");
    }

    @Test
    void theFirstLevelIsFreeEvenForABrokeUser() throws Exception {
        sessions.put(PUB, new CachedSession(new UserInfo(1, PUB, 0, "t", "t", "t"), "old", CachedSession.hashKey(PRIV)));

        JsonNode r = start("\"location\":\"mordak\",\"difficulty\":10");
        assertEquals(200, r.get("status").asInt());
        assertEquals(0, r.at("/payload/money").asInt());
        assertEquals(1, stored.size());
    }

    @Test
    void startChecksItsParameters() throws Exception {
        RequestHandler h = endpoints.startExpedition();
        assertEquals(401, call(h, "\"private_key\":\"bad\",\"location\":\"mordak\",\"difficulty\":1,\"character\":1").get("status").asInt());
        assertEquals(400, call(h, "\"private_key\":\"" + PRIV + "\",\"location\":\"mordak\",\"difficulty\":1").get("status").asInt(),
                "an expedition needs a character");
        assertEquals(400, start("\"location\":\"mordak\",\"difficulty\":1,\"character\":0").get("status").asInt());
        assertEquals(400, start("\"location\":\"mordak\",\"difficulty\":1,\"character\":22").get("status").asInt());
        assertEquals(404, start("\"location\":\"mordak\",\"difficulty\":1,\"character\":4").get("status").asInt(),
                "a character the user does not have");
        assertEquals(401, call(h, "\"private_key\":\"bad\",\"location\":\"mordak\",\"difficulty\":1,\"character\":4").get("status").asInt());
        assertEquals(400, start("\"location\":\"mordak\",\"difficulty\":1,\"character\":\"1\"").get("status").asInt());
        assertEquals(400, start("\"location\":\"mordak\",\"difficulty\":1,\"character\":null").get("status").asInt());
        assertEquals(400, start("\"location\":\"morgoth\",\"difficulty\":1").get("status").asInt());
        assertEquals(400, start("\"difficulty\":1").get("status").asInt());
        assertEquals(400, start("\"location\":\"mordak\"").get("status").asInt());
        assertEquals(400, start("\"location\":\"mordak\",\"difficulty\":0").get("status").asInt());
        assertEquals(400, start("\"location\":\"mordak\",\"difficulty\":11").get("status").asInt());
        assertEquals(400, start("\"location\":\"mordak\",\"difficulty\":\"1\"").get("status").asInt());
        assertEquals(400, start("\"location\":\"mordak\",\"difficulty\":1,\"case_id\":24").get("status").asInt());
        assertEquals(400, start("\"location\":\"mordak\",\"difficulty\":1,\"case_id\":\"1\"").get("status").asInt());
        assertTrue(stored.isEmpty());
    }

    // ---- characters

    @Test
    void anExpeditionIsLedByItsCharacter() throws Exception {
        JsonNode r = start("\"location\":\"mordak\",\"difficulty\":1,\"character\":2");
        assertEquals(200, r.get("status").asInt());
        assertEquals(2, r.at("/payload/character").asInt());
        assertEquals(2, stored.get(r.at("/payload/expeditionId").asText()).character());
    }

    @Test
    void aCharacterLeadsOneExpeditionAtATime() throws Exception {
        JsonNode first = start("\"location\":\"mordak\",\"difficulty\":1,\"character\":2");
        int moneyAfterFirst = money();

        JsonNode again = start("\"location\":\"gardakan\",\"difficulty\":1,\"character\":2");
        assertEquals(409, again.get("status").asInt());
        assertEquals(moneyAfterFirst, money(), "nothing is paid");
        assertEquals(1, stored.size());
        assertEquals(401, call(endpoints.startExpedition(),
                "\"private_key\":\"bad\",\"location\":\"mordak\",\"difficulty\":1,\"character\":2").get("status").asInt());

        assertEquals(200, start("\"location\":\"gardakan\",\"difficulty\":1,\"character\":1").get("status").asInt());

        // the character is back once its chest is opened
        assertEquals(200, open(first.at("/payload/expeditionId").asText()).get("status").asInt());
        assertEquals(200, start("\"location\":\"gardakan\",\"difficulty\":1,\"character\":2").get("status").asInt());
    }

    @Test
    void nothingCanBeDugOrSentWhileEveryCharacterIsAway() throws Exception {
        digs.put("mordak/1", 3);
        String firstId = null;
        for (int character = 1; character <= InMemoryCrews.COUNT; character++) {
            JsonNode sent = start("\"location\":\"gardakan\",\"difficulty\":1,\"character\":" + character);
            assertEquals(200, sent.get("status").asInt());
            firstId = firstId == null ? sent.at("/payload/expeditionId").asText() : firstId;
        }
        int before = money();

        assertEquals(409, dig("\"location\":\"mordak\",\"case_id\":2,\"cost\":500").get("status").asInt());
        assertEquals(409, dig("\"location\":\"mordak\",\"case_id\":1,\"cost\":500").get("status").asInt(),
                "even a case that is already dug");
        for (int character = 1; character <= InMemoryCrews.COUNT; character++) {
            assertEquals(409, start("\"location\":\"mordak\",\"difficulty\":1,\"character\":" + character).get("status").asInt());
        }
        assertEquals(before, money());
        assertNull(digs.get("mordak/2"));
        assertEquals(401, call(endpoints.digCase(),
                "\"private_key\":\"bad\",\"location\":\"mordak\",\"case_id\":2,\"cost\":500").get("status").asInt());

        open(firstId);
        assertEquals(200, dig("\"location\":\"mordak\",\"case_id\":2").get("status").asInt());
        assertEquals(before - DIG_COST, money());
    }

    @Test
    void anExpeditionSentBeforeCharactersExistedKeepsNobodyBusy() throws Exception {
        stored.put("old", new Expedition("old", "mordak", 1, 0, 2, "t", null, null, null, null, null));
        for (int character = 1; character <= InMemoryCrews.COUNT; character++) {
            assertEquals(200, start("\"location\":\"mordak\",\"difficulty\":1,\"character\":" + character).get("status").asInt());
        }
        assertEquals(2, open("old").at("/payload/items").size());
    }

    /** Character 1 wears two luck charms and a ring without the skill. */
    private void wearLuckCharms() {
        itemLists.put(PUB, new ItemList(true, List.of(
                new ItemInfo(1, "anneau rare", "d", 0, 10, "rare", "t", "t", Map.of("slot", 7, "luk", 9, "spe1", "luck_charm")),
                new ItemInfo(2, "amulette rare", "d", 7, 10, "rare", "t", "t",
                        Map.of("slot", 8, "luk", 9, "spe1", "breakable", "spe2", "luck_charm")),
                new ItemInfo(3, "talisman rare", "d", 39, 10, "rare", "t", "t", Map.of("slot", 9, "luk", 9)))));
        assertEquals(CharacterService.Status.OK, characters.equip(PUB, PRIV, 1, 7, 1).await().indefinitely().status());
        assertEquals(CharacterService.Status.OK, characters.equip(PUB, PRIV, 1, 8, 2).await().indefinitely().status());
        assertEquals(CharacterService.Status.OK, characters.equip(PUB, PRIV, 1, 9, 3).await().indefinitely().status());
    }

    @Test
    void eachLuckCharmOfTheCharacterMayAddAnItemToTheChest() throws Exception {
        wearLuckCharms();
        // the charms work or not when the expedition is sent: its chests are drawn then
        luckRoll = 24;
        JsonNode sent = start("\"location\":\"mordak\",\"difficulty\":4,\"character\":1");
        int expected = sent.at("/payload/itemCount").asInt();

        luckRoll = 99;
        JsonNode r = open(sent.at("/payload/expeditionId").asText());
        assertEquals(200, r.get("status").asInt());
        assertEquals(expected + 2, r.at("/payload/items").size(), "one more item for each of the two charms");
    }

    @Test
    void aLuckCharmDoesNotAlwaysWork() throws Exception {
        wearLuckCharms();
        luckRoll = 25;
        JsonNode sent = start("\"location\":\"mordak\",\"difficulty\":4,\"character\":1");

        luckRoll = 0;
        JsonNode r = open(sent.at("/payload/expeditionId").asText());
        assertEquals(sent.at("/payload/itemCount").asInt(), r.at("/payload/items").size());
    }

    @Test
    void theLuckCharmsOfAnotherCharacterDoNotCount() throws Exception {
        wearLuckCharms();
        luckRoll = 0;
        JsonNode sent = start("\"location\":\"mordak\",\"difficulty\":4,\"character\":2");

        JsonNode r = open(sent.at("/payload/expeditionId").asText());
        assertEquals(sent.at("/payload/itemCount").asInt(), r.at("/payload/items").size());
    }

    // ---- generateItemsForUser

    @Test
    void openingAChestGivesTheItemsOfTheExpeditionOnce() throws Exception {
        digs.put("ondrakar/0", 1);
        JsonNode sent = start("\"location\":\"ondrakar\",\"difficulty\":5,\"case_id\":0");
        String id = sent.at("/payload/expeditionId").asText();
        int expected = sent.at("/payload/itemCount").asInt();
        locked.clear();

        JsonNode r = open(id);
        assertEquals(200, r.get("status").asInt());
        assertEquals(expected, r.at("/payload/items").size());
        assertEquals(expected, itemLists.get(PUB).items().size());
        assertTrue(stored.isEmpty(), "the expedition is over");
        assertEquals(List.of(PUB), locked);

        assertEquals(404, open(id).get("status").asInt());
        assertEquals(expected, itemLists.get(PUB).items().size(), "no item from the second opening");
    }

    @Test
    void theChestsAreDrawnWhenTheExpeditionIsSentAndOnlyTheirRarityIsTold() throws Exception {
        JsonNode sent = start("\"location\":\"mordak\",\"difficulty\":4,\"character\":2");
        Expedition expedition = stored.get(sent.at("/payload/expeditionId").asText());
        List<ItemInfo> drawn = expedition.loot();
        int itemCount = sent.at("/payload/itemCount").asInt();
        assertTrue(itemCount > 0 && itemCount < 4, "fewer items than floors");
        assertEquals(itemCount, drawn.size(), "every item is drawn when it is sent");

        JsonNode floors = sent.at("/payload/run/floors");
        boolean someEmpty = false;
        List<ItemInfo> told = new ArrayList<>();
        for (int floor = 0; floor < floors.size(); floor++) {
            JsonNode chest = floors.get(floor).get("chest");
            int count = ExpeditionRules.share(itemCount, floor + 1, 4) - ExpeditionRules.share(itemCount, floor, 4);
            if (count == 0) {
                assertTrue(chest.isNull(), "an empty chest tells nothing");
                someEmpty = true;
            } else {
                assertTrue(ItemService.isRarity(chest.asText()));
                told.add(new ItemInfo(0, "", "", 0, 0, chest.asText(), "", ""));
            }
            assertFalse(floors.get(floor).has("looted"), "nothing more of the items is sent");
        }
        assertTrue(someEmpty, "fewer items than floors: some floors have none");
        assertEquals(ItemService.bestRarity(drawn), ItemService.bestRarity(told));

        JsonNode opened = open(expedition.id());
        List<String> given = new ArrayList<>();
        opened.at("/payload/items").forEach(item -> given.add(item.get("name").asText() + "/" + item.get("rarity").asText()));
        assertEquals(drawn.stream().map(item -> item.name() + "/" + item.rarity()).toList(), given,
                "the chest gives the items drawn when it was sent");
    }

    @Test
    void theChestsOfTheFloorsADeadCharacterNeverReachedAreEmpty() throws Exception {
        JsonNode r = startGuarded("\"location\":\"ondrakar\",\"difficulty\":10,\"character\":2");
        int completed = r.at("/payload/run/floorsCompleted").asInt();
        assertTrue(r.at("/payload/run/floors/" + completed + "/chest").isNull());
        assertEquals(13 * completed / 10, stored.get(r.at("/payload/expeditionId").asText()).loot().size());
    }

    // ---- obstacles and fights

    /** Endpoints where a monster keeps every chest, and nothing else stands in the way. */
    private ExpeditionEndpoints guarded() {
        return new ExpeditionEndpoints(new ExpeditionService(store, users, items, lock, rules, characters,
                ExpeditionRulesTest.obstacles(2, 0, 0, 100), new Random(11)).withClock(clock), rules, characters,
                events, users);
    }

    private JsonNode startGuarded(String fields) throws Exception {
        return call(guarded().startExpedition(), "\"private_key\":\"" + PRIV + "\"," + fields);
    }

    @Test
    void anExpeditionWithoutObstacleGoesToItsEnd() throws Exception {
        JsonNode r = start("\"location\":\"ondrakar\",\"difficulty\":10,\"character\":2");
        JsonNode run = r.at("/payload/run");
        assertEquals(84, run.get("maxHp").asInt(), "Brok: 60 + 8 * 3 of constitution");
        assertEquals(10, run.get("floorsCompleted").asInt());
        assertFalse(run.get("dead").asBoolean());
        assertEquals(10, run.get("floors").size());
        assertTrue(run.at("/floors/0/encounters").isEmpty());

        Expedition expedition = stored.get(r.at("/payload/expeditionId").asText());
        assertEquals(10, expedition.floorsCompleted());
        assertEquals(0, expedition.bonusItems());

        JsonNode opened = open(expedition.id());
        assertEquals(10, opened.at("/payload/floors").asInt());
        assertEquals(10, opened.at("/payload/floorsCompleted").asInt());
    }

    @Test
    void theReplyTellsTheFightsOfTheExpedition() throws Exception {
        JsonNode r = startGuarded("\"location\":\"mordak\",\"difficulty\":1,\"character\":1");
        assertEquals(200, r.get("status").asInt());
        JsonNode guardian = r.at("/payload/run/floors/0/encounters/0");
        assertEquals("guardian", guardian.get("type").asText());
        assertEquals(100, guardian.get("position").asInt());
        assertTrue(guardian.at("/monster/name").asText().endsWith("gardien du coffre"));
        assertEquals(guardian.at("/monster/hp").asInt(), guardian.get("hp").asInt());
        assertTrue(guardian.at("/monster/attack").asInt() > 0);
        assertFalse(guardian.at("/monster/kind").asText().isEmpty());

        JsonNode fight = guardian.get("fight");
        assertEquals(84, fight.get("hpStart").asInt(), "Kentucky Johanes: 60 + 8 * 3 of constitution");
        assertEquals(fight.get("duration").asInt(), guardian.get("duration").asInt());
        JsonNode events = fight.get("events");
        assertTrue(events.size() > 1);
        JsonNode last = events.get(events.size() - 1);
        assertEquals(fight.get("win").asBoolean() ? 0 : last.get("monsterHp").asInt(), last.get("monsterHp").asInt());
        for (JsonNode event : events) {
            assertEquals("hit", event.get("type").asText(), "Kentucky has no skill");
            assertTrue(Set.of("c", "m").contains(event.get("by").asText()));
            assertTrue(event.get("amount").asInt() > 0);
            assertTrue(event.has("hp") && event.has("monsterHp") && event.has("t"));
        }
    }

    @Test
    void aCharacterThatDiesBringsBackWhatItFoundBefore() throws Exception {
        // Brok cannot go through ten guardians of Ondrakar: he dies on the way
        JsonNode r = startGuarded("\"location\":\"ondrakar\",\"difficulty\":10,\"character\":2");
        JsonNode run = r.at("/payload/run");
        assertTrue(run.get("dead").asBoolean());
        int completed = run.get("floorsCompleted").asInt();
        assertTrue(completed < 10);
        assertEquals(completed + 1, run.get("floors").size());
        assertEquals(0, run.at("/floors/" + completed + "/hpEnd").asInt());
        // 10 floors * (0.5 + 0.25 * 3): 13 items for the whole expedition; 10 * 10 * 3 points of experience
        assertEquals(13, r.at("/payload/itemCount").asInt());
        assertEquals(300 * completed / 10, r.at("/payload/xp").asInt());
        assertEquals(START_MONEY - 3000, money(), "the expedition is paid in full");

        Expedition expedition = stored.get(r.at("/payload/expeditionId").asText());
        assertEquals(completed, expedition.floorsCompleted());

        JsonNode opened = open(expedition.id());
        assertEquals(200, opened.get("status").asInt());
        assertEquals(13 * completed / 10, opened.at("/payload/items").size());
        assertEquals(300 * completed / 10, opened.at("/payload/xp/gained").asInt());
        assertEquals(10, opened.at("/payload/floors").asInt());
        assertEquals(completed, opened.at("/payload/floorsCompleted").asInt());
        assertTrue(stored.isEmpty(), "the character is back, dead or not");
    }

    @Test
    void aCharacterThatDiesOnTheFirstFloorBringsBackNothing() throws Exception {
        wearLuckCharms();
        luckRoll = 0;
        stored.put("lost", new Expedition("lost", "ondrakar", 10, 0, 13, "t", 1, 0, 0, 0, null));

        JsonNode opened = open("lost");
        assertEquals(200, opened.get("status").asInt());
        assertTrue(opened.at("/payload/items").isEmpty(), "not even the items of the luck charms");
        assertEquals(0, opened.at("/payload/xp/gained").asInt());
        assertEquals(0, opened.at("/payload/floorsCompleted").asInt());
    }

    @Test
    void theItemsOfTheSkillsAreAddedToTheChest() throws Exception {
        stored.put("looted", new Expedition("looted", "mordak", 4, 0, 3, "t", 1, 40, 2, 2, null));
        // half of the 3 items of the 4 floors, rounded down, and the 2 items of the skills
        assertEquals(3, open("looted").at("/payload/items").size());
    }

    // ---- quests

    @Test
    void theQuestsCountADigAndWhatAnOpenedChestBrings() throws Exception {
        List<Map<Metric, Integer>> counted = new ArrayList<>();
        QuestTracker tracker = (publicKey, amounts) -> {
            assertEquals(PUB, publicKey);
            counted.add(amounts);
            return Uni.createFrom().voidItem();
        };
        // a monster keeps every chest, and nothing else stands in the way
        ExpeditionEndpoints tracked = new ExpeditionEndpoints(new ExpeditionService(store, users, items, lock, rules,
                characters, ExpeditionRulesTest.obstacles(2, 0, 0, 100), new Random(11), tracker).withClock(clock),
                rules, characters, events, users);
        String key = "\"private_key\":\"" + PRIV + "\",";

        call(tracked.digCase(), key + "\"location\":\"mordak\",\"case_id\":3,\"cost\":500");
        call(tracked.digCase(), key + "\"location\":\"mordak\",\"case_id\":3,\"cost\":500");
        assertEquals(List.of(Map.of(Metric.DIGS, 1)), counted, "digging the same case again counts for nothing");
        counted.clear();

        JsonNode sent = call(tracked.startExpedition(),
                key + "\"location\":\"mordak\",\"difficulty\":2,\"character\":1");
        assertTrue(counted.isEmpty(), "an expedition only counts once its chest is opened");
        int completed = sent.at("/payload/run/floorsCompleted").asInt();
        int fights = 0;
        for (JsonNode floor : sent.at("/payload/run/floors")) {
            fights += floor.get("encounters").size();
        }
        assertTrue(fights > 0);

        now = now.plus(Duration.ofHours(1));
        JsonNode opened = call(tracked.generateItemsForUser(),
                key + "\"expedition_id\":\"" + sent.at("/payload/expeditionId").asText() + "\"");
        assertEquals(1, counted.size());
        Map<Metric, Integer> amounts = counted.get(0);
        assertEquals(1, amounts.get(Metric.EXPEDITIONS));
        assertEquals(completed, amounts.get(Metric.FLOORS));
        assertEquals(completed == 2 ? 1 : 0, amounts.get(Metric.CLEARS));
        assertEquals(fights, amounts.get(Metric.MONSTERS));
        assertEquals(opened.at("/payload/items").size(), amounts.get(Metric.ITEMS));
        assertEquals(0, amounts.get(Metric.EQUIPMENT));
        assertEquals(0, amounts.get(Metric.RAIDS));
    }

    /** How often each of these was counted, by a service that keeps the maps of the story. */
    private final Map<Metric, Integer> counts = new java.util.EnumMap<>(Metric.class);

    private ExpeditionEndpoints counting() {
        QuestTracker tracker = (publicKey, amounts) -> {
            amounts.forEach((metric, amount) -> counts.merge(metric, amount, Integer::sum));
            return Uni.createFrom().voidItem();
        };
        return new ExpeditionEndpoints(new ExpeditionService(store, users, items, lock, rules, characters,
                ExpeditionRulesTest.NO_OBSTACLE, luck, tracker).withEvents(events).withClock(clock)
                .withStory(story.rules(), story.store()), rules, characters, events, users);
    }

    @Test
    void aRaidCountsWhoeverWins() throws Exception {
        events.save(raid("gardakan", 1)).await().indefinitely();
        ExpeditionEndpoints counting = counting();
        // the party wears nothing: it may well lose
        JsonNode sent = call(counting.startRaid(), "\"private_key\":\"" + PRIV
                + "\",\"event\":\"gardakan\",\"characters\":[1,2,3]");
        assertEquals(200, sent.get("status").asInt(), sent.toString());
        assertNull(counts.get(Metric.RAIDS), "not before its chest is opened");
        assertEquals(200, openIn(counting, sent).get("status").asInt());
        assertEquals(1, counts.get(Metric.RAIDS));
        assertNull(counts.get(Metric.NEW_CASES));
    }

    private void explore(ExpeditionEndpoints story, int caseId) throws Exception {
        JsonNode sent = startIn(story, "\"location\":\"mordak\",\"difficulty\":1,\"case_id\":" + caseId);
        assertEquals(200, sent.get("status").asInt(), sent.toString());
        assertTrue(openIn(story, sent).at("/payload/map/completed").asBoolean());
    }

    @Test
    void aCaseOfTheStoryIsNewOnce() throws Exception {
        ExpeditionEndpoints counting = counting();
        explore(counting, VILLAGE);
        assertEquals(1, counts.get(Metric.NEW_CASES));
        explore(counting, VILLAGE);
        assertEquals(1, counts.get(Metric.NEW_CASES), "already done");
        explore(counting, VILLAGE + 1);
        assertEquals(2, counts.get(Metric.NEW_CASES));
    }

    @Test
    void anyCaseCountsOnceTooFewNewOnesAreLeft() throws Exception {
        ExpeditionEndpoints counting = counting();
        // 21 cases of Mordak done, the next region still closed: 3 new ones are left, enough for the journal
        played("mordak", 20, 1);
        explore(counting, 0);
        assertNull(counts.get(Metric.NEW_CASES));
        played("mordak", 20, 2);
        explore(counting, 0);
        assertEquals(1, counts.get(Metric.NEW_CASES), "2 new ones are left");
        // everything is done in Mordak, but the next region is open
        played("mordak", 24, 0);
        explore(counting, 0);
        assertEquals(1, counts.get(Metric.NEW_CASES));
        played("mordak", 24, 0, "gardakan", 24, 0, "ondrakar", 24, 0, "vulkarak", 24, 0);
        explore(counting, 0);
        assertEquals(2, counts.get(Metric.NEW_CASES), "nothing is new any more");
    }

    @Test
    void theEquipmentOfTheCharacterFightsWithIt() throws Exception {
        itemLists.put(PUB, new ItemList(true, List.of(
                new ItemInfo(1, "épée épique", "d", 91, 10, "epic", "t", "t",
                        Map.of("slot", 3, "for", 30, "spe1", "ambush")),
                new ItemInfo(2, "armure épique", "d", 126, 10, "epic", "t", "t",
                        Map.of("slot", 2, "con", 30, "spe1", "tough")))));
        assertEquals(CharacterService.Status.OK, characters.equip(PUB, PRIV, 1, 3, 1).await().indefinitely().status());
        assertEquals(CharacterService.Status.OK, characters.equip(PUB, PRIV, 1, 2, 2).await().indefinitely().status());

        JsonNode r = startGuarded("\"location\":\"mordak\",\"difficulty\":1,\"character\":1");
        // (60 + 8 * 33) * 1.01: +1 % of life for an item that carries the skill
        assertEquals(327, r.at("/payload/run/maxHp").asInt());
        JsonNode first = r.at("/payload/run/floors/0/encounters/0/fight/events/0");
        assertEquals("ambush", first.get("skill").asText());
        assertEquals(0, first.get("t").asInt());
        assertTrue(r.at("/payload/run/floors/0/encounters/0/fight/win").asBoolean());
    }

    // ---- experience

    @Test
    void theCharacterOfTheExpeditionEarnsItsExperience() throws Exception {
        digs.put("gardakan/5", 2);
        JsonNode sent = start("\"location\":\"gardakan\",\"difficulty\":5,\"case_id\":5,\"character\":2");
        // 5 floors * 10 * level 2 * (1 + 2 / 4)
        assertEquals(150, sent.at("/payload/xp").asInt());

        JsonNode xp = open(sent.at("/payload/expeditionId").asText()).at("/payload/xp");
        assertEquals(2, xp.get("character").asInt());
        assertEquals(150, xp.get("gained").asInt());
        assertEquals(1, xp.get("levelBefore").asInt());
        assertEquals(2, xp.get("level").asInt());
        assertEquals(50, xp.get("xp").asInt());
        assertEquals(200, xp.get("xpNext").asInt());
        // Brok, rank D: one point at each level, for his best stat
        assertEquals("{\"for\":2,\"con\":3,\"agi\":1,\"luk\":1}", xp.get("statsBefore").toString());
        assertEquals("{\"for\":2,\"con\":4,\"agi\":1,\"luk\":1}", xp.get("stats").toString());

        assertEquals(150, crews.cache.get(PUB).xp(2));
        assertEquals(0, crews.cache.get(PUB).xp(1), "the others earn nothing");
        assertTrue(crews.cache.get(PUB).dirty(), "the experience must be written by the next synchronization");

        JsonNode brok = mapper.valueToTree(characters.list(PUB, PRIV).await().indefinitely().characters().get(1).toMap());
        assertEquals(2, brok.get("level").asInt());
        assertEquals(50, brok.get("xp").asInt());
        assertEquals(200, brok.get("xpNext").asInt());
        assertEquals(4, brok.at("/stats/con").asInt());
    }

    private ExpeditionEndpoints boosted(XpBoostService boosts, int potionChance) {
        return new ExpeditionEndpoints(
                new ExpeditionService(store, users, items, lock, rules, characters, ExpeditionRulesTest.NO_OBSTACLE,
                        luck).withEvents(events).withClock(clock).withXpBoosts(boosts, potionChance),
                rules, characters, events, users);
    }

    private XpBoostService xpBoosts() {
        return new XpBoostService(new InMemoryXpBoosts(), users, items, lock, 1.5, Duration.ofMinutes(30))
                .withClock(clock);
    }

    @Test
    void theExperienceBonusWhenTheChestIsOpenedRaisesTheExperience() throws Exception {
        XpBoostService boosts = xpBoosts();
        ExpeditionEndpoints boosted = boosted(boosts, 0);
        JsonNode sent = call(boosted.startExpedition(),
                "\"private_key\":\"" + PRIV + "\",\"location\":\"mordak\",\"difficulty\":4,\"character\":1");
        // the bonus counts when the chest is opened, not when the expedition is sent
        boosts.extendLocked(PUB, Duration.ofHours(2)).await().indefinitely();
        now = now.plus(Duration.ofHours(1));
        JsonNode xp = call(boosted.generateItemsForUser(), "\"private_key\":\"" + PRIV + "\",\"expedition_id\":\""
                + sent.at("/payload/expeditionId").asText() + "\"").at("/payload/xp");
        assertEquals(60, xp.get("gained").asInt(), "40 x 1.5");
        assertEquals(60, crews.cache.get(PUB).xp(1));
    }

    @Test
    void anExpeditionDoneToItsEndMayBringBackAPotionOfExperience() throws Exception {
        ExpeditionEndpoints boosted = boosted(xpBoosts(), 1000);
        JsonNode sent = call(boosted.startExpedition(),
                "\"private_key\":\"" + PRIV + "\",\"location\":\"mordak\",\"difficulty\":4,\"character\":1");
        now = now.plus(Duration.ofHours(1));
        JsonNode found = call(boosted.generateItemsForUser(), "\"private_key\":\"" + PRIV
                + "\",\"expedition_id\":\"" + sent.at("/payload/expeditionId").asText() + "\"").at("/payload/items");
        long potions = 0;
        for (JsonNode item : found) {
            if (XpPotion.NAME.equals(item.get("name").asText())) {
                potions++;
                assertEquals(XpPotion.GRAPHICS, item.get("graphics").asInt());
                assertTrue(item.get("stats").isNull());
            }
        }
        assertEquals(1, potions);
    }

    @Test
    void experienceAddsUpFromAnExpeditionToTheNext() throws Exception {
        for (int i = 0; i < 3; i++) {
            JsonNode sent = start("\"location\":\"mordak\",\"difficulty\":4,\"character\":1");
            JsonNode xp = open(sent.at("/payload/expeditionId").asText()).at("/payload/xp");
            assertEquals(40, xp.get("gained").asInt());
            assertEquals(i < 2 ? 1 : 2, xp.get("level").asInt());
        }
        assertEquals(120, crews.cache.get(PUB).xp(1));
    }

    @Test
    void aCharacterAtTheHighestLevelEarnsNothing() throws Exception {
        JsonNode sent = start("\"location\":\"ondrakar\",\"difficulty\":10,\"character\":3");
        crews.cache.put(PUB, crews.cache.get(PUB).withXp(3, 494990));

        JsonNode xp = open(sent.at("/payload/expeditionId").asText()).at("/payload/xp");
        assertEquals(10, xp.get("gained").asInt(), "only what was left to earn");
        assertEquals(99, xp.get("levelBefore").asInt());
        assertEquals(100, xp.get("level").asInt());
        assertEquals(0, xp.get("xpNext").asInt());

        sent = start("\"location\":\"ondrakar\",\"difficulty\":10,\"character\":3");
        xp = open(sent.at("/payload/expeditionId").asText()).at("/payload/xp");
        assertEquals(0, xp.get("gained").asInt());
        assertEquals(100, xp.get("level").asInt());
        assertEquals(495000, crews.cache.get(PUB).xp(3));
    }

    @Test
    void anExpeditionWithoutCharacterGivesNoExperience() throws Exception {
        stored.put("old", new Expedition("old", "mordak", 1, 0, 2, "t", null, null, null, null, null));
        JsonNode r = open("old");
        assertEquals(200, r.get("status").asInt());
        assertTrue(r.at("/payload/xp").isNull());
    }

    @Test
    void anExpeditionSentBeforeTheLevelsGivesTheExperienceOfItsFloors() throws Exception {
        stored.put("old", new Expedition("old", "gardakan", 3, 4, 2, "t", 1, null, null, null, null));
        // 3 floors * 10 * level 2 * (1 + 4 / 4)
        assertEquals(120, open("old").at("/payload/xp/gained").asInt());
    }

    @Test
    void openingChecksItsParameters() throws Exception {
        String id = start("\"location\":\"mordak\",\"difficulty\":1").at("/payload/expeditionId").asText();

        RequestHandler h = endpoints.generateItemsForUser();
        assertEquals(401, call(h, "\"private_key\":\"bad\",\"expedition_id\":\"" + id + "\"").get("status").asInt());
        assertEquals(400, call(h, "\"private_key\":\"" + PRIV + "\"").get("status").asInt());
        assertEquals(400, call(h, "\"private_key\":\"" + PRIV + "\",\"nb\":100").get("status").asInt());
        assertEquals(404, open("unknown").get("status").asInt());
        assertEquals(1, stored.size(), "the expedition is still under way");
    }

    // ---- durations

    @Test
    void theReplyTellsHowLongTheExpeditionTakes() throws Exception {
        // no obstacle: on each floor, the walk then the pause at the chest
        JsonNode r = start("\"location\":\"mordak\",\"difficulty\":2");
        assertEquals(NOW.plusMillis(2 * (15000 + 1500)).toString(), r.at("/payload/readyAt").asText());
        assertEquals(NOW.plusMillis(2 * (5000 + 1500) - 1000).toString(), r.at("/payload/fastestAt").asText(),
                "walking three times faster, less the tolerance");
        assertEquals(15000, r.at("/payload/timing/walkMs").asInt());
        assertEquals(3.0, r.at("/payload/timing/maxBoost").asDouble());

        Expedition stored = this.stored.get(r.at("/payload/expeditionId").asText());
        assertEquals(r.at("/payload/readyAt").asText(), stored.readyAt());
        assertEquals(NOW.toString(), stored.createdAt());
    }

    @Test
    void aChestCannotBeOpenedBeforeTheExpeditionIsBack() throws Exception {
        JsonNode sent = start("\"location\":\"mordak\",\"difficulty\":2");
        String id = sent.at("/payload/expeditionId").asText();
        Instant fastest = Instant.parse(sent.at("/payload/fastestAt").asText());

        JsonNode early = openNow(id);
        assertEquals(409, early.get("status").asInt());
        assertEquals(sent.at("/payload/readyAt").asText(), early.at("/payload/readyAt").asText());
        now = fastest.minusMillis(1);
        assertEquals(409, openNow(id).get("status").asInt());
        assertEquals(1, stored.size(), "still under way");
        assertNull(itemLists.get(PUB), "nothing given");

        now = fastest;
        assertEquals(200, openNow(id).get("status").asInt(), "the fastest player opens it now");
    }

    @Test
    void theCharactersTellWhenTheirExpeditionComesBack() throws Exception {
        JsonNode sent = start("\"location\":\"mordak\",\"difficulty\":1,\"character\":2");
        JsonNode brok = mapper.valueToTree(characters.list(PUB, PRIV).await().indefinitely().characters().get(1).toMap());
        assertEquals(sent.at("/payload/expeditionId").asText(), brok.get("expeditionId").asText());
        assertEquals(sent.at("/payload/readyAt").asText(), brok.get("expeditionReadyAt").asText());
    }

    @Test
    void anExpeditionSentBeforeTheDurationsOpensAtOnce() throws Exception {
        stored.put("old", new Expedition("old", "mordak", 1, 0, 2, "t", 1, 10, 1, 0, 0));
        assertEquals(200, openNow("old").get("status").asInt());
    }

    @Test
    void theFightsAndTheDeathTakeTheirTime() throws Exception {
        // a guardian keeps every chest: the character walks to it, fights, and dies on the way at Ondrakar
        JsonNode r = startGuarded("\"location\":\"ondrakar\",\"difficulty\":10,\"character\":2");
        long fixed = 0;
        long walk = 0;
        for (JsonNode floor : r.at("/payload/run/floors")) {
            boolean died = false;
            for (JsonNode encounter : floor.get("encounters")) {
                fixed += encounter.get("duration").asInt();
                if (!encounter.at("/fight/win").asBoolean()) {
                    died = true;
                    fixed += 2000;
                    break;
                }
                fixed += 350;
            }
            walk += 15000;
            fixed += died ? 0 : 1500;
        }
        assertTrue(r.at("/payload/run/dead").asBoolean());
        assertEquals(NOW.plusMillis(fixed + walk).toString(), r.at("/payload/readyAt").asText());
        assertEquals(NOW.plusMillis(fixed + walk / 3 - 1000).toString(), r.at("/payload/fastestAt").asText());
    }

    // ---- tutorial

    private final InMemoryTutorials tutorialSteps = new InMemoryTutorials();

    private JsonNode startTutorial() throws Exception {
        endpoints.tutorials = tutorialSteps.service();
        return call(endpoints.startTutorialExpedition(), "\"private_key\":\"" + PRIV + "\"");
    }

    @Test
    void theExpeditionOfTheTutorialIsAlwaysTheSameAndLeavesOnce() throws Exception {
        tutorialSteps.steps.put(1, Tutorial.EXPEDITION);

        JsonNode sent = startTutorial();
        assertEquals(200, sent.get("status").asInt());
        assertEquals(START_MONEY, sent.at("/payload/money").asInt(), "free");
        assertEquals(Tutorial.CHARACTER, sent.at("/payload/character").asInt());
        assertEquals(Tutorial.FLOORS, sent.at("/payload/floors").asInt());
        assertEquals("mordak", sent.at("/payload/location").asText(), "the location of level 1");
        JsonNode run = sent.at("/payload/run");
        assertFalse(run.get("dead").asBoolean());
        assertEquals(2, run.get("floorsCompleted").asInt());
        assertEquals("barricade", run.at("/floors/0/encounters/0/type").asText());
        assertEquals("monster", run.at("/floors/1/encounters/0/type").asText());
        assertEquals("rat", run.at("/floors/1/encounters/0/monster/kind").asText());
        assertTrue(run.at("/floors/1/encounters/0/fight/win").asBoolean());
        assertEquals("uncommon", run.at("/floors/0/chest").asText());
        assertEquals("rare", run.at("/floors/1/chest").asText());
        assertEquals(Tutorial.CHEST, tutorialSteps.steps.get(1), "the engine moves the step");

        assertEquals(409, startTutorial().get("status").asInt(), "only once");

        JsonNode chest = open(sent.at("/payload/expeditionId").asText());
        assertEquals(200, chest.get("status").asInt());
        List<String> names = new ArrayList<>();
        chest.at("/payload/items").forEach(item -> names.add(item.get("name").asText()));
        assertEquals(Tutorial.chests("t").stream().flatMap(List::stream).map(ItemInfo::name).toList(), names);
        assertTrue(chest.at("/payload/items/2/stats/slot").isInt(), "the machete is an equipment");
        assertTrue(chest.at("/payload/items/0/id").asInt() > 0, "the items get their ids");
    }

    @Test
    void theChestOfATutorialSentByAnOlderEngineGivesTheItemsWithTheirKeys() throws Exception {
        tutorialSteps.steps.put(1, Tutorial.EXPEDITION);
        String id = startTutorial().at("/payload/expeditionId").asText();
        // as an older engine stored it: texts instead of keys
        Expedition sent = stored.get(id);
        stored.put(id, sent.withLoot(sent.loot().stream().map(i -> new ItemInfo(0, "un texte", "un autre texte",
                i.graphics(), i.price(), i.rarity(), i.createdAt(), i.updatedAt(), i.stats())).toList()));

        JsonNode chest = open(id);

        assertEquals(200, chest.get("status").asInt());
        List<String> names = new ArrayList<>();
        chest.at("/payload/items").forEach(item -> names.add(item.get("name").asText()));
        assertEquals(Tutorial.chests("t").stream().flatMap(List::stream).map(ItemInfo::name).toList(), names);
    }

    @Test
    void anOlderAccountOrAStrangerCannotSendTheExpeditionOfTheTutorial() throws Exception {
        assertEquals(409, startTutorial().get("status").asInt(), "no step: the tutorial is over");
        tutorialSteps.steps.put(1, Tutorial.EXPEDITION);
        assertEquals(401, call(endpoints.startTutorialExpedition(), "\"private_key\":\"bad\"").get("status").asInt());
        assertEquals(Tutorial.EXPEDITION, tutorialSteps.steps.get(1));
    }

    @Test
    void theStepComesBackWhenKentuckyCannotLeave() throws Exception {
        tutorialSteps.steps.put(1, Tutorial.EXPEDITION);
        assertEquals(200, start("\"location\":\"mordak\",\"difficulty\":1,\"character\":1").get("status").asInt());

        assertEquals(409, startTutorial().get("status").asInt(), "Kentucky is on another expedition");
        assertEquals(Tutorial.EXPEDITION, tutorialSteps.steps.get(1), "the tutorial can send it later");
    }

    // ---- story mode

    /** No treasure map is found in the chests, unless a test asks for its own chances. */
    private InMemoryStory story = new InMemoryStory(0, 0, 0, 0);
    private static final int VILLAGE = 8;

    private ExpeditionEndpoints storyEndpoints() {
        ExpeditionEndpoints story = new ExpeditionEndpoints(
                new ExpeditionService(store, users, items, lock, rules, characters, ExpeditionRulesTest.NO_OBSTACLE,
                        luck).withEvents(events).withClock(clock).withStory(this.story.rules(), this.story.store()),
                rules, characters, events, users);
        story.tutorials = tutorialSteps.service();
        return story;
    }

    private JsonNode startIn(ExpeditionEndpoints story, String fields) throws Exception {
        String character = fields.contains("\"character\"") ? ""
                : ",\"character\":" + (nextCharacter++ % InMemoryCrews.COUNT + 1);
        return call(story.startExpedition(), "\"private_key\":\"" + PRIV + "\"," + fields + character);
    }

    private JsonNode openIn(ExpeditionEndpoints story, JsonNode sent) throws Exception {
        now = now.plus(Duration.ofHours(1));
        return call(story.generateItemsForUser(), "\"private_key\":\"" + PRIV + "\",\"expedition_id\":\""
                + sent.at("/payload/expeditionId").asText() + "\"");
    }

    private JsonNode mapOf(ExpeditionEndpoints story) throws Exception {
        return call(story.getMap(), "\"private_key\":\"" + PRIV + "\",\"location\":\"mordak\"");
    }

    /**
     * For each region: its name, how many cases the player finished (the first ones) and how many more it completed
     * without finishing them.
     */
    private void played(Object... regionsAndCounts) {
        Map<String, org.bogomips.treasureInc.engine.story.StoryMap.State> maps = new java.util.HashMap<>();
        for (int i = 0; i < regionsAndCounts.length; i += 3) {
            Set<Integer> revealed = new java.util.TreeSet<>(Set.of(VILLAGE));
            Map<Integer, Integer> passes = new java.util.HashMap<>();
            int finished = (Integer) regionsAndCounts[i + 1];
            for (int c = 0; c < finished + (Integer) regionsAndCounts[i + 2]; c++) {
                revealed.add(c);
                passes.put(c, c < finished ? 4 : 3);
            }
            maps.put((String) regionsAndCounts[i], new org.bogomips.treasureInc.engine.story.StoryMap.State(revealed, passes));
        }
        this.story.cached.put(PUB, new org.bogomips.treasureInc.engine.story.StoryStore.Atlas(maps, false));
    }

    @Test
    void aLockedLocationCanBeReadButNeitherScoutedNorSent() throws Exception {
        ExpeditionEndpoints story = storyEndpoints();
        played("mordak", 23, 1);
        JsonNode map = call(story.getMap(), "\"private_key\":\"" + PRIV + "\",\"location\":\"gardakan\"");
        assertEquals(200, map.get("status").asInt(), "its map can be read");
        assertFalse(map.at("/payload/unlocked").asBoolean());
        assertEquals("mordak", map.at("/payload/unlockAfter").asText());
        assertEquals(23, map.at("/payload/unlockProgress").asInt(), "24 completed, but only 23 finished");
        assertEquals(24, map.at("/payload/unlockCompleted").asInt());
        JsonNode sent = startIn(story, "\"location\":\"gardakan\",\"difficulty\":10,\"case_id\":" + VILLAGE);
        assertEquals(403, sent.get("status").asInt());
        assertEquals("location_closed", sent.at("/payload/reason").asText());
        JsonNode dug = call(story.digCase(), "\"private_key\":\"" + PRIV + "\",\"location\":\"gardakan\",\"case_id\":"
                + VILLAGE);
        assertEquals(403, dug.get("status").asInt());
        assertEquals("location_closed", dug.at("/payload/reason").asText());
        JsonNode mordak = mapOf(story);
        assertTrue(mordak.at("/payload/unlocked").asBoolean(), "the first location is open from the start");
        assertTrue(mordak.at("/payload/unlockAfter").isNull());
    }

    @Test
    void theWholeMapFinishedUnlocksTheNextLocationOnly() throws Exception {
        ExpeditionEndpoints story = storyEndpoints();
        played("mordak", 24, 0);
        JsonNode map = call(story.getMap(), "\"private_key\":\"" + PRIV + "\",\"location\":\"gardakan\"");
        assertTrue(map.at("/payload/unlocked").asBoolean());
        assertEquals(200, call(story.digCase(), "\"private_key\":\"" + PRIV + "\",\"location\":\"gardakan\",\"case_id\":"
                + VILLAGE).get("status").asInt(), "a scout can go to Gardakan");
        JsonNode ondrakar = startIn(story, "\"location\":\"ondrakar\",\"difficulty\":10,\"case_id\":" + VILLAGE);
        assertEquals(403, ondrakar.get("status").asInt(), "Ondrakar waits for the 24 cases of Gardakan");
        assertEquals(200, startIn(story, "\"location\":\"gardakan\",\"difficulty\":10,\"case_id\":" + VILLAGE)
                .get("status").asInt());
    }

    @Test
    void theChainGoesOnFromGardakanToOndrakar() throws Exception {
        ExpeditionEndpoints story = storyEndpoints();
        played("mordak", 24, 0, "gardakan", 24, 0);
        JsonNode map = call(story.getMap(), "\"private_key\":\"" + PRIV + "\",\"location\":\"ondrakar\"");
        assertTrue(map.at("/payload/unlocked").asBoolean());
        assertEquals("gardakan", map.at("/payload/unlockAfter").asText());
        assertEquals(200, startIn(story, "\"location\":\"ondrakar\",\"difficulty\":10,\"case_id\":" + VILLAGE)
                .get("status").asInt());
    }

    @Test
    void vulkarakOpensOnceTheWholeMapOfOndrakarIsFinished() throws Exception {
        ExpeditionEndpoints story = storyEndpoints();
        played("mordak", 24, 0, "gardakan", 24, 0, "ondrakar", 23, 1);
        JsonNode map = call(story.getMap(), "\"private_key\":\"" + PRIV + "\",\"location\":\"vulkarak\"");
        assertFalse(map.at("/payload/unlocked").asBoolean());
        assertEquals("ondrakar", map.at("/payload/unlockAfter").asText());
        assertEquals(23, map.at("/payload/unlockProgress").asInt());
        assertEquals(24, map.at("/payload/unlockCompleted").asInt());
        String send = "\"location\":\"vulkarak\",\"difficulty\":10,\"case_id\":" + VILLAGE;
        assertEquals(403, startIn(story, send).get("status").asInt(), "one case of Ondrakar is not finished");

        played("mordak", 24, 0, "gardakan", 24, 0, "ondrakar", 24, 0);
        map = call(story.getMap(), "\"private_key\":\"" + PRIV + "\",\"location\":\"vulkarak\"");
        assertTrue(map.at("/payload/unlocked").asBoolean());
        assertEquals(200, startIn(story, send).get("status").asInt());
    }

    @Test
    void eachLocationHasItsOwnFogOfWar() throws Exception {
        ExpeditionEndpoints story = storyEndpoints();
        this.story.cached.put(PUB, new org.bogomips.treasureInc.engine.story.StoryStore.Atlas(Map.of("mordak",
                new org.bogomips.treasureInc.engine.story.StoryMap.State(Set.of(VILLAGE, 2, 7, 9, 14), Map.of(VILLAGE, 1))), false));
        assertTrue(mapOf(story).at("/payload/cases").get(9).get("revealed").asBoolean(), "revealed at Mordak");
        JsonNode gardakan = call(story.getMap(), "\"private_key\":\"" + PRIV + "\",\"location\":\"gardakan\"");
        assertEquals("gardakan", gardakan.at("/payload/region").asText());
        for (JsonNode c : gardakan.at("/payload/cases")) {
            assertEquals(c.get("case").asInt() == VILLAGE, c.get("revealed").asBoolean(), "only the village at Gardakan");
        }
        assertEquals(0, gardakan.at("/payload/cases").get(VILLAGE).get("passes").asInt());
    }

    @Test
    void theMapStartsWithTheVillageOnly() throws Exception {
        JsonNode map = mapOf(storyEndpoints());
        assertEquals(200, map.get("status").asInt());
        assertEquals("mordak", map.at("/payload/region").asText());
        assertEquals(6, map.at("/payload/columns").asInt());
        assertEquals(4, map.at("/payload/rows").asInt());
        assertEquals(VILLAGE, map.at("/payload/village").asInt());
        JsonNode cases = map.at("/payload/cases");
        assertEquals(24, cases.size());
        for (JsonNode c : cases) {
            assertEquals(c.get("case").asInt() == VILLAGE, c.get("revealed").asBoolean());
        }
        assertEquals(100, cases.get(VILLAGE).get("lootPercent").asInt());
        assertFalse(cases.get(VILLAGE).get("completed").asBoolean());
        assertNull(cases.get(0).get("passes"), "a case under the fog tells nothing");

        assertEquals(401, call(storyEndpoints().getMap(), "\"private_key\":\"bad\",\"location\":\"mordak\"")
                .get("status").asInt());
        assertEquals(400, call(storyEndpoints().getMap(), "\"private_key\":\"" + PRIV + "\"").get("status").asInt());
    }

    @Test
    void anExpeditionOfTheStoryNeedsARevealedCase() throws Exception {
        ExpeditionEndpoints story = storyEndpoints();
        JsonNode none = startIn(story, "\"location\":\"mordak\",\"difficulty\":10");
        assertEquals(400, none.get("status").asInt());
        assertEquals("case_required", none.at("/payload/reason").asText());
        JsonNode hidden = startIn(story, "\"location\":\"mordak\",\"difficulty\":10,\"case_id\":0");
        assertEquals(403, hidden.get("status").asInt());
        assertEquals("case_hidden", hidden.at("/payload/reason").asText());
        assertTrue(stored.isEmpty());

        JsonNode sent = startIn(story, "\"location\":\"mordak\",\"difficulty\":10,\"case_id\":" + VILLAGE);
        assertEquals(200, sent.get("status").asInt());
        assertEquals(VILLAGE, sent.at("/payload/case").asInt());
        assertEquals("mordak", sent.at("/payload/region").asText());
    }

    @Test
    void aHiddenCaseCannotBeScouted() throws Exception {
        ExpeditionEndpoints story = storyEndpoints();
        JsonNode hidden = call(story.digCase(), "\"private_key\":\"" + PRIV + "\",\"location\":\"mordak\",\"case_id\":0");
        assertEquals(403, hidden.get("status").asInt());
        assertEquals(START_MONEY, money(), "nothing paid");
        assertTrue(digs.isEmpty());
        JsonNode village = call(story.digCase(), "\"private_key\":\"" + PRIV + "\",\"location\":\"mordak\",\"case_id\":"
                + VILLAGE);
        assertEquals(200, village.get("status").asInt());
        assertEquals(village.at("/payload/rarity").asInt(),
                mapOf(story).at("/payload/cases/" + VILLAGE + "/rarity").asInt(), "the map tells the scout");
    }

    @Test
    void aCaseDoneToItsEndRevealsItsFourNeighbours() throws Exception {
        ExpeditionEndpoints story = storyEndpoints();
        JsonNode sent = startIn(story, "\"location\":\"mordak\",\"difficulty\":10,\"case_id\":" + VILLAGE);
        assertTrue(mapOf(story).at("/payload/cases/" + VILLAGE + "/exploring").asBoolean());

        JsonNode chest = openIn(story, sent);
        assertEquals(200, chest.get("status").asInt());
        assertTrue(chest.at("/payload/map/completed").asBoolean());
        assertEquals(List.of(2, 14, 7, 9), numbers(chest.at("/payload/map/revealed")));
        assertEquals(1, chest.at("/payload/map/passes").asInt());

        JsonNode map = mapOf(story).at("/payload/cases");
        for (int c : List.of(2, 7, 8, 9, 14)) {
            assertTrue(map.get(c).get("revealed").asBoolean(), "case " + c);
        }
        assertFalse(map.get(3).get("revealed").asBoolean(), "no diagonal");
        assertTrue(map.get(VILLAGE).get("completed").asBoolean());
        assertFalse(map.get(VILLAGE).get("exploring").asBoolean(), "the character is back");
        assertEquals(80, map.get(VILLAGE).get("lootPercent").asInt());
        assertTrue(sessions.get(PUB).dirty(), "the map is written by the next synchronization");
        assertTrue(this.story.cached.get(PUB).dirty());

        JsonNode next = startIn(story, "\"location\":\"mordak\",\"difficulty\":10,\"case_id\":9");
        assertEquals(200, next.get("status").asInt(), "a revealed case can be explored");
    }

    @Test
    void aCaseIsNotDoneWhenTheCharacterFalls() throws Exception {
        ExpeditionEndpoints story = storyEndpoints();
        JsonNode sent = startIn(story, "\"location\":\"mordak\",\"difficulty\":10,\"case_id\":" + VILLAGE);
        // as if it fell on the fifth floor
        Expedition expedition = stored.get(sent.at("/payload/expeditionId").asText());
        stored.put(expedition.id(), new Expedition(expedition.id(), expedition.location(), expedition.difficulty(),
                expedition.rarity(), expedition.itemCount(), expedition.createdAt(), expedition.character(),
                expedition.xp(), 4, 0, 0, null, null, null, expedition.loot(), expedition.fastestAt(),
                expedition.readyAt(), null, null, expedition.region(), expedition.caseId(), 0, null, null));

        JsonNode chest = openIn(story, sent);
        assertFalse(chest.at("/payload/map/completed").asBoolean());
        assertEquals(0, chest.at("/payload/map/revealed").size());
        assertFalse(mapOf(story).at("/payload/cases/9/revealed").asBoolean());
    }

    @Test
    void aCaseUnderExplorationCannotBeExploredNorScoutedAgain() throws Exception {
        ExpeditionEndpoints story = storyEndpoints();
        JsonNode sent = startIn(story, "\"location\":\"mordak\",\"difficulty\":10,\"case_id\":" + VILLAGE
                + ",\"character\":1");
        JsonNode again = startIn(story, "\"location\":\"mordak\",\"difficulty\":10,\"case_id\":" + VILLAGE
                + ",\"character\":2");
        assertEquals(409, again.get("status").asInt(), "the case is being explored");
        assertEquals("case_busy", again.at("/payload/reason").asText());
        JsonNode dug = call(story.digCase(), "\"private_key\":\"" + PRIV + "\",\"location\":\"mordak\",\"case_id\":"
                + VILLAGE);
        assertEquals(409, dug.get("status").asInt());
        assertEquals("case_busy", dug.at("/payload/reason").asText());

        openIn(story, sent);
        assertEquals(200, startIn(story, "\"location\":\"mordak\",\"difficulty\":10,\"case_id\":" + VILLAGE
                + ",\"character\":2").get("status").asInt(), "once the chest is opened");
    }

    @Test
    void aCaseDoneAgainGivesFewerBaseItemsButAsManyFromTheScout() throws Exception {
        ExpeditionEndpoints story = storyEndpoints();
        // 8 items at Mordak for 10 floors, 11 when the case is rare (2): the scout adds 3
        assertEquals(8, startIn(story, "\"location\":\"mordak\",\"difficulty\":10,\"case_id\":" + VILLAGE)
                .at("/payload/itemCount").asInt());
        this.story.cached.put(PUB, new org.bogomips.treasureInc.engine.story.StoryStore.Atlas(Map.of("mordak",
                new org.bogomips.treasureInc.engine.story.StoryMap.State(Set.of(VILLAGE, 9), Map.of(9, 1))), false));
        assertEquals(6, startIn(story, "\"location\":\"mordak\",\"difficulty\":10,\"case_id\":9")
                .at("/payload/itemCount").asInt(), "80 % of 8, rounded");

        stored.clear();
        this.story.cached.put(PUB, new org.bogomips.treasureInc.engine.story.StoryStore.Atlas(Map.of("mordak",
                new org.bogomips.treasureInc.engine.story.StoryMap.State(Set.of(VILLAGE, 9), Map.of(9, 7))), false));
        digs.put("mordak/9", 2);
        JsonNode sent = startIn(story, "\"location\":\"mordak\",\"difficulty\":10,\"case_id\":9");
        assertEquals(2 + 3, sent.at("/payload/itemCount").asInt(), "20 % of 8 at least, and the scout's 3");
        assertNull(digs.get("mordak/9"), "the scout went with the expedition");

        JsonNode chest = openIn(story, sent);
        List<String> origins = new ArrayList<>();
        chest.at("/payload/items").forEach(item -> origins.add(item.path("origin").asText(null)));
        assertEquals(5, origins.size());
        assertEquals(3, origins.stream().filter("scout"::equals).count());
        assertEquals(2, origins.stream().filter(java.util.Objects::isNull).count());
    }

    @Test
    void aTreasureMapIsUsedUpAndAddsAnItemOfItsRarity() throws Exception {
        ExpeditionEndpoints story = storyEndpoints();
        ItemInfo map = TreasureMaps.of("epic", "t").withId(500);
        ItemInfo trinket = new ItemInfo(501, "noun.babiole", "d", 3, 10, "common", "t", "t");
        itemLists.put(PUB, new ItemList(true, List.of(map, trinket), Set.of(500)));

        JsonNode notAMap = startIn(story, "\"location\":\"mordak\",\"difficulty\":10,\"case_id\":" + VILLAGE
                + ",\"treasure_map\":501");
        assertEquals(404, notAMap.get("status").asInt());
        assertEquals("map_not_found", notAMap.at("/payload/reason").asText());
        assertEquals(404, startIn(story, "\"location\":\"mordak\",\"difficulty\":10,\"case_id\":" + VILLAGE
                + ",\"treasure_map\":999").get("status").asInt());
        assertEquals(400, startIn(story, "\"location\":\"mordak\",\"difficulty\":10,\"case_id\":" + VILLAGE
                + ",\"treasure_map\":\"500\"").get("status").asInt());

        JsonNode sent = startIn(story, "\"location\":\"mordak\",\"difficulty\":10,\"case_id\":" + VILLAGE
                + ",\"treasure_map\":500");
        assertEquals(200, sent.get("status").asInt());
        assertEquals("epic", sent.at("/payload/treasureMap").asText());
        assertEquals(List.of(501), itemLists.get(PUB).items().stream().map(ItemInfo::id).toList(), "used up");
        assertTrue(deleted.isEmpty(), "a pending map was never in the database");

        JsonNode chest = openIn(story, sent);
        List<JsonNode> fromMap = new ArrayList<>();
        chest.at("/payload/items").forEach(item -> {
            if ("treasure_map".equals(item.path("origin").asText(null))) {
                fromMap.add(item);
            }
        });
        assertEquals(1, fromMap.size());
        assertEquals("epic", fromMap.get(0).get("rarity").asText());
        assertEquals(9, chest.at("/payload/items").size(), "the 8 items of the case and the map's");
    }

    @Test
    void aTreasureMapAlreadyInTheDatabaseIsDeletedFromIt() throws Exception {
        ExpeditionEndpoints story = storyEndpoints();
        itemLists.put(PUB, new ItemList(true, List.of(TreasureMaps.of("rare", "t").withId(600))));
        assertEquals(200, startIn(story, "\"location\":\"mordak\",\"difficulty\":10,\"case_id\":" + VILLAGE
                + ",\"treasure_map\":600").get("status").asInt());
        assertEquals(List.of(600), deleted);
        assertTrue(itemLists.get(PUB).items().isEmpty());
    }

    @Test
    void aTreasureMapIsNotUsedUpWhenTheExpeditionCannotBePaid() throws Exception {
        ExpeditionEndpoints story = storyEndpoints();
        sessions.put(PUB, new CachedSession(new UserInfo(1, PUB, 0, "t", "t", "t"), "old", CachedSession.hashKey(PRIV)));
        itemLists.put(PUB, new ItemList(true, List.of(TreasureMaps.of("rare", "t").withId(600)), Set.of(600)));
        played("mordak", 24, 0);
        assertEquals(402, startIn(story, "\"location\":\"gardakan\",\"difficulty\":10,\"case_id\":" + VILLAGE
                + ",\"treasure_map\":600").get("status").asInt());
        assertEquals(1, itemLists.get(PUB).items().size());
    }

    @Test
    void anExpeditionOfTheStoryMayBringBackATreasureMap() throws Exception {
        story = new InMemoryStory(1000, 0, 0, 0);
        ExpeditionEndpoints always = storyEndpoints();
        JsonNode chest = openIn(always, startIn(always, "\"location\":\"mordak\",\"difficulty\":10,\"case_id\":"
                + VILLAGE));
        List<JsonNode> maps = new ArrayList<>();
        chest.at("/payload/items").forEach(item -> {
            if (item.get("graphics").asInt() == TreasureMaps.graphics("uncommon")) {
                maps.add(item);
            }
        });
        assertEquals(1, maps.size());
        assertEquals("item.treasure_map.uncommon.name", maps.get(0).get("name").asText());
        assertTrue(maps.get(0).get("stats").isNull(), "not an equipment");
        assertTrue(maps.get(0).path("origin").isMissingNode(), "found in the case, not a bonus");
    }

    @Test
    void theLuckCharmsItemsAreMarkedAsTheCharacters() throws Exception {
        wearLuckCharms();
        luckRoll = 0;
        ExpeditionEndpoints story = storyEndpoints();
        JsonNode chest = openIn(story, startIn(story, "\"location\":\"mordak\",\"difficulty\":10,\"case_id\":"
                + VILLAGE + ",\"character\":1"));
        List<String> origins = new ArrayList<>();
        chest.at("/payload/items").forEach(item -> origins.add(item.path("origin").asText(null)));
        assertEquals(2, origins.stream().filter("character"::equals).count(), "two luck charms");
        assertEquals(10, origins.size());
    }

    @Test
    void theExpeditionOfTheTutorialExploresTheVillage() throws Exception {
        tutorialSteps.steps.put(1, Tutorial.EXPEDITION);
        ExpeditionEndpoints story = storyEndpoints();
        JsonNode sent = call(story.startTutorialExpedition(), "\"private_key\":\"" + PRIV + "\"");
        assertEquals(200, sent.get("status").asInt());
        assertEquals(VILLAGE, sent.at("/payload/case").asInt());
        JsonNode chest = openIn(story, sent);
        assertEquals(List.of(2, 14, 7, 9), numbers(chest.at("/payload/map/revealed")));
    }

    private static List<Integer> numbers(JsonNode array) {
        List<Integer> all = new ArrayList<>();
        array.forEach(n -> all.add(n.asInt()));
        return all;
    }

    @RepeatedTest(20)
    void nameIsANounAndAnAdjective() {
        String name = ExpeditionCatalog.name(new Random());
        assertTrue(name.matches("\\S+ \\S+"), name);
    }
}
