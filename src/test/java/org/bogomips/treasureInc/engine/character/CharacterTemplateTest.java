package org.bogomips.treasureInc.engine.character;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.smallrye.mutiny.Uni;
import org.bogomips.treasureInc.engine.character.CharacterCatalog.Info;
import org.bogomips.treasureInc.engine.character.CharacterCatalog.Rank;
import org.bogomips.treasureInc.engine.character.CharacterCatalog.Tier;
import org.bogomips.treasureInc.engine.item.Equipment.Skill;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.*;

class CharacterTemplateTest {

    private final ObjectMapper mapper = new ObjectMapper();

    /** The table game_characters and its copy in Redis, in memory; the copy is kept as the JSON Redis would hold. */
    static class InMemoryTemplates implements CharacterTemplateService.Repository, CharacterTemplateService.Mirror {
        final Map<Integer, Info> database = new TreeMap<>();
        List<Map<String, Object>> redis;
        int saves;
        int failedWrites;
        int reads;

        @Override
        public Uni<List<Info>> load() {
            return Uni.createFrom().item(List.copyOf(database.values()));
        }

        @Override
        public Uni<List<Info>> saveAll(List<Info> characters, Instant at) {
            saves++;
            characters.forEach(c -> database.put(c.num(), c));
            return Uni.createFrom().item(characters);
        }

        @Override
        public Uni<List<Info>> read() {
            reads++;
            if (redis == null) {
                return Uni.createFrom().nullItem();
            }
            ObjectMapper mapper = new ObjectMapper();
            return Uni.createFrom().item(redis.stream()
                    .map(m -> CharacterCatalog.fromJson(mapper.valueToTree(m))).toList());
        }

        @Override
        public Uni<Void> write(List<Info> characters) {
            if (failedWrites > 0) {
                failedWrites--;
                return Uni.createFrom().failure(new IllegalStateException("Redis unavailable"));
            }
            redis = new ArrayList<>(characters.stream().map(Info::toMap).toList());
            return Uni.createFrom().voidItem();
        }
    }

    private final InMemoryTemplates store = new InMemoryTemplates();
    private final CharacterTemplateService service = new CharacterTemplateService(store, store);
    private final CharacterTemplateEndpoints endpoints = new CharacterTemplateEndpoints(service);

    @AfterEach
    void backToTheDefaults() {
        CharacterCatalog.reset();
    }

    private JsonNode call(String type, String json) throws Exception {
        var handler = type.equals("list") ? endpoints.listGameCharacters() : endpoints.saveGameCharacter();
        return mapper.valueToTree(handler.handle(mapper.readTree(json)).await().indefinitely());
    }

    private String malphas(String tiers) {
        return "{\"num\":20,\"name\":\"Malphas\",\"rank\":\"SSS\",\"sprite\":\"crew_horned_adventurer\","
                + "\"stats\":{\"for\":10,\"con\":10,\"agi\":10,\"luk\":10},\"skills\":[\"riposte\"],\"tiers\":"
                + tiers + "}";
    }

    // ---- the tiers

    @Test
    void theDefaultTiersFollowTheRank() {
        Info malphas = CharacterCatalog.get(20);
        assertEquals(List.of(Tier.stats(1, 2), Tier.skill(2, Skill.THORNS_1), Tier.stats(3, 3),
                Tier.skill(4, Skill.BERSERK_1)), malphas.tiers());
        Info brok = CharacterCatalog.get(2);
        assertEquals(10, brok.tiers().size());
        assertEquals(Tier.skill(100, Skill.TOUGH_1), brok.tiers().get(9));
        assertEquals(4.5, brok.statsPercent(99), 1e-9);
        assertEquals(0.5, brok.statsPercent(19), 1e-9);
        for (Rank rank : Rank.values()) {
            double total = CharacterCatalog.defaultTiers(rank, List.of()).stream()
                    .mapToDouble(Tier::statsPercent).sum();
            assertTrue(total >= 4.5 && total <= 5, rank + " gives " + total + " %");
        }
        List<Map<String, Object>> b = CharacterCatalog.rankTiers(Rank.B);
        assertEquals(9, b.size());
        assertEquals(45, b.get(8).get("duplicates"));
        assertTrue(b.get(8).containsKey("skill") && b.get(8).get("skill") == null, "a skill to choose");
    }

    @Test
    void theDuplicatesRaiseTheStatsAndGiveSkills() {
        Info malphas = CharacterCatalog.get(20);
        assertEquals(malphas.stats(), Leveling.stats(malphas, 1, 0));
        assertEquals(Map.of("for", 22 + 0, "con", 22, "agi", 18, "luk", 27), Leveling.stats(malphas, 1, 1),
                "+2 %, rounded to the nearest: 26.52 is 27, 22.44 is 22");
        assertEquals(Map.of("for", 23, "con", 23, "agi", 19, "luk", 27), Leveling.stats(malphas, 1, 3));
        Map<String, Object> level50 = Leveling.stats(malphas, 50);
        Map<String, Object> level50With4 = Leveling.stats(malphas, 50, 4);
        level50.forEach((k, v) -> assertEquals((int) Math.round((Integer) v * 1.05), level50With4.get(k), k));
        assertEquals(5, malphas.skills(0).size());
        assertEquals(6, malphas.skills(2).size());
        assertEquals(Skill.THORNS_1, malphas.skills(2).get(5));
        assertEquals(7, malphas.skills(1000).size());
        assertEquals(List.of(Tier.skill(2, Skill.THORNS_1)), malphas.reachedAt(2));
    }

    // ---- reading a character

    @Test
    void aCharacterIsReadAndChecked() throws Exception {
        Info info = CharacterCatalog.parse(mapper.readTree(malphas(
                "[{\"duplicates\":2,\"skill\":\"thorns\"},{\"duplicates\":1,\"statsPercent\":2.5}]")));
        assertEquals(Rank.SSS, info.rank());
        assertEquals(List.of(Tier.stats(1, 2.5), Tier.skill(2, Skill.THORNS_1)), info.tiers(), "sorted");
        assertEquals(info, CharacterCatalog.fromJson(mapper.valueToTree(info.toMap())));

        for (String wrong : List.of(
                "[{\"duplicates\":2,\"skill\":\"riposte\"}]", // a skill it has from the start
                "[{\"duplicates\":2,\"skill\":\"luck_charm\"}]", // not a fight skill
                "[{\"duplicates\":2,\"skill\":\"nope\"}]",
                "[{\"duplicates\":0,\"statsPercent\":2}]",
                "[{\"duplicates\":2,\"statsPercent\":0}]",
                "[{\"duplicates\":2,\"statsPercent\":1.234}]",
                "[{\"duplicates\":2,\"statsPercent\":2,\"skill\":\"thorns\"}]",
                "[{\"duplicates\":2}]")) {
            assertThrows(IllegalArgumentException.class, () -> CharacterCatalog.parse(mapper.readTree(malphas(wrong))),
                    wrong);
        }
        assertThrows(IllegalArgumentException.class, () -> CharacterCatalog.parse(mapper.readTree(
                malphas("[]").replace("\"SSS\"", "\"Z\""))));
        assertThrows(IllegalArgumentException.class, () -> CharacterCatalog.parse(mapper.readTree(
                malphas("[]").replace("\"for\":10", "\"for\":-1"))));
    }

    @Test
    void theTranslatedNamesAreReadAndCopied() throws Exception {
        String json = malphas("[]");
        assertNull(CharacterCatalog.parse(mapper.readTree(json)).namePt());
        Info info = CharacterCatalog.parse(mapper.readTree(json.replaceFirst("\\{",
                "{\"nameEn\":\"Malphas the Horned\",\"namePt\":\"Malphas, a Chifruda\",")));
        assertEquals("Malphas the Horned", info.nameEn());
        assertEquals("Malphas, a Chifruda", info.namePt());
        assertEquals(info, CharacterCatalog.fromJson(mapper.valueToTree(info.toMap())));
        GameCharacterRow row = new GameCharacterRow();
        row.copy(info, null);
        assertEquals("Malphas, a Chifruda", row.toInfo().namePt());
        assertThrows(IllegalArgumentException.class, () -> CharacterCatalog.parse(mapper.readTree(
                json.replaceFirst("\\{", "{\"namePt\":\"" + "x".repeat(CharacterCatalog.MAX_NAME + 1) + "\","))));
    }

    // ---- the database and Redis

    @Test
    void anEmptyTableIsFilledWithTheDefaults() {
        service.reload().await().indefinitely();
        assertEquals(21, store.database.size());
        assertEquals(CharacterCatalog.defaults(), List.copyOf(store.database.values()));
        assertEquals(21, store.redis.size());
        assertTrue(store.database.values().stream().allMatch(c -> c.namePt() != null && !c.namePt().isBlank()));
        assertEquals("Malphas, a Chifruda", store.database.get(20).namePt());
        service.reload().await().indefinitely();
        assertEquals(1, store.saves, "written once");
    }

    @Test
    void aNewCharacterIsAddedToTheTableWithoutTouchingTheOthers() {
        service.reload().await().indefinitely();
        Info changed = new Info(5, "Maëlle", Rank.D, null, 9, 9, 9, 9, List.of(), List.of());
        store.database.put(5, changed);
        store.database.remove(21);
        service.reload().await().indefinitely();
        assertEquals("Corvina la comtesse corbeau", store.database.get(21).name());
        assertEquals("Corvina, a condessa corvo", store.database.get(21).namePt());
        assertEquals("crew_raven_countess", store.redis.get(20).get("sprite"));
        assertEquals(changed, store.database.get(5));
    }

    @Test
    void aChangeIsWrittenAndServedAtOnce() throws Exception {
        service.reload().await().indefinitely();
        JsonNode r = call("save", malphas("[{\"duplicates\":1,\"statsPercent\":10}]"));
        assertEquals(200, r.get("status").asInt(), r.toString());
        assertEquals("Malphas", r.at("/payload/name").asText());
        assertEquals("Malphas", CharacterCatalog.get(20).name());
        assertEquals("Malphas", store.database.get(20).name());
        assertEquals("Malphas", store.redis.get(19).get("name"));
        assertEquals(Map.of("for", 11, "con", 11, "agi", 11, "luk", 11), Leveling.stats(CharacterCatalog.get(20), 1, 1));
        assertEquals(21, CharacterCatalog.all().size());
    }

    @Test
    void anotherInstanceReadsTheChangeFromRedis() {
        service.reload().await().indefinitely();
        Info changed = new Info(5, "Maëlle", Rank.D, null, 9, 9, 9, 9, List.of(), List.of());
        store.redis.set(4, changed.toMap());
        service.refresh().await().indefinitely();
        assertEquals("Maëlle", CharacterCatalog.get(5).name());
    }

    @Test
    void failedPublicationIsRetriedFromTheDatabaseBeforeReadingRedis() {
        service.reload().await().indefinitely();
        Info changed = new Info(5, "Maëlle", Rank.D, null, 9, 9, 9, 9, List.of(), List.of());
        store.failedWrites = 2;
        assertThrows(IllegalStateException.class, () -> service.save(changed).await().indefinitely());
        assertEquals(changed, store.database.get(5));
        assertNotEquals("Maëlle", store.redis.get(4).get("name"));

        assertThrows(IllegalStateException.class, () -> service.refresh().await().indefinitely());
        assertEquals(0, store.reads);
        Info otherChange = new Info(6, "Autre", Rank.D, null, 8, 8, 8, 8, List.of(), List.of());
        store.database.put(6, otherChange);
        service.refresh().await().indefinitely();
        assertEquals(0, store.reads);
        assertEquals("Maëlle", store.redis.get(4).get("name"));
        assertEquals("Autre", store.redis.get(5).get("name"));
        CharacterCatalog.reset();
        service.refresh().await().indefinitely();
        assertEquals(1, store.reads);
        assertEquals(changed, CharacterCatalog.get(5));
        assertEquals(otherChange, CharacterCatalog.get(6));
    }

    @Test
    void failedStartupPublicationIsRetried() {
        store.failedWrites = 1;
        assertThrows(IllegalStateException.class, () -> service.reload().await().indefinitely());
        assertEquals(21, store.database.size());
        service.refresh().await().indefinitely();
        assertEquals(0, store.reads);
        assertEquals(21, store.redis.size());
    }

    @Test
    void theAdministrationNeitherAddsNorBreaksCharacters() throws Exception {
        service.reload().await().indefinitely();
        assertEquals(404, call("save", malphas("[]").replace("\"num\":20", "\"num\":22")).get("status").asInt());
        JsonNode bad = call("save", malphas("[{\"duplicates\":2,\"skill\":\"riposte\"}]"));
        assertEquals(400, bad.get("status").asInt());
        assertTrue(bad.get("message").asText().contains("twice"), bad.toString());
        assertEquals("Malphas le Cornu", CharacterCatalog.get(20).name());
    }

    @Test
    void theListHasWhatTheAdministrationNeeds() throws Exception {
        JsonNode r = call("list", "{}");
        assertEquals(200, r.get("status").asInt());
        assertEquals(21, r.at("/payload/characters").size());
        assertEquals("crew_horned_adventurer", r.at("/payload/characters/19/sprite").asText());
        assertEquals("thorns_1", r.at("/payload/characters/19/tiers/1/skill").asText());
        assertEquals("SSS", r.at("/payload/ranks/0/rank").asText());
        assertEquals(7, r.at("/payload/ranks/0/pointsPerLevel").asInt());
        assertTrue(r.at("/payload/ranks/0/tiers/1/skill").isNull());
        assertEquals(100, r.at("/payload/levels/max").asInt());
        r.at("/payload/skills").forEach(s -> assertNotEquals("other", s.get("type").asText()));
    }
}
