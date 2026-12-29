package org.bogomips.treasureInc.engine.news;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * An article of the news of the game (patch notes, events under way, tips). Kept in the database (table
 * news_articles), written and published from Maestro (see {@link NewsService}).
 *
 * @param code        the id of the article, e.g. "patch-1-9"
 * @param category    one of {@link #CATEGORIES}
 * @param titleEn     the English title; null when none: the client shows the French one, as for the other texts
 * @param titlePt     the Portuguese (Brazil) title; null when none: the client shows the English one, or else the
 * French one
 * @param image       the cover: "upload:&lt;id&gt;" for a picture sent from Maestro ({@link NewsImage}), an https URL, or
 *                    the name of a sprite of the client; null: none
 * @param body        the content, in the small subset of Markdown the client and the administration know: "## " heading,
 *                    "- " bullet, **bold**, ![caption](image) alone on its line, an empty line between paragraphs
 * @param published   shown to the players; false: a draft, or an old article kept aside
 * @param sortOrder   the position among the published articles, from 1 with no hole; 0 when not published
 * @param publishedAt when it was published for the last time; null: never
 * @param updatedAt   the last change of its content
 */
public record NewsArticle(String code, String category, String title, String titleEn, String titlePt, String summary,
                          String summaryEn, String summaryPt, String image, String body, String bodyEn, String bodyPt,
                          boolean published, int sortOrder, Instant publishedAt, Instant updatedAt) {

    public static final Pattern CODE = Pattern.compile("[a-z0-9_-]{1,40}");
    public static final String UPDATE = "update";
    /** A patch note, an event under way, some advice. */
    public static final List<String> CATEGORIES = List.of(UPDATE, "event", "tip");
    public static final int MAX_TITLE = 100;
    public static final int MAX_SUMMARY = 300;
    public static final int MAX_IMAGE = 500;
    public static final int MAX_BODY = 20_000;
    /** What a reference to a picture sent from Maestro starts with; its id follows. */
    public static final String UPLOAD_PREFIX = "upload:";
    /** The name of a sprite of the client, maybe with its folder. */
    private static final Pattern SPRITE = Pattern.compile("[A-Za-z0-9_][A-Za-z0-9_ /-]*");

    /** Whether there is something to read behind the summary. */
    public boolean hasBody() {
        return body != null && !body.isBlank();
    }

    public NewsArticle withUpdatedAt(Instant at) {
        return new NewsArticle(code, category, title, titleEn, titlePt, summary, summaryEn, summaryPt, image, body,
                bodyEn, bodyPt, published, sortOrder, publishedAt, at);
    }

    public NewsArticle withPublication(boolean published, int sortOrder, Instant publishedAt) {
        return new NewsArticle(code, category, title, titleEn, titlePt, summary, summaryEn, summaryPt, image, body,
                bodyEn, bodyPt, published, sortOrder, publishedAt, updatedAt);
    }

    /** Everything about the article: the JSON mirrored in Redis and what Maestro reads. */
    public Map<String, Object> toMap() {
        Map<String, Object> m = toPlayerMap();
        m.put("published", published);
        m.put("sortOrder", sortOrder);
        m.put("updatedAt", iso(updatedAt));
        return m;
    }

    /** What the players read. */
    public Map<String, Object> toPlayerMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("code", code);
        m.put("category", category);
        m.put("title", title);
        m.put("titleEn", titleEn);
        m.put("titlePt", titlePt);
        m.put("summary", summary);
        m.put("summaryEn", summaryEn);
        m.put("summaryPt", summaryPt);
        m.put("image", image);
        m.put("body", body);
        m.put("bodyEn", bodyEn);
        m.put("bodyPt", bodyPt);
        m.put("publishedAt", iso(publishedAt));
        return m;
    }

    /** Reads {@link #toMap}; null when it is not an article. */
    public static NewsArticle fromJson(JsonNode node) {
        String code = textOrNull(node, "code");
        if (code == null) {
            return null;
        }
        return new NewsArticle(code, categoryOrDefault(textOrNull(node, "category")), textOrNull(node, "title"),
                textOrNull(node, "titleEn"), textOrNull(node, "titlePt"), textOrNull(node, "summary"),
                textOrNull(node, "summaryEn"), textOrNull(node, "summaryPt"), textOrNull(node, "image"),
                textOrNull(node, "body"), textOrNull(node, "bodyEn"), textOrNull(node, "bodyPt"),
                node.path("published").asBoolean(false), node.path("sortOrder").asInt(0),
                instantOrNull(node, "publishedAt"), instantOrNull(node, "updatedAt"));
    }

    /**
     * Reads an article sent by Maestro: {code, category, title, titleEn, titlePt, summary, summaryEn, summaryPt, image,
     * body, bodyEn, bodyPt}. Only code and title are required. Whether it is published, and where, is not read: see
     * publishNews.
     *
     * @throws IllegalArgumentException with what is wrong
     */
    public static NewsArticle parse(JsonNode node) {
        if (node == null || !node.isObject()) {
            throw new IllegalArgumentException("an article is required");
        }
        String code = text(node, "code", 40, true);
        if (!CODE.matcher(code).matches()) {
            throw new IllegalArgumentException("code is 1 to 40 lowercase letters, digits, - or _");
        }
        String category = text(node, "category", 20, false);
        category = category == null ? UPDATE : category.toLowerCase(Locale.ROOT);
        if (!CATEGORIES.contains(category)) {
            throw new IllegalArgumentException("category is one of " + String.join(", ", CATEGORIES));
        }
        String image = text(node, "image", MAX_IMAGE, false);
        if (image != null && !validImage(image)) {
            throw new IllegalArgumentException("image is " + UPLOAD_PREFIX
                    + "<id of a picture sent>, an https address or the name of a sprite of the client");
        }
        return new NewsArticle(code, category, text(node, "title", MAX_TITLE, true),
                text(node, "titleEn", MAX_TITLE, false), text(node, "titlePt", MAX_TITLE, false),
                text(node, "summary", MAX_SUMMARY, false), text(node, "summaryEn", MAX_SUMMARY, false),
                text(node, "summaryPt", MAX_SUMMARY, false), image, text(node, "body", MAX_BODY, false),
                text(node, "bodyEn", MAX_BODY, false), text(node, "bodyPt", MAX_BODY, false), false, 0, null, null);
    }

    static boolean validImage(String image) {
        if (image.startsWith(UPLOAD_PREFIX)) {
            return NewsImage.ID.matcher(image.substring(UPLOAD_PREFIX.length())).matches();
        }
        return image.startsWith("https://") ? image.length() > "https://".length() && !image.contains(" ")
                : SPRITE.matcher(image).matches();
    }

    /** The category in lowercase; {@link #UPDATE} when there is none or it is unknown. */
    static String categoryOrDefault(String category) {
        return category != null && CATEGORIES.contains(category) ? category : UPDATE;
    }

    private static String text(JsonNode node, String field, int max, boolean required) {
        JsonNode v = node.get(field);
        if (v == null || v.isNull() || (v.isTextual() && v.asText().isBlank())) {
            if (required) {
                throw new IllegalArgumentException(field + " is required");
            }
            return null;
        }
        if (!v.isTextual()) {
            throw new IllegalArgumentException(field + " is a text");
        }
        // PostgreSQL refuses the character 0 in a text
        String text = v.asText().replace("\r\n", "\n").replace('\r', '\n').replace("\0", "").strip();
        if (text.length() > max) {
            throw new IllegalArgumentException(field + " is " + max + " characters at most");
        }
        return text;
    }

    private static String textOrNull(JsonNode node, String field) {
        JsonNode v = node.get(field);
        return v == null || !v.isTextual() ? null : v.asText();
    }

    private static Instant instantOrNull(JsonNode node, String field) {
        String text = textOrNull(node, field);
        try {
            return text == null ? null : Instant.parse(text);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static String iso(Instant t) {
        return t == null ? null : t.toString();
    }
}
