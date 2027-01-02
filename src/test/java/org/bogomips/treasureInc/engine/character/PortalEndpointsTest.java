package org.bogomips.treasureInc.engine.character;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.bogomips.treasureInc.engine.messaging.RequestHandler;
import org.bogomips.treasureInc.engine.user.UserService.Currency;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/** The portals as Maestro changes them: checked, written to the database at once, then mirrored in Redis. */
class PortalEndpointsTest {

    private static final String VALID = "{\"code\":\"halloween\",\"name\":\"Portail d'Halloween\",\"image\":\"https://img/h.png\","
            + "\"nameEn\":\"Halloween portal\",\"namePt\":\"Portal do Halloween\","
            + "\"cost\":5000,\"currency\":\"money\",\"enabled\":true,\"sortOrder\":2,"
            + "\"characters\":[{\"num\":19,\"rate\":0.125},{\"num\":2,\"rate\":59.875},{\"num\":11,\"rate\":40}]}";

    private final ObjectMapper mapper = new ObjectMapper();
    private final InMemoryPortals store = new InMemoryPortals();
    private final PortalService portals = store.service();
    private final RecruitService recruits = new RecruitService(null, null, null, null, 10, new Random());
    private final PortalEndpoints endpoints = new PortalEndpoints(portals, recruits);

    private JsonNode call(RequestHandler handler, String json) throws Exception {
        return mapper.valueToTree(handler.handle(mapper.readTree(json)).await().indefinitely());
    }

    private String reasonOf(String json) throws Exception {
        JsonNode r = call(endpoints.savePortal(), json);
        assertEquals(400, r.get("status").asInt(), json);
        return r.get("message").asText();
    }

    private static String withCharacters(String characters) {
        return "{\"code\":\"p\",\"name\":\"P\",\"cost\":10,\"characters\":" + characters + "}";
    }

    @Test
    void aPortalIsSavedInTheDatabaseThenInRedis() throws Exception {
        JsonNode r = call(endpoints.savePortal(), VALID);
        assertEquals(200, r.get("status").asInt(), r.toString());
        assertEquals("halloween", r.at("/payload/code").asText());
        assertEquals("money", r.at("/payload/currency").asText());
        assertFalse(r.at("/payload/updatedAt").isNull());
        assertEquals(List.of(2, 11, 19), r.at("/payload/characters").findValuesAsText("num").stream()
                .map(Integer::parseInt).toList(), "by number");
        assertEquals(0.125, r.at("/payload/characters/2/rate").asDouble(), 1e-9);

        Portal stored = store.database.get("halloween");
        assertEquals(Currency.MONEY, stored.currency());
        assertEquals(5000, stored.cost());
        assertEquals("Halloween portal", stored.nameEn());
        assertEquals("Portal do Halloween", stored.namePt());
        assertEquals("Portal do Halloween", r.at("/payload/namePt").asText());
        assertEquals("Portal do Halloween", stored.toPlayerMap(10).get("namePt"));
        assertEquals(List.of(new Portal.Entry(2, 59_875), new Portal.Entry(11, 40_000), new Portal.Entry(19, 125)),
                stored.characters());
        assertEquals(1, store.redis.size(), "mirrored in Redis");
        assertEquals("halloween", store.redis.get(0).get("code"));
        assertNotNull(portals.openPortal("halloween"), "known at once by this instance");

        // what an instance reads again from Redis is the same portal
        PortalService other = new PortalService(new InMemoryPortals(), store);
        other.refresh().await().indefinitely();
        assertEquals(stored, other.openPortal("halloween"));
    }

    @Test
    void theAdministrationListsEveryPortalWithWhatItNeedsToEditThem() throws Exception {
        call(endpoints.savePortal(), VALID);
        call(endpoints.savePortal(), VALID.replace("\"halloween\"", "\"off\"").replace("\"enabled\":true", "\"enabled\":false"));
        store.redis = null;

        JsonNode r = call(endpoints.listPortals(), "{}");
        assertEquals(200, r.get("status").asInt());
        assertEquals(2, r.at("/payload/portals").size(), "the disabled one too");
        assertEquals(CharacterCatalog.all().size(), r.at("/payload/characters").size());
        assertEquals("Malphas le Cornu", r.at("/payload/characters/19/name").asText());
        assertEquals("SSS", r.at("/payload/rankRates/0/rank").asText());
        assertEquals(40.0, r.at("/payload/rankRates/6/percent").asDouble(), 1e-9);
        assertEquals(10, r.at("/payload/multi").asInt());
        assertNotNull(store.redis, "read again from the database, and copied back to Redis");
        assertEquals(1, portals.open().size());
    }

    @Test
    void aPortalFeaturesSomeOfItsCharacters() throws Exception {
        JsonNode r = call(endpoints.savePortal(),
                withCharacters("[{\"num\":19,\"rate\":1,\"featured\":true},{\"num\":2,\"rate\":99}]"));
        assertEquals(200, r.get("status").asInt(), r.toString());
        assertTrue(r.at("/payload/characters/1/featured").asBoolean());
        assertTrue(r.at("/payload/characters/0/featured").isMissingNode(), "told only for the featured ones");
        Portal stored = store.database.get("p");
        assertEquals(List.of(new Portal.Entry(2, 99_000), new Portal.Entry(19, 1_000, true)), stored.characters());

        JsonNode seen = mapper.valueToTree(stored.toPlayerMap(10));
        assertFalse(seen.at("/characters/0/featured").asBoolean(true));
        assertTrue(seen.at("/characters/1/featured").asBoolean());

        PortalService other = new PortalService(new InMemoryPortals(), store);
        other.refresh().await().indefinitely();
        assertEquals(stored, other.openPortal("p"), "kept in Redis");

        assertTrue(reasonOf(withCharacters("[{\"num\":1,\"rate\":100,\"featured\":\"yes\"}]")).contains("featured"));
    }

    @Test
    void aPortalIsDeleted() throws Exception {
        call(endpoints.savePortal(), VALID);
        assertEquals(200, call(endpoints.deletePortal(), "{\"code\":\"halloween\"}").get("status").asInt());
        assertTrue(store.database.isEmpty());
        assertTrue(store.redis.isEmpty());
        assertNull(portals.openPortal("halloween"));
        assertEquals(404, call(endpoints.deletePortal(), "{\"code\":\"halloween\"}").get("status").asInt());
        assertEquals(400, call(endpoints.deletePortal(), "{}").get("status").asInt());
    }

    @Test
    void aWrongPortalIsRefusedWithTheReason() throws Exception {
        assertTrue(reasonOf("{\"name\":\"P\",\"cost\":1,\"characters\":[{\"num\":1,\"rate\":100}]}").contains("code"));
        assertTrue(reasonOf("{\"code\":\"Pas bon\",\"name\":\"P\",\"cost\":1,\"characters\":[{\"num\":1,\"rate\":100}]}")
                .contains("lowercase"));
        assertTrue(reasonOf("{\"code\":\"p\",\"cost\":1,\"characters\":[{\"num\":1,\"rate\":100}]}").contains("name"));
        assertTrue(reasonOf("{\"code\":\"p\",\"name\":\"P\",\"characters\":[{\"num\":1,\"rate\":100}]}").contains("cost"));
        assertTrue(reasonOf("{\"code\":\"p\",\"name\":\"P\",\"cost\":-1,\"characters\":[{\"num\":1,\"rate\":100}]}").contains("cost"));
        assertTrue(reasonOf("{\"code\":\"p\",\"name\":\"P\",\"cost\":1,\"currency\":\"euros\",\"characters\":[{\"num\":1,\"rate\":100}]}")
                .contains("currency"));
        assertTrue(reasonOf(withCharacters("[]")).contains("one character at least"));
        assertTrue(reasonOf(withCharacters("[{\"num\":99,\"rate\":100}]")).contains("99 does not exist"));
        assertTrue(reasonOf(withCharacters("[{\"num\":1,\"rate\":50},{\"num\":1,\"rate\":50}]")).contains("twice"));
        assertTrue(reasonOf(withCharacters("[{\"num\":1,\"rate\":0},{\"num\":2,\"rate\":100}]")).contains("above 0"));
        assertTrue(reasonOf(withCharacters("[{\"num\":1,\"rate\":50.0001},{\"num\":2,\"rate\":49.9999}]"))
                .contains("three decimals"));
        assertEquals("Bad Request: the rates add up to 99.9 %, not 100 %",
                reasonOf(withCharacters("[{\"num\":1,\"rate\":50},{\"num\":2,\"rate\":49.9}]")));
        assertTrue(store.database.isEmpty(), "nothing was written");
    }

    @Test
    void aPortalIsInGemsAndEnabledByDefault() throws Exception {
        JsonNode r = call(endpoints.savePortal(), withCharacters("[{\"num\":1,\"rate\":33.333},{\"num\":2,\"rate\":66.667}]"));
        assertEquals(200, r.get("status").asInt(), r.toString());
        Portal p = store.database.get("p");
        assertEquals(Currency.GEMS, p.currency());
        assertTrue(p.enabled());
        assertEquals(0, p.sortOrder());
        assertNull(p.image());
        assertEquals(Portal.TOTAL_WEIGHT, p.totalWeight());
        assertEquals(Map.of("rank", "C", "percent", 33.333), p.rates().get(0));
    }

    // ---- the guarantee, the tokens and the exchange

    private static final String BARON = "[{\"num\":19,\"rate\":1},{\"num\":2,\"rate\":99}]";

    private static String with(String fields, String characters) {
        return withCharacters(characters).replace("\"cost\"", fields + ",\"cost\"");
    }

    @Test
    void aPortalHasNeitherGuaranteeNorTokensUntilTheyAreSet() throws Exception {
        JsonNode r = call(endpoints.savePortal(), withCharacters(BARON)).get("payload");
        assertTrue(r.get("pityRank").isNull());
        assertTrue(r.get("pityDraws").isNull());
        assertEquals(0, r.get("tokens").asInt());
        assertTrue(r.at("/characters/1/exchangeFrom").isNull());
        assertNull(store.database.get("p").pity());
    }

    @Test
    void whatIsLeftOutKeepsItsValueAndNullErasesIt() throws Exception {
        String dated = BARON.replace("\"rate\":1}", "\"rate\":1,\"exchangeFrom\":\"2027-02-14T00:00:00Z\"}");
        JsonNode r = call(endpoints.savePortal(), with("\"pityRank\":\"SS\",\"pityDraws\":80,\"tokens\":10", dated));
        assertEquals(200, r.get("status").asInt(), r.toString());
        assertEquals("SS", r.at("/payload/pityRank").asText());
        Portal set = store.database.get("p");
        assertEquals(new Portal.Pity(CharacterCatalog.Rank.SS, 80), set.pity());
        assertEquals(10, set.tokens());

        // a file exported before these settings
        r = call(endpoints.savePortal(), withCharacters(BARON));
        assertEquals(200, r.get("status").asInt(), r.toString());
        Portal kept = store.database.get("p");
        assertEquals(set.withUpdatedAt(null), kept.withUpdatedAt(null));

        PortalService other = new PortalService(new InMemoryPortals(), store);
        other.refresh().await().indefinitely();
        assertEquals(kept, other.openPortal("p"), "kept in Redis");

        assertEquals(40, call(endpoints.savePortal(), with("\"pityDraws\":40", BARON)).at("/payload/pityDraws").asInt());
        call(endpoints.savePortal(), with("\"pityRank\":null,\"pityDraws\":null,\"tokens\":null",
                dated.replace("\"2027-02-14T00:00:00Z\"", "null")));
        Portal off = store.database.get("p");
        assertNull(off.pity());
        assertEquals(0, off.tokens());
        assertTrue(off.characters().stream().allMatch(e -> e.exchangeFrom() == null));
    }

    @Test
    void theDailyDiscountIsForThePortalsInGems() throws Exception {
        assertFalse(call(endpoints.savePortal(), withCharacters(BARON)).at("/payload/dailyDiscount").asBoolean(true));
        assertTrue(call(endpoints.savePortal(), with("\"dailyDiscount\":true", BARON)).at("/payload/dailyDiscount").asBoolean());
        call(endpoints.savePortal(), withCharacters(BARON));
        Portal kept = store.database.get("p");
        assertTrue(kept.dailyDiscount(), "left out: kept");
        PortalService other = new PortalService(new InMemoryPortals(), store);
        other.refresh().await().indefinitely();
        assertEquals(kept, other.openPortal("p"), "kept in Redis");

        assertTrue(reasonOf(with("\"dailyDiscount\":true,\"currency\":\"money\"", BARON)).contains("gems"));
        assertTrue(reasonOf(with("\"dailyDiscount\":1", BARON)).contains("true or false"));
        call(endpoints.savePortal(), with("\"currency\":\"money\"", BARON));
        assertFalse(store.database.get("p").dailyDiscount(), "a portal now in gold loses it");
        call(endpoints.savePortal(), with("\"dailyDiscount\":true", BARON));
        call(endpoints.savePortal(), with("\"dailyDiscount\":null", BARON));
        assertFalse(store.database.get("p").dailyDiscount());
    }

    @Test
    void aWrongGuaranteeIsRefusedWithTheReason() throws Exception {
        String weak = "[{\"num\":18,\"rate\":1},{\"num\":2,\"rate\":99}]";
        assertTrue(reasonOf(with("\"pityRank\":\"SS\",\"pityDraws\":80", weak)).contains("or better but has none"));
        assertTrue(reasonOf(with("\"pityRank\":\"SS\"", BARON)).contains("both"));
        assertTrue(reasonOf(with("\"pityDraws\":80", BARON)).contains("both"));
        assertTrue(reasonOf(with("\"pityRank\":\"X\",\"pityDraws\":80", BARON)).contains("pityRank is one of"));
        assertTrue(reasonOf(with("\"pityRank\":\"SS\",\"pityDraws\":0", BARON)).contains("pityDraws"));
        assertTrue(reasonOf(with("\"tokens\":-1", BARON)).contains("tokens"));
        assertTrue(reasonOf(withCharacters("[{\"num\":1,\"rate\":100,\"exchangeFrom\":\"demain\"}]")).contains("exchangeFrom"));
        assertTrue(store.database.isEmpty(), "nothing was written");

        call(endpoints.savePortal(), with("\"pityRank\":\"SS\",\"pityDraws\":80", BARON));
        assertTrue(reasonOf(withCharacters(weak)).contains("or better but has none"), "the guarantee it keeps, too");
    }
}
