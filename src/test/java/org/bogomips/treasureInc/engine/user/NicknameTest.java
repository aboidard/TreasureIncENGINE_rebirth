package org.bogomips.treasureInc.engine.user;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.smallrye.mutiny.Multi;
import io.smallrye.mutiny.Uni;
import org.bogomips.treasureInc.engine.boost.InMemoryXpBoosts;
import org.bogomips.treasureInc.engine.boost.XpBoostService;
import org.bogomips.treasureInc.engine.user.NicknameService.State;
import org.bogomips.treasureInc.engine.user.UserService.CachedSession;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

class NicknameTest {

    private static final String PUB = "12345678900";
    private static final String PRIV = "secret";

    private final ObjectMapper mapper = new ObjectMapper();
    private final InMemoryNicknames store = new InMemoryNicknames();
    private final Map<String, CachedSession> sessions = new ConcurrentHashMap<>(Map.of(PUB, new CachedSession(
            new UserInfo(1, PUB, 10, "t", "t", "t"), "2026-12-28T10:00:00Z", CachedSession.hashKey(PRIV))));
    private final UserService.Cache cache = new UserService.Cache() {
        public Uni<CachedSession> get(String k) { return Uni.createFrom().item(sessions.get(k)); }
        public Uni<Void> put(String k, CachedSession s) { sessions.put(k, s); return Uni.createFrom().voidItem(); }
        public Multi<CachedSession> scan() { return Multi.createFrom().empty(); }
        public Uni<Void> evict(String k) { return Uni.createFrom().voidItem(); }
    };
    private final UserService.Lock noLock = new UserService.Lock() {
        public <T> Uni<T> withLock(String publicKey, Supplier<Uni<T>> action) {
            return Uni.createFrom().deferred(action::get);
        }
    };
    /** The player is always in the cache. */
    private final UserService.Repository noDatabase = new UserService.Repository() {
        public Uni<UserInfo> login(String pub, String priv) { return Uni.createFrom().nullItem(); }
        public Uni<UserInfo> authenticate(String pub, String priv) { return Uni.createFrom().nullItem(); }
        public Uni<Boolean> exists(String pub) { return Uni.createFrom().item(false); }
        public Uni<UserInfo> create(String pub, String priv, int money) { return Uni.createFrom().nullItem(); }
        public Uni<Void> updateBalance(int id, int money, int gems) { return Uni.createFrom().voidItem(); }
    };
    private final UserService users = new UserService(noDatabase, cache, noLock, 0);
    private final NicknameService service = new NicknameService(store, users, noLock, 3, new Random(5));
    private final NicknameEndpoints endpoints = new NicknameEndpoints(service);

    private JsonNode draw(String key) throws Exception {
        return mapper.valueToTree(endpoints.drawNickname().handle(mapper.readTree(
                "{\"user\":\"" + PUB + "\",\"private_key\":\"" + key + "\"}")).await().indefinitely());
    }

    private JsonNode choose(String take) throws Exception {
        return mapper.valueToTree(endpoints.chooseNickname().handle(mapper.readTree(
                "{\"user\":\"" + PUB + "\",\"private_key\":\"secret\",\"take\":" + take + "}")).await().indefinitely());
    }

    @Test
    void theFileHoldsAHundredTitlesAndAsManyWords() {
        assertEquals(100, NicknameCatalog.titles().size());
        assertEquals(101, NicknameCatalog.words().size());
        assertTrue(NicknameCatalog.words().contains("poulephoque"));
        assertTrue(NicknameCatalog.random(new Random(1)).matches("[a-z0-9]+\\.[a-z0-9]+"));
    }

    @Test
    void aPlayerWithoutANicknameIsGivenOneAtLoginForFree() throws Exception {
        UserEndpoints login = new UserEndpoints(users, key -> Uni.createFrom().item(List.of()),
                new XpBoostService(new InMemoryXpBoosts(), users, null, noLock, 1.5, Duration.ofMinutes(30)));
        login.nicknames = service;
        JsonNode params = mapper.readTree("{\"user\":\"" + PUB + "\",\"private_key\":\"secret\"}");
        JsonNode user = mapper.valueToTree(login.login().handle(params).await().indefinitely()).at("/payload/user");
        String name = user.get("nickname").asText();
        assertTrue(name.matches("[a-z0-9]+\\.[a-z0-9]+"), name);
        assertEquals(3, user.get("nicknameChangesLeft").asInt());
        assertTrue(user.get("nicknameProposal").isNull());
        // the same one at the next login
        user = mapper.valueToTree(login.login().handle(params).await().indefinitely()).at("/payload/user");
        assertEquals(name, user.get("nickname").asText());
        // a database that fails does not keep the player out
        login.nicknames = new NicknameService(null, users, noLock, 3);
        JsonNode reply = mapper.valueToTree(login.login().handle(params).await().indefinitely());
        assertEquals(200, reply.get("status").asInt());
        assertFalse(reply.at("/payload/user").has("nickname"));
    }

    @Test
    void aDrawCountsEvenWhenThePlayerKeepsItsNickname() throws Exception {
        String first = service.current(1).await().indefinitely().name();
        JsonNode drawn = draw(PRIV);
        assertEquals(200, drawn.get("status").asInt());
        assertEquals(first, drawn.at("/payload/nickname").asText(), "nothing changes until the player chooses");
        assertEquals(2, drawn.at("/payload/nicknameChangesLeft").asInt());
        String proposal = drawn.at("/payload/nicknameProposal").asText();
        assertNotEquals(first, proposal);

        // the player left before it chose, or sent the request twice: the same one, not counted again
        assertEquals(drawn, draw(PRIV));

        JsonNode kept = choose("false");
        assertEquals(first, kept.at("/payload/nickname").asText());
        assertEquals(2, kept.at("/payload/nicknameChangesLeft").asInt());
        assertTrue(kept.at("/payload/nicknameProposal").isNull());

        proposal = draw(PRIV).at("/payload/nicknameProposal").asText();
        assertEquals(proposal, choose("true").at("/payload/nickname").asText());
        assertEquals(proposal, choose("true").at("/payload/nickname").asText(), "sent twice: nothing more happens");
    }

    @Test
    void theFourthDrawIsRefused() throws Exception {
        for (int i = 0; i < 3; i++) {
            assertEquals(200, draw(PRIV).get("status").asInt());
            choose("true");
        }
        String name = store.states.get(1).nickname();
        JsonNode refused = draw(PRIV);
        assertEquals(410, refused.get("status").asInt());
        assertEquals(0, refused.at("/payload/nicknameChangesLeft").asInt());
        assertEquals(name, refused.at("/payload/nickname").asText());
        assertEquals(3, store.states.get(1).changes());
    }

    @Test
    void twoPlayersNeverHaveTheSameNickname() throws Exception {
        Set<String> names = new HashSet<>();
        for (int user = 1; user <= 500; user++) {
            assertTrue(names.add(service.current(user).await().indefinitely().name()));
        }
        // too many names are taken: a number is added
        store.states.clear();
        store.states.put(2, new State("taken.name", 0, null));
        for (String title : NicknameCatalog.titles()) {
            for (String word : NicknameCatalog.words()) {
                store.states.put(store.states.size() + 10, new State(title + "." + word, 0, null));
            }
        }
        store.refusals = NicknameService.PLAIN_ATTEMPTS;
        String numbered = service.current(1).await().indefinitely().name();
        assertTrue(numbered.matches("[a-z0-9]+\\.[a-z0-9]+\\.2"), numbered);
    }

    @Test
    void aNameGivenToAnotherPlayerSinceTheDrawGetsANumber() throws Exception {
        service.current(1).await().indefinitely();
        String proposal = draw(PRIV).at("/payload/nicknameProposal").asText();
        store.states.put(2, new State(proposal, 0, null));
        assertEquals(proposal + ".2", choose("true").at("/payload/nickname").asText());
    }

    @Test
    void theRequestsAreChecked() throws Exception {
        assertEquals(401, draw("wrong").get("status").asInt());
        assertEquals(400, choose("\"yes\"").get("status").asInt());
        assertEquals(400, mapper.valueToTree(endpoints.drawNickname().handle(null).await().indefinitely())
                .get("status").asInt());
    }
}
