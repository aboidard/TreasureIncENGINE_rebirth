package org.bogomips.treasureInc.engine.character;

import com.fasterxml.jackson.databind.JsonNode;
import org.bogomips.treasureInc.engine.character.CharacterCatalog.Info;
import org.bogomips.treasureInc.engine.character.CharacterCatalog.Rank;
import org.bogomips.treasureInc.engine.user.UserService.Currency;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * A portal the characters are summoned from. Kept in the database (tables game_portals and game_portal_characters),
 * changed from Maestro, mirrored in Redis (see {@link PortalService}).
 * <p>
 * Each character of the portal has its own chance of being drawn, its weight out of {@link #TOTAL_WEIGHT}: a weight
 * is a thousandth of a percent, so that the chances the administration sets (in percent, three decimals at most) are
 * kept exactly. Maestro has them add up to 100 %.
 *
 * @param code       the id of the portal, e.g. "masterpack1", which the client sends to summon
 * @param name       the title shown to the players
 * @param image      the name of a sprite of the client (Resources/Portals/&lt;image&gt;) or the URL of a picture,
 *                   shown instead of the animated rings; null: the rings
 * @param cost       the price of one draw, in currency
 * @param currency   what the draws are paid with: gems or the gold of the game
 * @param enabled    the players only see and summon in the enabled portals
 * @param sortOrder  the portals are listed by increasing sortOrder
 * @param characters the characters the portal may give, by number
 * @param updatedAt  the last change; null when never changed
 * @param nameEn     the English title; null when none
 * @param namePt     the Portuguese (Brazil) title; null when none
 */
public record Portal(String code, String name, String image, int cost, Currency currency, boolean enabled,
                     int sortOrder, List<Entry> characters, Instant updatedAt, String nameEn, String namePt) {

    /** A portal with its French title only. */
    public Portal(String code, String name, String image, int cost, Currency currency, boolean enabled,
                  int sortOrder, List<Entry> characters, Instant updatedAt) {
        this(code, name, image, cost, currency, enabled, sortOrder, characters, updatedAt, null, null);
    }

    /** 100 %, in thousandths of a percent. */
    public static final int TOTAL_WEIGHT = 100_000;
    public static final Pattern CODE = Pattern.compile("[a-z0-9_-]{1,40}");
    public static final int MAX_NAME = 100;
    public static final int MAX_IMAGE = 500;
    public static final int MAX_COST = 10_000_000;

    /**
     * A character of the portal and its chance of being drawn, in thousandths of a percent.
     *
     * @param featured the portal is about this character: the client announces it with a special animation when it is
     *                 drawn. It changes nothing to its chance.
     */
    public record Entry(int num, int weight, boolean featured) {

        /** A character the portal does not feature. */
        public Entry(int num, int weight) {
            this(num, weight, false);
        }

        public Info info() {
            return CharacterCatalog.get(num);
        }

        /** Its chance in percent. */
        public double percent() {
            return weight / 1000.0;
        }
    }

    public Portal {
        characters = characters.stream().sorted(Comparator.comparingInt(Entry::num)).toList();
    }

    /** Whether the players see it and may summon there. */
    public boolean open() {
        return enabled && totalWeight() > 0;
    }

    /** The sum of the weights; {@link #TOTAL_WEIGHT} for a portal checked by {@link #parse}. */
    public int totalWeight() {
        return characters.stream().mapToInt(Entry::weight).sum();
    }

    /**
     * The character of a roll in [0, {@link #totalWeight()}): the characters share the rolls by their weight, in the
     * order of their number.
     */
    public Info draw(int roll) {
        int limit = 0;
        for (Entry entry : characters) {
            limit += entry.weight();
            if (roll < limit) {
                return entry.info();
            }
        }
        throw new IllegalArgumentException("roll " + roll + " is not below " + totalWeight());
    }

    public Portal withUpdatedAt(Instant at) {
        return new Portal(code, name, image, cost, currency, enabled, sortOrder, characters, at, nameEn, namePt);
    }

    /** The same portal at another price: the summon of the tutorial. */
    public Portal withPrice(int cost, Currency currency) {
        return new Portal(code, name, image, cost, currency, enabled, sortOrder, characters, updatedAt, nameEn, namePt);
    }

    /** The chance of each rank, from the strongest to the weakest; only the ranks the portal has. */
    public List<Map<String, Object>> rates() {
        int total = totalWeight();
        List<Map<String, Object>> rates = new ArrayList<>();
        for (int i = Rank.values().length - 1; i >= 0; i--) {
            Rank rank = Rank.values()[i];
            int weight = characters.stream().filter(e -> e.info().rank() == rank).mapToInt(Entry::weight).sum();
            if (weight > 0) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("rank", rank.name());
                m.put("percent", total == 0 ? 0.0 : weight * 100.0 / total);
                rates.add(m);
            }
        }
        return rates;
    }

    /** Everything about the portal: the JSON mirrored in Redis and what Maestro reads. */
    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("code", code);
        m.put("name", name);
        m.put("nameEn", nameEn);
        m.put("namePt", namePt);
        m.put("image", image);
        m.put("cost", cost);
        m.put("currency", currencyName(currency));
        m.put("enabled", enabled);
        m.put("sortOrder", sortOrder);
        m.put("characters", characters.stream().map(e -> {
            Map<String, Object> c = new LinkedHashMap<>();
            c.put("num", e.num());
            c.put("rate", e.percent());
            // only when it is: a configuration exported before this setting existed still compares as the same
            if (e.featured()) {
                c.put("featured", true);
            }
            return c;
        }).toList());
        m.put("rates", rates());
        m.put("updatedAt", updatedAt == null ? null : updatedAt.toString());
        return m;
    }

    /**
     * What a player sees: {id, name, image, cost, currency, multi, rates: [{rank, percent}], characters: [{num, name,
     * rank, stats, skills, rate, featured}]}, the rate of a character in percent.
     */
    public Map<String, Object> toPlayerMap(int multi) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", code);
        m.put("name", name);
        m.put("nameEn", nameEn);
        m.put("namePt", namePt);
        m.put("image", image);
        m.put("cost", cost);
        m.put("currency", currencyName(currency));
        m.put("multi", multi);
        m.put("rates", rates());
        m.put("characters", characters.stream().map(e -> {
            Map<String, Object> c = new LinkedHashMap<>(e.info().toMap());
            c.put("rate", e.percent());
            c.put("featured", e.featured());
            return c;
        }).toList());
        return m;
    }

    /** "gems" or "money", as the players and Maestro name them. */
    public static String currencyName(Currency currency) {
        return currency.name().toLowerCase(Locale.ROOT);
    }

    /** Null when it is not "gems" nor "money". */
    public static Currency currencyOf(String name) {
        if (name == null) {
            return null;
        }
        return switch (name.strip().toLowerCase(Locale.ROOT)) {
            case "gems" -> Currency.GEMS;
            case "money" -> Currency.MONEY;
            default -> null;
        };
    }

    /** Reads {@link #toMap}; null when it is not a portal. The characters unknown to the catalog are left out. */
    public static Portal fromJson(JsonNode node) {
        String code = textOrNull(node, "code");
        if (code == null) {
            return null;
        }
        List<Entry> entries = new ArrayList<>();
        node.path("characters").forEach(c -> {
            int num = c.path("num").asInt(0);
            int weight = (int) Math.round(c.path("rate").asDouble(0) * 1000);
            if (CharacterCatalog.exists(num) && weight > 0) {
                entries.add(new Entry(num, weight, c.path("featured").asBoolean(false)));
            }
        });
        Currency currency = currencyOf(textOrNull(node, "currency"));
        Instant updatedAt = null;
        try {
            String at = textOrNull(node, "updatedAt");
            updatedAt = at == null ? null : Instant.parse(at);
        } catch (DateTimeParseException e) {
            // left null
        }
        return new Portal(code, textOrNull(node, "name"), textOrNull(node, "image"), node.path("cost").asInt(0),
                currency == null ? Currency.GEMS : currency, node.path("enabled").asBoolean(false),
                node.path("sortOrder").asInt(0), entries, updatedAt,
                textOrNull(node, "nameEn"), textOrNull(node, "namePt"));
    }

    /**
     * Reads a portal sent by Maestro: {code, name, image, cost, currency ("gems" by default, or "money"), enabled
     * (true by default), sortOrder, characters: [{num, rate, featured (false by default)}]}, rate the chance of the
     * character in percent, three decimals at most; the rates add up to 100.
     *
     * @throws IllegalArgumentException with what is wrong
     */
    public static Portal parse(JsonNode node) {
        if (node == null || !node.isObject()) {
            throw new IllegalArgumentException("a portal is required");
        }
        String code = text(node, "code", 40, true);
        if (!CODE.matcher(code).matches()) {
            throw new IllegalArgumentException("code is 1 to 40 lowercase letters, digits, - or _");
        }
        String name = text(node, "name", MAX_NAME, true);
        String image = text(node, "image", MAX_IMAGE, false);
        String nameEn = text(node, "nameEn", MAX_NAME, false);
        String namePt = text(node, "namePt", MAX_NAME, false);
        JsonNode cost = node.get("cost");
        if (cost == null || !cost.isIntegralNumber() || !cost.canConvertToInt() || cost.asInt() < 0
                || cost.asInt() > MAX_COST) {
            throw new IllegalArgumentException("cost is a whole number from 0 to " + MAX_COST);
        }
        String currencyName = text(node, "currency", 10, false);
        Currency currency = currencyName == null ? Currency.GEMS : currencyOf(currencyName);
        if (currency == null) {
            throw new IllegalArgumentException("currency is gems or money");
        }
        JsonNode enabled = node.get("enabled");
        if (enabled != null && !enabled.isNull() && !enabled.isBoolean()) {
            throw new IllegalArgumentException("enabled is true or false");
        }
        JsonNode sortOrder = node.get("sortOrder");
        if (sortOrder != null && !sortOrder.isNull() && (!sortOrder.isIntegralNumber() || !sortOrder.canConvertToInt())) {
            throw new IllegalArgumentException("sortOrder is a whole number");
        }
        return new Portal(code, name, image, cost.asInt(), currency,
                enabled == null || enabled.isNull() || enabled.asBoolean(),
                sortOrder == null || sortOrder.isNull() ? 0 : sortOrder.asInt(), entries(node.get("characters")), null,
                nameEn, namePt);
    }

    private static List<Entry> entries(JsonNode characters) {
        if (characters == null || !characters.isArray() || characters.isEmpty()) {
            throw new IllegalArgumentException("characters is a list of {num, rate}, one character at least");
        }
        List<Entry> entries = new ArrayList<>();
        Set<Integer> seen = new HashSet<>();
        for (JsonNode c : characters) {
            JsonNode num = c.get("num");
            if (num == null || !num.isIntegralNumber() || !CharacterCatalog.exists(num.asInt())) {
                throw new IllegalArgumentException("character " + (num == null ? "without num" : num.asText())
                        + " does not exist");
            }
            if (!seen.add(num.asInt())) {
                throw new IllegalArgumentException("character " + num.asInt() + " is in the portal twice");
            }
            JsonNode rate = c.get("rate");
            String who = CharacterCatalog.get(num.asInt()).name();
            if (rate == null || !rate.isNumber() || rate.asDouble() <= 0 || rate.asDouble() > 100) {
                throw new IllegalArgumentException("the rate of " + who + " is a percent above 0, 100 at most");
            }
            double thousandths = rate.asDouble() * 1000;
            if (Math.abs(thousandths - Math.round(thousandths)) > 1e-6) {
                throw new IllegalArgumentException("the rate of " + who + " has three decimals at most");
            }
            JsonNode featured = c.get("featured");
            if (featured != null && !featured.isNull() && !featured.isBoolean()) {
                throw new IllegalArgumentException("featured is true or false for " + who);
            }
            entries.add(new Entry(num.asInt(), (int) Math.round(thousandths), featured != null && featured.asBoolean()));
        }
        int total = entries.stream().mapToInt(Entry::weight).sum();
        if (total != TOTAL_WEIGHT) {
            throw new IllegalArgumentException("the rates add up to " + total / 1000.0 + " %, not 100 %");
        }
        return entries;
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
        String text = v.asText().strip();
        if (text.length() > max) {
            throw new IllegalArgumentException(field + " is " + max + " characters at most");
        }
        return text;
    }

    private static String textOrNull(JsonNode node, String field) {
        JsonNode v = node.get(field);
        return v == null || !v.isTextual() ? null : v.asText();
    }
}
