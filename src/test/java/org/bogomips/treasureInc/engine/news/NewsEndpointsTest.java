package org.bogomips.treasureInc.engine.news;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.smallrye.mutiny.Uni;
import org.bogomips.treasureInc.engine.messaging.RequestHandler;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.*;

class NewsEndpointsTest {

    private static final Instant NOW = Instant.parse("2026-12-25T10:00:00Z");
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 1, 2, 3};
    private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 1, 2};

    private final ObjectMapper mapper = new ObjectMapper();
    private final Map<String, NewsArticle> table = new TreeMap<>();
    private final Map<String, NewsImage> images = new HashMap<>();
    private List<NewsArticle> mirrored;

    private final NewsService.Repository repository = new NewsService.Repository() {
        @Override
        public Uni<List<NewsArticle>> load() {
            return Uni.createFrom().item(List.copyOf(table.values()));
        }

        @Override
        public Uni<NewsArticle> save(NewsArticle a) {
            NewsArticle old = table.get(a.code());
            NewsArticle stored = old == null ? a : a.withPublication(old.published(), old.sortOrder(), old.publishedAt());
            table.put(a.code(), stored);
            return Uni.createFrom().item(stored);
        }

        @Override
        public Uni<Boolean> delete(String code, Instant at) {
            place(NewsOrder.without(table.values(), code), at);
            return Uni.createFrom().item(table.remove(code) != null);
        }

        @Override
        public Uni<Boolean> publish(String code, int position, Instant at) {
            place(NewsOrder.with(table.values(), code, position), at);
            return Uni.createFrom().item(true);
        }

        @Override
        public Uni<Boolean> unpublish(String code, Instant at) {
            place(NewsOrder.without(table.values(), code), at);
            return Uni.createFrom().item(table.containsKey(code));
        }

        private void place(List<String> order, Instant at) {
            table.replaceAll((code, a) -> {
                int position = order.indexOf(code) + 1;
                return a.withPublication(position > 0, position,
                        position > 0 && !a.published() ? at : a.publishedAt());
            });
        }

        @Override
        public Uni<NewsImage> image(String id) {
            return Uni.createFrom().item(images.get(id));
        }

        @Override
        public Uni<Void> saveImage(NewsImage image, Instant at) {
            images.put(image.id(), image);
            return Uni.createFrom().voidItem();
        }
    };

    private final NewsService.Mirror mirror = new NewsService.Mirror() {
        @Override
        public Uni<List<NewsArticle>> read() {
            return Uni.createFrom().item(mirrored);
        }

        @Override
        public Uni<Void> write(List<NewsArticle> published) {
            mirrored = published;
            return Uni.createFrom().voidItem();
        }
    };

    private final NewsService service = new NewsService(repository, mirror, Clock.fixed(NOW, ZoneOffset.UTC));
    private final NewsEndpoints endpoints = new NewsEndpoints(service);

    private JsonNode call(RequestHandler handler, String params) throws Exception {
        return mapper.valueToTree(handler.handle(mapper.readTree(params)).await().indefinitely());
    }

    private void article(String code) throws Exception {
        JsonNode out = call(endpoints.saveNews(),
                "{\"code\":\"" + code + "\",\"title\":\"Titre " + code + "\",\"body\":\"Du texte\"}");
        assertEquals(200, out.get("status").asInt(), out.toString());
    }

    private JsonNode publish(String code, int position) throws Exception {
        return call(endpoints.publishNews(), "{\"code\":\"" + code + "\",\"position\":" + position + "}");
    }

    private List<String> shown() throws Exception {
        List<String> codes = new ArrayList<>();
        call(endpoints.getNews(), "{}").at("/payload/news").forEach(a -> codes.add(a.get("code").asText()));
        return codes;
    }

    @Test
    void onlyTheNewsOfTheGameAreRefusedDuringAMaintenance() {
        assertFalse(endpoints.getNews().admin());
        // Maestro reads the pictures with it
        assertTrue(endpoints.getNewsImage().admin());
        for (RequestHandler h : List.of(endpoints.listNews(), endpoints.saveNews(), endpoints.deleteNews(),
                endpoints.publishNews(), endpoints.unpublishNews(), endpoints.saveNewsImage())) {
            assertTrue(h.admin(), h.type());
        }
    }

    @Test
    void anArticleSavedIsNotPublished() throws Exception {
        article("a");
        assertEquals(List.of(), shown());
        JsonNode listed = call(endpoints.listNews(), "{}").at("/payload/news/0");
        assertFalse(listed.get("published").asBoolean());
        assertTrue(listed.get("publishedAt").isNull());
        assertEquals(NOW.toString(), listed.get("updatedAt").asText());
    }

    @Test
    void publishingMovingAndUnpublishingKeepThePositionsContiguous() throws Exception {
        for (String code : List.of("a", "b", "c", "d")) {
            article(code);
        }
        publish("a", 1);
        publish("b", 1);
        publish("c", 99);
        assertEquals(List.of("b", "a", "c"), shown());
        publish("d", 2);
        assertEquals(List.of("b", "d", "a", "c"), shown());
        // moves
        publish("b", 3);
        assertEquals(List.of("d", "a", "b", "c"), shown());
        assertEquals(List.of(1, 2, 3, 4), mirrored.stream().map(NewsArticle::sortOrder).toList());

        JsonNode out = call(endpoints.unpublishNews(), "{\"code\":\"a\"}");
        assertEquals(List.of("d", "b", "c"), shown());
        assertEquals("a", out.at("/payload/news/3/code").asText());
        assertEquals(0, out.at("/payload/news/3/sortOrder").asInt());
        // an archive, not a draft
        assertEquals(NOW.toString(), out.at("/payload/news/3/publishedAt").asText());

        call(endpoints.deleteNews(), "{\"code\":\"d\"}");
        assertEquals(List.of("b", "c"), shown());
        assertEquals(List.of(1, 2), mirrored.stream().map(NewsArticle::sortOrder).toList());
        publish("a", 1);
        assertEquals(List.of("a", "b", "c"), shown());
    }

    @Test
    void savingAPublishedArticleKeepsItsPlace() throws Exception {
        article("a");
        article("b");
        publish("a", 1);
        publish("b", 2);
        call(endpoints.saveNews(), "{\"code\":\"a\",\"title\":\"Autre\",\"titleEn\":\"Other\",\"titlePt\":\"Outro\",\"body\":\"x\\r\\ny\",\"published\":false,\"sortOrder\":9}");
        assertEquals(List.of("a", "b"), shown());
        JsonNode a = call(endpoints.getNews(), "{}").at("/payload/news/0");
        assertEquals("Other", a.get("titleEn").asText());
        assertEquals("Outro", a.get("titlePt").asText());
        assertTrue(a.get("bodyPt").isNull());
        assertEquals("x\ny", a.get("body").asText());
        assertFalse(a.has("published"));
        assertEquals(400, call(endpoints.saveNews(), "{\"code\":\"a\",\"title\":\"Autre\"}").get("status").asInt());
    }

    @Test
    void whatCannotBePublished() throws Exception {
        assertEquals(404, publish("absent", 1).get("status").asInt());
        assertEquals(404, call(endpoints.unpublishNews(), "{\"code\":\"absent\"}").get("status").asInt());
        assertEquals(404, call(endpoints.deleteNews(), "{\"code\":\"absent\"}").get("status").asInt());
        call(endpoints.saveNews(), "{\"code\":\"vide\",\"title\":\"Sans contenu\"}");
        assertEquals(400, publish("vide", 1).get("status").asInt());
        article("a");
        assertEquals(400, publish("a", 0).get("status").asInt());
        assertEquals(400, call(endpoints.publishNews(), "{\"code\":\"a\",\"position\":\"haut\"}").get("status").asInt());
        assertEquals(List.of(), shown());
    }

    @Test
    void wrongArticlesAreRefused() throws Exception {
        String big = "x".repeat(NewsArticle.MAX_BODY + 1);
        for (String wrong : List.of("[]", "{\"title\":\"t\"}", "{\"code\":\"a\"}", "{\"code\":\"A b\",\"title\":\"t\"}",
                "{\"code\":\"a\",\"title\":\"t\",\"category\":\"pub\"}", "{\"code\":\"a\",\"title\":3}",
                "{\"code\":\"a\",\"title\":\"t\",\"image\":\"http://x.fr/a.png\"}",
                "{\"code\":\"a\",\"title\":\"t\",\"image\":\"upload:../secret\"}",
                "{\"code\":\"a\",\"title\":\"t\",\"bodyEn\":\"" + big + "\"}",
                "{\"code\":\"a\",\"title\":\"t\",\"bodyPt\":\"" + big + "\"}")) {
            assertEquals(400, call(endpoints.saveNews(), wrong).get("status").asInt(), wrong.substring(0, Math.min(60, wrong.length())));
        }
        for (String image : List.of("https://www.treasure-inc.fr/a.png", "Events/lancement", "upload:" + "a".repeat(32))) {
            assertEquals(200, call(endpoints.saveNews(), "{\"code\":\"a\",\"title\":\"t\",\"image\":\"" + image + "\"}")
                    .get("status").asInt(), image);
        }
    }

    @Test
    void theArticlesSurviveTheRedisCopy() throws Exception {
        call(endpoints.saveNews(), "{\"code\":\"a\",\"category\":\"tip\",\"title\":\"T\",\"titleEn\":\"E\",\"summary\":\"s\","
                + "\"summaryEn\":\"e\",\"image\":\"Events/x\",\"body\":\"b\",\"bodyEn\":\"c\","
                + "\"titlePt\":\"P\",\"summaryPt\":\"r\",\"bodyPt\":\"d\"}");
        publish("a", 1);
        NewsArticle a = mirrored.getFirst();
        assertEquals(List.of("P", "r", "d"), List.of(a.titlePt(), a.summaryPt(), a.bodyPt()));
        assertEquals(a, NewsArticle.fromJson(mapper.valueToTree(a.toMap())));
    }

    @Test
    void anotherInstanceReadsRedisAndTheDatabaseWithoutIt() throws Exception {
        article("a");
        publish("a", 1);
        NewsService other = new NewsService(repository, mirror, Clock.fixed(NOW, ZoneOffset.UTC));
        other.refresh().await().indefinitely();
        assertEquals("a", other.published().getFirst().code());
        mirrored = null;
        NewsService third = new NewsService(repository, mirror, Clock.fixed(NOW, ZoneOffset.UTC));
        third.refresh().await().indefinitely();
        assertEquals("a", third.published().getFirst().code());
        assertNotNull(mirrored);
    }

    private static String picture(String mime, byte[] bytes) {
        return "{\"mime\":\"" + mime + "\",\"data\":\"" + Base64.getEncoder().encodeToString(bytes) + "\"}";
    }

    @Test
    void aPictureIsKeptOnceAndReadBack() throws Exception {
        JsonNode saved = call(endpoints.saveNewsImage(), picture("image/png", PNG));
        assertEquals(200, saved.get("status").asInt(), saved.toString());
        String id = saved.at("/payload/id").asText();
        assertEquals("upload:" + id, saved.at("/payload/image").asText());
        assertEquals(id, call(endpoints.saveNewsImage(), picture("image/png", PNG)).at("/payload/id").asText());
        assertEquals(1, images.size());
        JsonNode read = call(endpoints.getNewsImage(), "{\"id\":\"" + id + "\"}");
        assertEquals("image/png", read.at("/payload/mime").asText());
        assertArrayEquals(PNG, Base64.getDecoder().decode(read.at("/payload/data").asText()));
        assertEquals(200, call(endpoints.saveNewsImage(), picture("image/jpeg", JPEG)).get("status").asInt());

        assertEquals(404, call(endpoints.getNewsImage(), "{\"id\":\"" + "0".repeat(32) + "\"}").get("status").asInt());
        assertEquals(400, call(endpoints.getNewsImage(), "{\"id\":\"../x\"}").get("status").asInt());
    }

    @Test
    void whatIsNotTheAnnouncedPictureIsRefused() throws Exception {
        for (String wrong : List.of(picture("image/png", JPEG), picture("image/jpeg", PNG), picture("image/gif", PNG),
                picture("image/png", "<svg onload=alert(1)>".getBytes()), "{\"mime\":\"image/png\",\"data\":\"***\"}", "{}",
                picture("image/png", java.util.Arrays.copyOf(PNG, NewsImage.MAX_BYTES + 1)))) {
            assertEquals(400, call(endpoints.saveNewsImage(), wrong).get("status").asInt());
        }
        assertEquals(200, call(endpoints.saveNewsImage(),
                picture("image/png", java.util.Arrays.copyOf(PNG, NewsImage.MAX_BYTES))).get("status").asInt());
        assertEquals(1, images.size());
    }
}
