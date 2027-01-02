package org.bogomips.treasureInc.engine.character;

import com.fasterxml.jackson.databind.JsonNode;
import org.bogomips.treasureInc.engine.character.CharacterCatalog.Info;
import org.bogomips.treasureInc.engine.character.CharacterCatalog.Rank;
import org.bogomips.treasureInc.engine.user.UserService.Currency;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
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
 * @param pity       the guarantee of the portal; null when none
 * @param tokens     what each draw brings, to be exchanged for a character (see {@link SummonService}); 0: nothing
 * @param dailyDiscount whether each player gets one single draw a day at {@link #DISCOUNT_PERCENT} of the price; only
 *                      for a portal paid in gems (see {@link #discountCost})
 */
public record Portal(String code, String name, String image, int cost, Currency currency, boolean enabled,
                     int sortOrder, List<Entry> characters, Instant updatedAt, String nameEn, String namePt,
                     Pity pity, int tokens, boolean dailyDiscount) {

    /** A portal with its French title only, neither guarantee, tokens nor discount. */
    public Portal(String code, String name, String image, int cost, Currency currency, boolean enabled,
                  int sortOrder, List<Entry> characters, Instant updatedAt) {
        this(code, name, image, cost, currency, enabled, sortOrder, characters, updatedAt, null, null, null, 0, false);
    }

    /** 100 %, in thousandths of a percent. */
    public static final int TOTAL_WEIGHT = 100_000;
    public static final Pattern CODE = Pattern.compile("[a-z0-9_-]{1,40}");
    public static final int MAX_NAME = 100;
    public static final int MAX_IMAGE = 500;
    public static final int MAX_COST = 10_000_000;
    public static final int MAX_PITY_DRAWS = 10_000;
    public static final int MAX_TOKENS = 10_000;
    /** What the draw of the daily discount costs, in percent of the price of a draw. */
    public static final int DISCOUNT_PERCENT = 10;

    /**
     * The guarantee ("pity") of a portal: a player who drew no character of this rank or better for draws - 1 draws gets
     * one at the next draw.
     */
    public record Pity(Rank rank, int draws) {

        /** Null unless both are set. */
        static Pity of(Rank rank, Integer draws) {
            return rank == null || draws == null || draws < 1 ? null : new Pity(rank, draws);
        }

        /** Whether the character is one of those guaranteed: of this rank or better. */
        public boolean covers(Info character) {
            return character.rank().compareTo(rank) >= 0;
        }

        /** What a player sees: {rank, draws}. */
        Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("rank", rank.name());
            m.put("draws", draws);
            return m;
        }
    }

    /**
     * A character of the portal and its chance of being drawn, in thousandths of a percent.
     *
     * @param featured the portal is about this character: the client announces it with a special animation when it is
     *                 drawn. It changes nothing to its chance.
     * @param exchangeFrom when the character may be bought with tokens thanks to this portal; null: as soon as the
     *                     portal is open. It changes nothing to the draws.
     */
    public record Entry(int num, int weight, boolean featured, Instant exchangeFrom) {

        /** A character the portal does not feature. */
        public Entry(int num, int weight) {
            this(num, weight, false);
        }

        public Entry(int num, int weight, boolean featured) {
            this(num, weight, featured, null);
        }

        public boolean exchangeable(Instant now) {
            return exchangeFrom == null || !exchangeFrom.isAfter(now);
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
        return draw(characters, roll);
    }

    /** The characters the guarantee may give, with their own weights; none without a guarantee. */
    private List<Entry> guaranteed() {
        return pity == null ? List.of() : characters.stream().filter(e -> pity.covers(e.info())).toList();
    }

    /** The sum of the weights of the characters the guarantee may give; 0 without any. */
    public int guaranteedWeight() {
        return guaranteed().stream().mapToInt(Entry::weight).sum();
    }

    /**
     * The same as {@link #draw}, among the characters the guarantee may give only: a roll in
     * [0, {@link #guaranteedWeight()}), so that they keep their chances relative to each other.
     */
    public Info drawGuaranteed(int roll) {
        return draw(guaranteed(), roll);
    }

    private static Info draw(List<Entry> characters, int roll) {
        int limit = 0;
        for (Entry entry : characters) {
            limit += entry.weight();
            if (roll < limit) {
                return entry.info();
            }
        }
        throw new IllegalArgumentException("roll " + roll + " is not below " + limit);
    }

    public Portal withUpdatedAt(Instant at) {
        return new Portal(code, name, image, cost, currency, enabled, sortOrder, characters, at, nameEn, namePt,
                pity, tokens, dailyDiscount);
    }

    /** The same portal at another price: the summon of the tutorial. */
    public Portal withPrice(int cost, Currency currency) {
        return new Portal(code, name, image, cost, currency, enabled, sortOrder, characters, updatedAt, nameEn, namePt,
                pity, tokens, dailyDiscount);
    }

    /** The price in gems of the draw of the daily discount, rounded up; null when the portal has none. */
    public Integer discountCost() {
        if (!dailyDiscount || currency != Currency.GEMS) {
            return null;
        }
        int price = (int) ((cost * (long) DISCOUNT_PERCENT + 99) / 100);
        return price < cost ? price : null;
    }

    /** Whether the player may still draw at {@link #discountCost} this day ("2027-01-15"). */
    boolean discountAvailable(CrewStore.Summons summons, String day) {
        return discountCost() != null && !day.equals(summons.discounts().get(code));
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
        // told even when there is none: a field left out of a portal sent back is a field to keep as it is
        m.put("pityRank", pity == null ? null : pity.rank().name());
        m.put("pityDraws", pity == null ? null : pity.draws());
        m.put("tokens", tokens);
        m.put("dailyDiscount", dailyDiscount);
        m.put("characters", characters.stream().map(e -> {
            Map<String, Object> c = new LinkedHashMap<>();
            c.put("num", e.num());
            c.put("rate", e.percent());
            // only when it is: a configuration exported before this setting existed still compares as the same
            if (e.featured()) {
                c.put("featured", true);
            }
            c.put("exchangeFrom", e.exchangeFrom() == null ? null : e.exchangeFrom().toString());
            return c;
        }).toList());
        m.put("rates", rates());
        m.put("updatedAt", updatedAt == null ? null : updatedAt.toString());
        return m;
    }

    /**
     * What a player sees: {id, name, image, cost, currency, multi, rates: [{rank, percent}], characters: [{num, name,
     * rank, stats, skills, rate, featured}], pity: {rank, draws} or null, tokens, discountCost: the price of the draw
     * of the daily discount or null}, the rate of a character in percent.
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
        m.put("pity", pity == null ? null : pity.toMap());
        m.put("tokens", tokens);
        m.put("discountCost", discountCost());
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
                entries.add(new Entry(num, weight, c.path("featured").asBoolean(false),
                        instantOrNull(c, "exchangeFrom")));
            }
        });
        Currency currency = currencyOf(textOrNull(node, "currency"));
        return new Portal(code, textOrNull(node, "name"), textOrNull(node, "image"), node.path("cost").asInt(0),
                currency == null ? Currency.GEMS : currency, node.path("enabled").asBoolean(false),
                node.path("sortOrder").asInt(0), entries, instantOrNull(node, "updatedAt"),
                textOrNull(node, "nameEn"), textOrNull(node, "namePt"),
                Pity.of(Rank.of(textOrNull(node, "pityRank")),
                        node.path("pityDraws").isInt() ? node.path("pityDraws").asInt() : null),
                Math.max(0, node.path("tokens").asInt(0)), node.path("dailyDiscount").asBoolean(false));
    }

    /**
     * Reads a portal sent by Maestro: {code, name, image, cost, currency ("gems" by default, or "money"), enabled
     * (true by default), sortOrder, characters: [{num, rate, featured (false by default)}]}, rate the chance of the
     * character in percent, three decimals at most; the rates add up to 100.
     * <p>
     * pityRank and pityDraws (both null: no guarantee), tokens (0 or null: none), dailyDiscount (null: false; only in gems)
     * and the exchangeFrom of a character (ISO-8601, null: no date) keep their value in {@code current} when they are left out: a configuration exported
     * before they existed switches no guarantee off and erases no date.
     *
     * @param current the portal of this code as it is now; null when it is a new one
     * @throws IllegalArgumentException with what is wrong
     */
    public static Portal parse(JsonNode node, Portal current) {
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
        List<Entry> entries = entries(node.get("characters"), current);
        return new Portal(code, name, image, cost.asInt(), currency,
                enabled == null || enabled.isNull() || enabled.asBoolean(),
                sortOrder == null || sortOrder.isNull() ? 0 : sortOrder.asInt(), entries, null,
                nameEn, namePt, pity(node, current, entries),
                node.has("tokens") ? whole(node, "tokens", 0, MAX_TOKENS, 0) : current == null ? 0 : current.tokens(),
                dailyDiscount(node, current, currency));
    }

    /** The discount sent, or the one the portal has when it is left out; a portal that is now paid in gold loses it. */
    private static boolean dailyDiscount(JsonNode node, Portal current, Currency currency) {
        if (!node.has("dailyDiscount")) {
            return current != null && current.dailyDiscount() && currency == Currency.GEMS;
        }
        JsonNode v = node.get("dailyDiscount");
        if (!v.isNull() && !v.isBoolean()) {
            throw new IllegalArgumentException("dailyDiscount is true or false");
        }
        if (v.asBoolean(false) && currency != Currency.GEMS) {
            throw new IllegalArgumentException("dailyDiscount is for the portals paid in gems");
        }
        return v.asBoolean(false);
    }

    /** The guarantee sent, or the one the portal has for what is left out; refused when the portal cannot give it. */
    private static Pity pity(JsonNode node, Portal current, List<Entry> entries) {
        Pity kept = current == null ? null : current.pity();
        Rank rank = kept == null ? null : kept.rank();
        if (node.has("pityRank")) {
            String name = text(node, "pityRank", 3, false);
            rank = Rank.of(name);
            if (name != null && rank == null) {
                throw new IllegalArgumentException("pityRank is one of " + Arrays.toString(Rank.values()));
            }
        }
        Integer draws = node.has("pityDraws") ? whole(node, "pityDraws", 1, MAX_PITY_DRAWS, null)
                : kept == null ? null : Integer.valueOf(kept.draws());
        if ((rank == null) != (draws == null)) {
            throw new IllegalArgumentException("a guarantee takes both pityRank and pityDraws");
        }
        Pity pity = Pity.of(rank, draws);
        if (pity != null && entries.stream().noneMatch(e -> pity.covers(e.info()))) {
            throw new IllegalArgumentException("the portal guarantees a character of rank " + rank
                    + " or better but has none");
        }
        return pity;
    }

    /** A whole number; {@code none} when it is null. */
    private static Integer whole(JsonNode node, String field, int min, int max, Integer none) {
        JsonNode v = node.get(field);
        if (v.isNull()) {
            return none;
        }
        if (!v.isIntegralNumber() || !v.canConvertToInt() || v.asInt() < min || v.asInt() > max) {
            throw new IllegalArgumentException(field + " is a whole number from " + min + " to " + max);
        }
        return v.asInt();
    }

    private static List<Entry> entries(JsonNode characters, Portal current) {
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
            entries.add(new Entry(num.asInt(), (int) Math.round(thousandths), featured != null && featured.asBoolean(),
                    exchangeFrom(c, num.asInt(), who, current)));
        }
        int total = entries.stream().mapToInt(Entry::weight).sum();
        if (total != TOTAL_WEIGHT) {
            throw new IllegalArgumentException("the rates add up to " + total / 1000.0 + " %, not 100 %");
        }
        return entries;
    }

    /** The date sent, or when it is left out the one the character has in the portal now. */
    private static Instant exchangeFrom(JsonNode c, int num, String who, Portal current) {
        if (!c.has("exchangeFrom")) {
            return current == null ? null : current.characters().stream().filter(e -> e.num() == num)
                    .map(Entry::exchangeFrom).filter(Objects::nonNull).findFirst().orElse(null);
        }
        if (c.get("exchangeFrom").isNull()) {
            return null;
        }
        Instant at = instantOrNull(c, "exchangeFrom");
        if (at == null) {
            throw new IllegalArgumentException("exchangeFrom is a time like 2027-01-31T00:00:00Z for " + who);
        }
        return at;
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

    private static Instant instantOrNull(JsonNode node, String field) {
        try {
            String at = textOrNull(node, field);
            return at == null ? null : Instant.parse(at);
        } catch (DateTimeParseException e) {
            return null;
        }
    }
}
