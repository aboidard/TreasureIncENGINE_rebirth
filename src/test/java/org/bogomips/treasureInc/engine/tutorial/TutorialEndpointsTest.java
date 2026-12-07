package org.bogomips.treasureInc.engine.tutorial;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.smallrye.mutiny.Multi;
import io.smallrye.mutiny.Uni;
import org.bogomips.treasureInc.engine.item.Equipment;
import org.bogomips.treasureInc.engine.item.ItemInfo;
import org.bogomips.treasureInc.engine.messaging.RequestHandler;
import org.bogomips.treasureInc.engine.user.UserInfo;
import org.bogomips.treasureInc.engine.user.UserService;
import org.bogomips.treasureInc.engine.user.UserService.CachedSession;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

class TutorialEndpointsTest {

    private static final String PUB = "12345678900";
    private static final String PRIV = "secret";
    private static final int USER_ID = 1;

    private final ObjectMapper mapper = new ObjectMapper();
    private final InMemoryTutorials steps = new InMemoryTutorials();

    private final UserService.Repository userRepo = new UserService.Repository() {
        public Uni<UserInfo> login(String pub, String priv) {
            return authenticate(pub, priv);
        }

        public Uni<UserInfo> authenticate(String pub, String priv) {
            return Uni.createFrom().item(PUB.equals(pub) && PRIV.equals(priv)
                    ? new UserInfo(USER_ID, pub, 10000, "t", "t", "t") : null);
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

    private final UserService.Cache noCache = new UserService.Cache() {
        public Uni<CachedSession> get(String k) {
            return Uni.createFrom().nullItem();
        }

        public Uni<Void> put(String k, CachedSession s) {
            return Uni.createFrom().voidItem();
        }

        public Multi<CachedSession> scan() {
            return Multi.createFrom().empty();
        }

        public Uni<Void> evict(String k) {
            return Uni.createFrom().voidItem();
        }
    };

    private final UserService.Lock noLock = new UserService.Lock() {
        public <T> Uni<T> withLock(String publicKey, Supplier<Uni<T>> action) {
            return Uni.createFrom().deferred(action::get);
        }
    };

    private final TutorialEndpoints endpoints = new TutorialEndpoints(steps.service(),
            new UserService(userRepo, noCache, noLock, 10000));

    private JsonNode call(RequestHandler handler, String fields) throws Exception {
        return mapper.valueToTree(handler.handle(mapper.readTree("{\"user\":\"" + PUB + "\",\"private_key\":\""
                + PRIV + "\"" + fields + "}")).await().indefinitely());
    }

    @Test
    void aNewPlayerStartsTheTutorialAndAnOlderOneHasFinishedIt() throws Exception {
        JsonNode older = call(endpoints.getTutorial(), "");
        assertEquals(200, older.get("status").asInt());
        assertEquals(Tutorial.DONE, older.at("/payload/step").asInt());
        assertTrue(older.at("/payload/done").asBoolean());

        steps.steps.put(USER_ID, Tutorial.WELCOME);
        JsonNode fresh = call(endpoints.getTutorial(), "");
        assertEquals(Tutorial.WELCOME, fresh.at("/payload/step").asInt());
        assertFalse(fresh.at("/payload/done").asBoolean());
        assertEquals(Tutorial.CHARACTER, fresh.at("/payload/character").asInt());
        assertEquals(Tutorial.FLOORS, fresh.at("/payload/floors").asInt());
        assertEquals(Tutorial.recruitCost(), fresh.at("/payload/recruitCost").asInt());
    }

    @Test
    void theStepOnlyGoesForward() throws Exception {
        steps.steps.put(USER_ID, Tutorial.WELCOME);
        assertEquals(Tutorial.SELL, call(endpoints.setTutorialStep(), ",\"step\":4").at("/payload/step").asInt());
        assertEquals(Tutorial.SELL, call(endpoints.setTutorialStep(), ",\"step\":1").at("/payload/step").asInt(),
                "a step behind changes nothing");
        assertTrue(call(endpoints.setTutorialStep(), ",\"step\":7").at("/payload/done").asBoolean());
    }

    @Test
    void theRequestsCheckTheirParameters() throws Exception {
        assertEquals(400, call(endpoints.setTutorialStep(), ",\"step\":8").get("status").asInt());
        assertEquals(400, call(endpoints.setTutorialStep(), ",\"step\":-1").get("status").asInt());
        assertEquals(400, call(endpoints.setTutorialStep(), "").get("status").asInt());
        JsonNode stranger = mapper.valueToTree(endpoints.getTutorial().handle(mapper.readTree(
                "{\"user\":\"" + PUB + "\",\"private_key\":\"bad\"}")).await().indefinitely());
        assertEquals(401, stranger.get("status").asInt());
    }

    @Test
    void theChestHoldsOneEquipmentAndTrinketsThatPayTheSummon() {
        List<ItemInfo> items = Tutorial.chests("t").stream().flatMap(List::stream).toList();
        assertEquals(5, items.size());
        List<ItemInfo> equipments = items.stream().filter(ItemInfo::equipable).toList();
        assertEquals(1, equipments.size(), "a single equipment");
        assertEquals(Equipment.Slot.WEAPON.number(), Equipment.slot(equipments.get(0).stats()));
        assertTrue(Equipment.forgeable(equipments.get(0).graphics()), "the sprite of a weapon");
        assertEquals(7000, Tutorial.recruitCost(), "what the four trinkets sell for");
        assertTrue(items.stream().allMatch(item -> item.graphics() < 181), "sprites of the sheet of the client");
    }
}
