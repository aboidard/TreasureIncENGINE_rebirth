package org.bogomips.treasureInc.engine.arena;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.smallrye.config.SmallRyeConfigBuilder;
import io.smallrye.config.source.yaml.YamlConfigSource;
import io.smallrye.mutiny.Multi;
import io.smallrye.mutiny.Uni;
import org.bogomips.treasureInc.engine.arena.ArenaStore.Parcel;
import org.bogomips.treasureInc.engine.arena.ArenaTeam.Level;
import org.bogomips.treasureInc.engine.character.CrewStore;
import org.bogomips.treasureInc.engine.character.CharacterService;
import org.bogomips.treasureInc.engine.character.CrewStore.Crew;
import org.bogomips.treasureInc.engine.character.InMemoryCrews;
import org.bogomips.treasureInc.engine.character.Leveling;
import org.bogomips.treasureInc.engine.item.Equipment.Skill;
import org.bogomips.treasureInc.engine.item.ItemInfo;
import org.bogomips.treasureInc.engine.item.ItemService;
import org.bogomips.treasureInc.engine.item.ItemService.ItemList;
import org.bogomips.treasureInc.engine.item.ItemService.SellResult;
import org.bogomips.treasureInc.engine.item.SkillValues.Source;
import org.bogomips.treasureInc.engine.messaging.RequestHandler;
import org.bogomips.treasureInc.engine.user.InMemoryNicknames;
import org.bogomips.treasureInc.engine.user.NicknameService;
import org.bogomips.treasureInc.engine.quest.QuestCatalog.Metric;
import org.bogomips.treasureInc.engine.user.UserInfo;
import org.bogomips.treasureInc.engine.user.UserService;
import org.bogomips.treasureInc.engine.user.UserService.CachedSession;
import org.junit.jupiter.api.BeforeEach;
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
import java.util.TreeMap;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

class ArenaEndpointsTest {

    /** Players 1 to 9; the private key of a player is "secret" and its number. */
    private static final int PLAYERS = 9;
    private static final int ME = 1;
    private static final int SWORD = 700;
    // Tuesday, noon in Paris
    private static final Instant TUESDAY = Instant.parse("2026-12-29T11:00:00Z");
    private static final LocalDate WEEK = LocalDate.parse("2026-12-28");
    private static final String TEAM = "\"heroes\":[{\"num\":14,\"skills\":[\"thick_skin_1\"]},{\"num\":13,\"skills\":[\"regeneration_1\"]},"
            + "{\"num\":1,\"skills\":[\"poison_1\"]},{\"num\":2,\"skills\":[]},{\"num\":3}]";

    private final ObjectMapper mapper = new ObjectMapper();
    private final Map<String, CachedSession> sessions = new HashMap<>();
    private final Map<String, ItemList> itemLists = new HashMap<>();
    private final InMemoryArena store = new InMemoryArena();
    private final InMemoryCrews crews = new InMemoryCrews(key(ME), ME);
    private final List<String> given = new ArrayList<>();
    private int sequence = 100;
    private int trainings;
    private Instant now = TUESDAY;

    private static String key(int player) {
        return "1234567890" + player;
    }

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
            for (int i = 1; i <= PLAYERS; i++) {
                if (key(i).equals(pub) && ("secret" + i).equals(priv)) {
                    return Uni.createFrom().item(new UserInfo(i, pub, 1000, "t", "t", "t"));
                }
            }
            return Uni.createFrom().nullItem();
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

    private final CharacterService characters = new CharacterService(crews.store(), items, users, lock,
            publicKey -> Uni.createFrom().item(Map.of()));
    private final NicknameService nicknames = new NicknameService(new InMemoryNicknames(), users, lock, 3);
    private final ArenaService service = service(config(Map.of()));
    private final ArenaEndpoints endpoints = new ArenaEndpoints(service);

    /** The luck of the secret fights keeps nobody away. */
    private static final Map<String, String> LARGE = Map.of("engine.arena.matching.tolerance", "30");

    /** The rules of application.yml. */
    static ArenaConfig config(Map<String, String> changed) {
        try {
            return new SmallRyeConfigBuilder().withMapping(ArenaConfig.class).withValidateUnknown(false)
                    .withConverter(Duration.class, 200, new io.quarkus.runtime.configuration.DurationConverter())
                    .withSources(new io.smallrye.config.PropertiesConfigSource(changed, "changed", 1000),
                            new YamlConfigSource(ArenaEndpointsTest.class.getResource("/application.yml")))
                    .build().getConfigMapping(ArenaConfig.class);
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private ArenaService service(ArenaConfig config) {
        return new ArenaService(store, characters, users, lock, items, nicknames, config, new ArenaService.Worker() {
            public <T> Uni<T> run(Supplier<T> work) { return Uni.createFrom().item(work); }
        }, publicKey -> Uni.createFrom().item(++trainings), clock, new Random(7));
    }

    /** Everyone has the characters 1, 2, 3, 13 and 14 at the same level; the first one wears a poisoned sword. */
    @BeforeEach
    void crews() {
        for (int player = 1; player <= PLAYERS; player++) {
            crew(player, 20);
        }
    }

    private void crew(int player, int level) {
        Map<Integer, Map<Integer, Integer>> worn = new TreeMap<>();
        Map<Integer, Integer> xp = new TreeMap<>();
        for (int num : List.of(1, 2, 3, 13, 14, 15)) {
            worn.put(num, num == 1 ? Map.of(3, SWORD) : Map.of());
            xp.put(num, Leveling.xpForLevel(level));
        }
        crews.cache.put(key(player), new Crew(worn, Map.of(), xp, false));
        ItemInfo sword = new ItemInfo(SWORD, "noun.epee", "item.desc.rare.1", 91, 100, "rare", "t", "t",
                Map.of("slot", 3, "for", 12, "spe1", "poison_1", "spe2", "looter_1"));
        itemLists.put(key(player), new ItemList(true, List.of(sword)));
        store.nicknames.put(player, "comtesse.radis." + player);
    }

    private JsonNode call(RequestHandler h, int player, String params) throws Exception {
        String auth = "\"user\":\"" + key(player) + "\",\"private_key\":\"secret" + player + "\"";
        JsonNode reply = mapper.valueToTree(h.handle(mapper.readTree("{" + auth
                + (params.isEmpty() ? "" : "," + params) + "}")).await().indefinitely());
        given.add(reply.toString());
        return reply;
    }

    private static int status(JsonNode reply) {
        return reply.get("status").asInt();
    }

    private JsonNode arena(int player) throws Exception {
        JsonNode reply = call(endpoints.getArena(), player, "");
        assertEquals(200, status(reply));
        return reply.get("payload");
    }

    private JsonNode enrol(int player) throws Exception {
        return call(endpoints.enrolArenaTeam(), player, TEAM);
    }

    private JsonNode attack(int player, String token) throws Exception {
        return call(endpoints.attackArena(), player, "\"token\":\"" + token + "\"");
    }

    private JsonNode attackFirst(int player) throws Exception {
        return attack(player, arena(player).at("/opponents/0/token").asText());
    }

    private void score(int player, int points, int attacks, Instant at) {
        store.scores.computeIfAbsent(WEEK, w -> new HashMap<>())
                .put(player, new ArenaScore(points, at, attacks, null, 0, null, 0, 0));
    }

    // ---- the journals

    @Test
    void aTeamCountsWhenItIsEnrolledAndWhileItIsThatOfTheWeek() throws Exception {
        List<Map<Metric, Integer>> counted = new ArrayList<>();
        ArenaService counting = new ArenaService(store, characters, users, lock, items, nicknames, config(Map.of()),
                new ArenaService.Worker() {
                    public <T> Uni<T> run(Supplier<T> work) { return Uni.createFrom().item(work); }
                }, publicKey -> Uni.createFrom().item(1), clock, new Random(7), (publicKey, amounts) -> {
            counted.add(amounts);
            return Uni.createFrom().voidItem();
        });
        UserInfo me = new UserInfo(ME, key(ME), 1000, "t", "t", "t");
        assertEquals(Map.of(), counting.nowLocked(me).await().indefinitely());
        ArenaEndpoints requests = new ArenaEndpoints(counting);
        assertEquals(400, status(call(requests.enrolArenaTeam(), ME, "\"heroes\":[{\"num\":1,\"skills\":[]}]")));
        assertTrue(counted.isEmpty());
        assertEquals(200, status(call(requests.enrolArenaTeam(), ME, TEAM)));
        assertEquals(409, status(call(requests.enrolArenaTeam(), ME, TEAM)));
        Map<Metric, Integer> once = Map.of(Metric.ARENA_TEAMS, 1);
        assertEquals(List.of(once), counted);
        assertEquals(once, counting.nowLocked(me).await().indefinitely());
        // the week after, it can be enrolled again; not any more once it attacked
        store.teams.put(ME, new ArenaStore.Entry(store.teams.get(ME).team(), WEEK.minusWeeks(1)));
        assertEquals(Map.of(), counting.nowLocked(me).await().indefinitely());
        score(ME, 0, 1, now);
        assertEquals(once, counting.nowLocked(me).await().indefinitely());
        ArenaService closed = service(config(Map.of("engine.arena.enabled", "false")));
        assertEquals(Map.of(), closed.nowLocked(me).await().indefinitely());
    }

    // ---- the team

    @Test
    void aPlayerWithoutATeamHasNoOpponents() throws Exception {
        JsonNode arena = arena(ME);
        assertTrue(arena.get("open").asBoolean());
        assertTrue(arena.get("team").isNull());
        assertFalse(arena.get("locked").asBoolean());
        assertEquals(0, arena.get("opponents").size());
        assertEquals(5, arena.get("attacksLeft").asInt());
        // until Monday midnight in Paris
        assertEquals(Duration.between(TUESDAY, Instant.parse("2027-01-03T23:00:00Z")).getSeconds(),
                arena.get("weekEndsIn").asLong());
    }

    @Test
    void aTeamIsEnrolledOnceAWeek() throws Exception {
        JsonNode arena = enrol(ME).get("payload");
        assertTrue(arena.get("locked").asBoolean());
        assertEquals(14, arena.at("/team/0/num").asInt());
        assertEquals("{\"id\":\"thick_skin_1\",\"source\":\"character\"}", arena.at("/team/0/skills/0").toString());
        assertEquals("{\"id\":\"poison_1\",\"source\":\"item\"}", arena.at("/team/2/skills/0").toString());
        assertEquals(409, status(enrol(ME)), "fixed until Monday");
    }

    @Test
    void aTeamThatIsNotValidIsRefused() throws Exception {
        String four = "{\"num\":13},{\"num\":1},{\"num\":2},{\"num\":3}";
        for (String first : List.of(
                "{\"num\":13}", // twice the same
                "{\"num\":18}", // not of the player
                "{\"num\":14,\"skills\":[\"poison_1\"]}", // the sword of another one
                "{\"num\":14,\"skills\":[\"nothing\"]}",
                "{\"num\":14,\"skills\":[\"thick_skin_1\",\"thick_skin\"]}", // twice the same one
                "{\"num\":14,\"skills\":\"thick_skin_1\"}",
                "{\"num\":\"14\"}")) {
            assertEquals(400, status(call(endpoints.enrolArenaTeam(), ME, "\"heroes\":[" + first + "," + four + "]")), first);
        }
        assertEquals(400, status(call(endpoints.enrolArenaTeam(), ME, "\"heroes\":[" + four + "]")));
        assertEquals(400, status(call(endpoints.enrolArenaTeam(), ME, "")));
        assertEquals(401, status(mapper.valueToTree(endpoints.enrolArenaTeam().handle(mapper.readTree(
                "{\"user\":\"" + key(ME) + "\",\"private_key\":\"wrong\"," + TEAM + "}")).await().indefinitely())));
        assertTrue(store.teams.isEmpty());
    }

    @Test
    void onMondayTheTeamIsCarriedOverAndChangesUntilTheFirstAttack() throws Exception {
        enrol(ME);
        enrol(2);
        now = TUESDAY.plus(Duration.ofDays(7));
        JsonNode arena = arena(ME);
        assertEquals(5, arena.get("team").size());
        assertFalse(arena.get("locked").asBoolean());
        assertEquals(3, arena.get("opponents").size(), "it can attack at once");
        assertEquals(200, status(attackFirst(ME)));
        assertTrue(arena(ME).get("locked").asBoolean());
        assertEquals(409, status(enrol(ME)), "refused after the first attack");
        assertEquals(200, status(enrol(2)), "the other one did not attack yet");
    }

    @Test
    void theStatsFollowThePlayerButNotTheSkills() throws Exception {
        enrol(ME);
        int before = store.teams.get(ME).team().heroes().get(2).strength();
        double power = store.powers.get(ME);
        // the sword is sold, everyone goes up
        crew(ME, 30);
        crews.cache.computeIfPresent(key(ME), (k, crew) -> crew.with(1, 3, null));
        JsonNode arena = arena(ME);
        assertEquals(30, arena.at("/team/0/level").asInt());
        assertEquals("poison_1", arena.at("/team/2/skills/0/id").asText(), "still used without the sword");
        assertTrue(store.teams.get(ME).team().heroes().get(2).strength() != before);
        assertTrue(store.powers.get(ME) > power);
    }

    @Test
    void theStatsAreRenewedAtLogin() throws Exception {
        assertEquals(Map.of("arena", true), service.onLogin(new UserInfo(ME, key(ME), 0, "t", "t", "t")).await().indefinitely());
        enrol(ME);
        crew(ME, 40);
        service.onLogin(new UserInfo(ME, key(ME), 0, "t", "t", "t")).await().indefinitely();
        assertEquals(40, store.teams.get(ME).team().heroes().get(0).level());
    }

    @Test
    void theStarsFollowTheDuplicatesAndATeamFromBeforeTakesThemWhenItsPlayerComesBack() throws Exception {
        enrol(ME);
        assertEquals(0, arena(ME).at("/team/0/stars").asInt(-1));
        assertEquals(4, arena(ME).at("/team/0/maxStars").asInt());
        // as the engine before the stars wrote it
        ArenaTeam old = new ArenaTeam(store.teams.get(ME).team().heroes().stream().map(m -> new ArenaTeam.Member(m.num(),
                m.level(), m.strength(), m.constitution(), m.agility(), m.luck(), m.scale(), m.skills())).toList());
        assertTrue(old.toMap().get(0).containsKey("stars"));
        assertNull(old.toMap().get(0).get("stars"));
        assertEquals(old, mapper.readValue(mapper.writeValueAsString(mapper.valueToTree(old)), ArenaTeam.class));
        store.teams.put(ME, new ArenaStore.Entry(old, store.teams.get(ME).week()));
        crews.cache.computeIfPresent(key(ME), (k, crew) -> {
            Map<Integer, Integer> copies = new java.util.TreeMap<>(crew.copies());
            copies.put(14, 46);
            return new CrewStore.Crew(crew.characters(), copies, crew.xp(), crew.dirty(), crew.summons());
        });
        service.onLogin(new UserInfo(ME, key(ME), 0, "t", "t", "t")).await().indefinitely();
        assertEquals(4, store.teams.get(ME).team().heroes().get(0).stars(), "Brunhilde has all her tiers");
        assertEquals(0, store.teams.get(ME).team().heroes().get(1).stars());
    }

    // ---- the opponents

    @Test
    void threeOpponentsStayUntilAnAttackOrTheNextDay() throws Exception {
        enrol(ME);
        JsonNode first = arena(ME).get("opponents");
        assertEquals(List.of("easy", "balanced", "hard"), first.findValuesAsText("level").stream()
                .filter(l -> l.matches("[a-z]+")).toList());
        assertEquals(10, first.at("/0/points").asInt());
        assertEquals(40, first.at("/2/points").asInt());
        assertEquals(first, arena(ME).get("opponents"));
        assertEquals(1, store.searches);
        attack(ME, first.at("/1/token").asText());
        JsonNode second = arena(ME).get("opponents");
        assertNotEquals(first.at("/0/token"), second.at("/0/token"));
        now = now.plus(Duration.ofDays(1));
        assertNotEquals(second.at("/0/token"), arena(ME).at("/opponents/0/token"));
        assertEquals(409, status(attack(ME, second.at("/0/token").asText())), "that of yesterday");
    }

    @Test
    void withoutPlayersMariusSendsTeamsOfTheRightStrength() throws Exception {
        enrol(ME);
        JsonNode opponents = arena(ME).get("opponents");
        opponents.forEach(o -> assertTrue(o.get("marius").asBoolean() && o.get("nickname").isNull()));
        ArenaMatchmaker matchmaker = new ArenaMatchmaker(config(Map.of()));
        ArenaTeam mine = store.teams.get(ME).team();
        for (ArenaMatchmaker.Opponent o : store.draws.get(ME).opponents()) {
            double target = config(Map.of()).levels().get(o.level().id()).winPercent() / 100.0;
            assertEquals(target, matchmaker.chance(mine.fighters(), o.team(), 2000, 99), 0.12, o.level().id());
        }
    }

    @Test
    void anotherPlayerIsProposedWhenItFitsButNeverOneself() throws Exception {
        ArenaEndpoints endpoints = new ArenaEndpoints(service(config(LARGE)));
        for (int player = 1; player <= PLAYERS; player++) {
            enrol(player);
        }
        store.draws.clear();
        // teams all alike: an even fight against each of them
        Integer last = null;
        for (int i = 0; i < 4; i++) {
            JsonNode balanced = call(endpoints.getArena(), ME, "").at("/payload/opponents/1");
            Integer opponent = store.draws.get(ME).opponents().get(1).userId();
            assertNotNull(opponent);
            assertNotEquals(ME, opponent);
            assertNotEquals(last, opponent, "not twice in a row");
            assertEquals("comtesse.radis." + opponent, balanced.get("nickname").asText());
            last = opponent;
            attack(ME, balanced.get("token").asText());
        }
    }

    @Test
    void theDetailOfAnOpponentShowsItsSkills() throws Exception {
        ArenaEndpoints endpoints = new ArenaEndpoints(service(config(Map.of("engine.arena.matching.tolerance", "60",
                "engine.arena.levels.easy.win-percent", "100"))));
        enrol(ME);
        enrol(2);
        store.draws.clear();
        String token = call(endpoints.getArena(), ME, "").at("/payload/opponents/0/token").asText();
        JsonNode opponent = call(endpoints.getArenaOpponent(), ME, "\"token\":\"" + token + "\"").get("payload");
        assertEquals("comtesse.radis.2", opponent.get("nickname").asText());
        assertEquals("[\"thick_skin_1\"]", opponent.at("/heroes/0/skills").toString());
        assertEquals(0, opponent.at("/heroes/0/stars").asInt(-1));
        assertEquals(4, opponent.at("/heroes/0/maxStars").asInt());
        assertEquals(409, status(call(endpoints.getArenaOpponent(), ME, "\"token\":\"nobody.1\"")));
        assertEquals(409, status(call(endpoints.getArenaOpponent(), 2, "\"token\":\"" + token + "\"")), "of another player");
    }

    // ---- the attacks

    @Test
    void anAttackGivesTheFightAndThePoints() throws Exception {
        enrol(ME);
        int points = 0;
        for (int left = 4; left >= 0; left--) {
            JsonNode attack = attackFirst(ME).get("payload");
            assertEquals(left, attack.get("attacksLeft").asInt());
            boolean win = attack.at("/fight/win").asBoolean();
            assertEquals(win ? 10 : 0, attack.get("won").asInt());
            points += attack.get("won").asInt();
            assertEquals(points, attack.get("points").asInt());
            assertEquals(5, attack.at("/fight/attackers").size());
            assertEquals(5, attack.at("/fight/defenders").size());
            assertTrue(attack.at("/fight/events").size() > 10);
            assertTrue(attack.at("/fight/duration").asInt() <= 45_000);
        }
        assertTrue(points > 0);
        assertEquals(0, arena(ME).get("opponents").size(), "nobody to attack any more today");
    }

    @Test
    void theSixthAttackOfTheDayIsRefused() throws Exception {
        enrol(ME);
        for (int i = 0; i < 5; i++) {
            assertEquals(200, status(attackFirst(ME)));
        }
        // opponents that another engine would have proposed meanwhile
        ArenaStore.Draw used = store.draws.get(ME);
        store.draws.put(ME, new ArenaStore.Draw("again", used.day(), false, used.opponents()));
        assertEquals(410, status(attack(ME, "again.0")));
        assertEquals(5, store.scores.get(WEEK).get(ME).attacks());
        now = now.plus(Duration.ofDays(1));
        assertEquals(5, arena(ME).get("attacksLeft").asInt());
        assertEquals(200, status(attackFirst(ME)));
    }

    @Test
    void theSameAttackSentTwiceCountsOnce() throws Exception {
        enrol(ME);
        String token = arena(ME).at("/opponents/0/token").asText();
        String other = arena(ME).at("/opponents/1/token").asText();
        JsonNode first = attack(ME, token).get("payload");
        JsonNode again = attack(ME, token).get("payload");
        assertEquals(first.get("fight"), again.get("fight"));
        assertEquals(first.get("points"), again.get("points"));
        assertEquals(4, again.get("attacksLeft").asInt());
        assertEquals(1, store.fights.size());
        assertEquals(409, status(attack(ME, other)), "the two others are gone with it");
        assertEquals(409, status(attack(2, token)), "the fight of another player");
    }

    @Test
    void aDefenseThatHoldsBringsTwoPointsTenADayAtMost() throws Exception {
        enrol(ME);
        enrol(2);
        // a much weaker team attacks: the defense always holds
        ArenaTeam weak = store.teams.get(2).team().scaled(0.3);
        store.teams.put(2, new ArenaStore.Entry(weak, WEEK));
        for (int i = 0; i < 7; i++) {
            ArenaStore.Fight fight = new ArenaStore.Fight("t" + i, 2, ME, WEEK, now, Level.EASY, false, 0, 2, weak,
                    store.teams.get(ME).team(), i);
            store.draws.put(2, new ArenaStore.Draw("d" + i, LocalDate.parse("2026-12-29"), false, List.of()));
            store.attack(fight, "d" + i, LocalDate.parse("2026-12-29"), 100, 10).await().indefinitely();
        }
        JsonNode arena = arena(ME);
        assertEquals(10, arena.get("points").asInt());
        assertEquals(7, arena.get("unseen").asInt());
        JsonNode journal = call(endpoints.getArenaJournal(), ME, "").get("payload");
        assertEquals(7, journal.get("unseen").asInt());
        assertEquals("comtesse.radis.2", journal.at("/fights/0/nickname").asText());
        assertTrue(journal.at("/fights/0/held").asBoolean());
        assertEquals(0, journal.at("/fights/0/points").asInt(), "the seventh one brings nothing more");
        assertEquals(2, journal.at("/fights/6/points").asInt());
        assertEquals(0, arena(ME).get("unseen").asInt());
    }

    // ---- the training

    @Test
    void theTrainingIsARealFightThatCountsForNothing() throws Exception {
        for (Level level : Level.values()) {
            JsonNode training = call(endpoints.trainArena(), ME, TEAM + ",\"level\":\"" + level.id() + "\"").get("payload");
            assertEquals(5, training.at("/fight/defenders").size());
            assertTrue(training.at("/fight/events").size() > 10);
        }
        assertTrue(store.teams.isEmpty() && store.fights.isEmpty() && store.scores.values().stream().allMatch(Map::isEmpty));
        assertEquals(400, status(call(endpoints.trainArena(), ME, TEAM + ",\"level\":\"huge\"")));
        assertEquals(400, status(call(endpoints.trainArena(), ME, TEAM.replace("\"num\":14", "\"num\":18") + ",\"level\":\"easy\"")));
        trainings = 20;
        assertEquals(429, status(call(endpoints.trainArena(), ME, TEAM + ",\"level\":\"easy\"")));
    }

    @Test
    void theDummiesDependOnTheCharactersButNotOnTheirPlacesNorSkills() throws Exception {
        enrol(ME);
        ArenaTeam mine = store.teams.get(ME).team();
        ArenaMatchmaker matchmaker = new ArenaMatchmaker(config(Map.of()));
        Map<Integer, Map<Skill, Source>> available = Map.of(14, Map.of(Skill.THICK_SKIN_1, Source.CHARACTER),
                13, Map.of(Skill.REGENERATION_1, Source.CHARACTER), 1, Map.of(Skill.POISON_1, Source.ITEM), 2, Map.of(),
                3, Map.of());
        ArenaTeam balanced = matchmaker.dummies(mine, Level.BALANCED, available);
        List<ArenaTeam.Member> turned = new ArrayList<>(mine.heroes());
        java.util.Collections.reverse(turned);
        turned.replaceAll(m -> new ArenaTeam.Member(m.num(), m.level(), m.strength(), m.constitution(), m.agility(),
                m.luck(), 1, List.of()));
        assertEquals(balanced, matchmaker.dummies(new ArenaTeam(turned), Level.BALANCED, available));
        assertEquals(balanced.power() * 0.95, matchmaker.dummies(mine, Level.EASY, available).power(), balanced.power() * 0.005);
        assertEquals(balanced.power() * 1.05, matchmaker.dummies(mine, Level.HARD, available).power(), balanced.power() * 0.005);
        assertTrue(balanced.heroes().stream().allMatch(m -> m.skills().size() == 2 && m.num() == 0));
    }

    // ---- the chests

    @Test
    void aChestIsOpenedOnceWhenThePointsAreThere() throws Exception {
        score(ME, 230, 10, TUESDAY);
        JsonNode arena = arena(ME);
        assertEquals("ready", arena.at("/chests/1/state").asText());
        assertEquals("locked", arena.at("/chests/2/state").asText());
        JsonNode opened = call(endpoints.openArenaChest(), ME, "\"chest\":1").get("payload");
        assertEquals("rare", opened.at("/items/0/rarity").asText());
        assertEquals("opened", opened.at("/chests/1/state").asText());
        assertEquals("ready", opened.at("/chests/0/state").asText());
        assertEquals(404, status(call(endpoints.openArenaChest(), ME, "\"chest\":1")));
        assertEquals(404, status(call(endpoints.openArenaChest(), ME, "\"chest\":2")));
        assertEquals(404, status(call(endpoints.openArenaChest(), ME, "\"chest\":3")));
        assertEquals(400, status(call(endpoints.openArenaChest(), ME, "\"chest\":-1")));
        assertEquals(1, itemLists.get(key(ME)).items().stream().filter(i -> i.id() != SWORD).count());
    }

    // ---- the ranking and the end of the week

    @Test
    void theRankingNeedsTenAttacksAndTheFirstToReachAScoreIsAhead() throws Exception {
        score(ME, 50, 9, TUESDAY);
        score(2, 40, 10, TUESDAY.plusSeconds(60));
        score(3, 40, 12, TUESDAY);
        JsonNode ranking = call(endpoints.getArenaRanking(), ME, "").get("payload");
        assertTrue(ranking.get("rank").isNull());
        assertEquals(1, ranking.get("attacksToRank").asInt());
        assertEquals(2, ranking.get("ranked").asInt());
        assertEquals("comtesse.radis.3", ranking.at("/players/0/nickname").asText());
        JsonNode theirs = call(endpoints.getArenaRanking(), 2, "").get("payload");
        assertEquals(2, theirs.get("rank").asInt());
        assertTrue(theirs.at("/players/1/me").asBoolean());
        // two players ranked: the first one does not win the legendary chest
        assertEquals("epic", theirs.at("/prizes/0/rarity").asText());
        assertEquals(10_000, theirs.at("/prizes/0/gems").asInt());
        assertFalse(theirs.at("/prizes/0/mine").asBoolean());
    }

    private List<Parcel> prizes(int ranked) {
        store.scores.clear();
        store.gifts.clear();
        store.closed.clear();
        for (int i = 1; i <= ranked; i++) {
            score(i, 1000 - i, 10, TUESDAY);
            store.scores.get(WEEK).computeIfPresent(i, (k, s) -> s.withChest(0).withChest(1).withChest(2));
        }
        now = Instant.parse("2027-01-03T23:03:00Z");
        service.closeWeeks().await().indefinitely();
        return store.gifts;
    }

    @Test
    void thePrizesOfMonday() {
        List<Parcel> gifts = prizes(48);
        // rounded up: 5 players for 10 % of 48, 12 for 25 %, 24 for 50 %
        assertEquals(24, gifts.size());
        assertEquals("legendary", gifts.get(0).reward().rarity());
        assertEquals(10_000, gifts.get(0).reward().gems());
        assertEquals("Arène, semaine du 28 décembre : 1er sur 48", gifts.get(0).title());
        assertEquals("Arena, week of December 28: number 1 of 48", gifts.get(0).titleEn());
        assertEquals("Arena, semana de 28 de dezembro: 1º de 48", gifts.get(0).titlePt());
        assertEquals(4, gifts.stream().filter(g -> g.reward().gems() == 5000 && g.reward().items() == 2).count());
        assertEquals(7, gifts.stream().filter(g -> g.reward().gems() == 2500).count());
        assertEquals(12, gifts.stream().filter(g -> g.reward().gems() == 1000).count());
        assertEquals("legendary", prizes(10).get(0).reward().rarity());
        assertEquals("epic", prizes(9).get(0).reward().rarity());
        assertEquals(2, prizes(9).get(0).reward().items());
        assertEquals(10_000, prizes(1).get(0).reward().gems());
        assertTrue(gifts.stream().allMatch(g -> g.reward().isValid() && g.title().length() <= 120
                && g.titlePt().length() <= 120));
    }

    @Test
    void aWeekIsClosedOnceAndNotTooEarly() {
        score(ME, 120, 10, TUESDAY);
        now = Instant.parse("2027-01-03T23:01:00Z");
        service.closeWeeks().await().indefinitely();
        assertTrue(store.gifts.isEmpty(), "a minute after midnight, an attack may still be under way");
        now = Instant.parse("2027-01-03T23:03:00Z");
        service.closeWeeks().await().indefinitely();
        // the prize, and the chest left closed
        assertEquals(List.of("epic", "uncommon"), store.gifts.stream().map(g -> g.reward().rarity()).toList());
        assertEquals("Arena, semana de 28 de dezembro: baú dos 100 pontos", store.gifts.get(1).titlePt());
        service.closeWeeks().await().indefinitely();
        service(config(Map.of())).closeWeeks().await().indefinitely();
        assertEquals(2, store.gifts.size());
    }

    @Test
    void aPlayerWhoIsNotRankedWinsNoPrize() {
        score(ME, 90, 9, TUESDAY);
        now = Instant.parse("2027-01-04T10:00:00Z");
        service.closeWeeks().await().indefinitely();
        assertTrue(store.gifts.isEmpty());
        assertEquals(Set.of(WEEK), store.closed);
    }

    // ---- what never leaves the engine

    @Test
    void noReplyTellsThePowerNorWhoAnotherPlayerIs() throws Exception {
        for (int player = 1; player <= 3; player++) {
            enrol(player);
        }
        given.clear();
        JsonNode arena = arena(ME);
        for (JsonNode o : arena.get("opponents")) {
            call(endpoints.getArenaOpponent(), ME, "\"token\":\"" + o.get("token").asText() + "\"");
        }
        attack(ME, arena.at("/opponents/1/token").asText());
        attackFirst(2);
        attackFirst(3);
        call(endpoints.trainArena(), ME, TEAM + ",\"level\":\"balanced\"");
        call(endpoints.getArenaJournal(), ME, "");
        call(endpoints.getArenaJournal(), 2, "");
        call(endpoints.getArenaRanking(), ME, "");
        enrol(4);
        assertTrue(given.size() >= 11);
        for (String reply : given) {
            assertFalse(reply.matches("(?i).*\"[a-z]*(power|puissance|scale|user_?id|public_?key|private_?key|strength"
                    + "|constitution|agility|luck|attackerId|defenderId|seed)\".*"), reply);
            for (int player = 1; player <= PLAYERS; player++) {
                assertFalse(reply.contains(key(player)) || reply.contains("secret" + player), reply);
                if (store.powers.containsKey(player)) {
                    String power = String.valueOf(store.powers.get(player));
                    assertFalse(reply.contains(power.substring(0, power.indexOf('.') + 2)), reply);
                }
            }
        }
    }

    @Test
    void aClosedArenaOnlySaysSo() throws Exception {
        ArenaService closed = service(config(Map.of("engine.arena.enabled", "false")));
        ArenaEndpoints shut = new ArenaEndpoints(closed);
        assertEquals("{\"open\":false}", call(shut.getArena(), ME, "").get("payload").toString());
        assertEquals(403, status(call(shut.enrolArenaTeam(), ME, TEAM)));
        assertEquals(403, status(call(shut.attackArena(), ME, "\"token\":\"a\"")));
        assertEquals(403, status(call(shut.trainArena(), ME, TEAM + ",\"level\":\"easy\"")));
        assertEquals(403, status(call(shut.openArenaChest(), ME, "\"chest\":0")));
        assertEquals(403, status(call(shut.getArenaRanking(), ME, "")));
        assertEquals(Map.of("arena", false), closed.onLogin(new UserInfo(ME, key(ME), 0, "t", "t", "t")).await().indefinitely());
    }
}
