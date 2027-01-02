package org.bogomips.treasureInc.engine.character;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import org.bogomips.treasureInc.engine.item.ItemService;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * The characters of the users (those they start with and those they recruited) and what they wear, served from
 * Redis and read from the database on a miss.
 * A change is only written to Redis; {@link #sync} writes it to the database later (see CacheSyncService).
 * Read-modify-write sequences must run inside the user's lock.
 */
@ApplicationScoped
public class CrewStore implements ItemService.Equipped {

    private final Repository repository;
    private final Cache cache;
    private final int count;

    /** @param count how many characters a user starts with: the characters 1 to count of the catalog */
    public CrewStore(Repository repository, Cache cache,
                     @ConfigProperty(name = "engine.characters.count", defaultValue = "3") int count) {
        if (count < 1) {
            throw new IllegalArgumentException("engine.characters.count must be at least 1, got " + count);
        }
        this.repository = repository;
        this.cache = cache;
        this.count = count;
    }

    /** Every user has at least the characters 1 to this count. */
    public int count() {
        return count;
    }

    /** The characters of the user; null when the public key is unknown. */
    public Uni<Crew> get(String publicKey) {
        return cache.get(publicKey).flatMap(cached -> {
            if (cached != null) {
                // written by an engine older than the tokens: what the database knows of them is not lost
                return cached.summons() != null ? Uni.createFrom().item(cached)
                        : repository.loadSummons(publicKey).map(summons -> cached.withSummons(
                                summons == null ? Summons.NONE : summons));
            }
            return repository.load(publicKey, count).flatMap(roster -> {
                if (roster == null) {
                    return Uni.createFrom().nullItem();
                }
                Crew crew = new Crew(roster.equipment(), roster.copies(), roster.xp(), false, roster.summons());
                return cache.put(publicKey, crew).replaceWith(crew);
            });
        });
    }

    /** What the database knows of the tokens and the guarantees of the user. */
    Uni<Summons> savedSummons(String publicKey) {
        return repository.loadSummons(publicKey).map(summons -> summons == null ? Summons.NONE : summons);
    }

    /** Stores changed characters in Redis only, flagged for the next synchronization. */
    public Uni<Void> save(String publicKey, Crew crew) {
        return cache.persist(publicKey, crew.withDirty(true));
    }

    @Override
    public Uni<Set<Integer>> ids(String publicKey) {
        return get(publicKey).map(crew -> crew == null ? Set.<Integer>of() : crew.equippedIds());
    }

    /** Writes the characters to the database if they changed since the last call. */
    public Uni<Void> sync(String publicKey, int userId) {
        return cache.get(publicKey).flatMap(crew -> {
            if (crew == null || !crew.dirty()) {
                return Uni.createFrom().voidItem();
            }
            // the entry may expire again once the database holds it
            return repository.save(userId, new Roster(crew.characters(), crew.copies(), crew.xp(), crew.summons()))
                    .flatMap(v -> cache.put(publicKey, crew.withDirty(false)));
        });
    }

    public Uni<Void> evict(String publicKey) {
        return cache.evict(publicKey);
    }

    // ---- values

    /**
     * The characters of a user as kept in Redis: for each number of a character the user has, the item id by slot
     * number. copies says how many times a character was obtained (1 when absent: a character never drawn again).
     * xp holds the experience points each character earned (0 when absent), see {@link Leveling}.
     * dirty says whether the database is behind. summons holds the tokens and the guarantees: in the same entry as the
     * characters, so that a summon writes them all at once; null in an entry written by an engine that did not know them
     * (see {@link CrewStore#get}).
     */
    public record Crew(
            @JsonProperty("characters") Map<Integer, Map<Integer, Integer>> characters,
            @JsonProperty("copies") Map<Integer, Integer> copies,
            @JsonProperty("xp") Map<Integer, Integer> xp,
            @JsonProperty("dirty") boolean dirty,
            @JsonProperty("summons") Summons summons) {

        /** Characters whose tokens and guarantees are not known: the next {@link CrewStore#get} reads them. */
        public Crew(Map<Integer, Map<Integer, Integer>> characters, Map<Integer, Integer> copies,
                    Map<Integer, Integer> xp, boolean dirty) {
            this(characters, copies, xp, dirty, null);
        }

        public Crew {
            // an entry cached before the recruitment existed has no copies, and none had experience before the levels
            copies = copies == null ? Map.of() : copies;
            xp = xp == null ? Map.of() : xp;
        }

        /** The experience points the character earned; 0 for a character the user does not have. */
        public int xp(int num) {
            return owns(num) ? Math.max(0, xp.getOrDefault(num, 0)) : 0;
        }

        /** A copy where the character has this total of experience points. */
        public Crew withXp(int num, int total) {
            Map<Integer, Integer> points = new TreeMap<>(xp);
            points.put(num, total);
            return new Crew(characters, copies, points, dirty, summons);
        }

        Crew withDirty(boolean dirty) {
            return new Crew(characters, copies, xp, dirty, summons);
        }

        Crew withSummons(Summons summons) {
            return new Crew(characters, copies, xp, dirty, summons);
        }

        /** Whether the user has this character. */
        public boolean owns(int num) {
            return characters.containsKey(num);
        }

        public int copies(int num) {
            return owns(num) ? Math.max(1, copies.getOrDefault(num, 1)) : 0;
        }

        /** A copy where the character was obtained once more: it joins the crew if the user did not have it. */
        public Crew withRecruit(int num) {
            Map<Integer, Map<Integer, Integer>> all = new TreeMap<>(characters);
            Map<Integer, Integer> counts = new TreeMap<>(copies);
            counts.put(num, copies(num) + 1);
            all.putIfAbsent(num, Map.of());
            return new Crew(all, counts, xp, dirty, summons);
        }

        public Set<Integer> equippedIds() {
            return characters.values().stream().flatMap(e -> e.values().stream()).collect(Collectors.toSet());
        }

        /** The number of the character that wears the item; null when none does. */
        public Integer wearer(int itemId) {
            return characters.entrySet().stream().filter(e -> e.getValue().containsValue(itemId))
                    .map(Map.Entry::getKey).findFirst().orElse(null);
        }

        /** The item ids by slot of a character; empty when it wears nothing. */
        public Map<Integer, Integer> equipment(int num) {
            return characters.getOrDefault(num, Map.of());
        }

        /** A copy where the slot of the character holds the item; a null item empties the slot. */
        public Crew with(int num, int slot, Integer itemId) {
            Map<Integer, Integer> equipment = new TreeMap<>(equipment(num));
            if (itemId == null) {
                equipment.remove(slot);
            } else {
                equipment.put(slot, itemId);
            }
            Map<Integer, Map<Integer, Integer>> all = new TreeMap<>(characters);
            all.put(num, equipment);
            return new Crew(all, copies, xp, dirty, summons);
        }

        /** A copy where no character wears the item. */
        public Crew without(int itemId) {
            Map<Integer, Map<Integer, Integer>> all = new TreeMap<>();
            characters.forEach((num, worn) -> {
                Map<Integer, Integer> equipment = new TreeMap<>(worn);
                equipment.values().removeIf(id -> id == itemId);
                all.put(num, equipment);
            });
            return new Crew(all, copies, xp, dirty, summons);
        }
    }

    /**
     * What the summons of a user brought besides the characters: its tokens, the same for every portal, and by code of
     * portal how many draws it made since its last character of the guaranteed rank or better (0 when absent). A portal
     * that closes, or whose guarantee is switched off, keeps its count. discounts holds, by code of portal, the day
     * ("2027-01-15") the user last drew at the daily discount; the days that are over are forgotten.
     * converted says whether the duplicates it had in excess became tokens (see {@link ExtraDuplicates}); null in an entry
     * written by an engine that did not know it: the database then keeps what it has. convertedTokens is what they brought,
     * until the player was told.
     */
    public record Summons(@JsonProperty("tokens") int tokens, @JsonProperty("pity") Map<String, Integer> pity,
                          @JsonProperty("discounts") Map<String, String> discounts,
                          @JsonProperty("converted") Boolean converted,
                          @JsonProperty("convertedTokens") int convertedTokens) {

        public static final Summons NONE = new Summons(0, Map.of());

        /** Summons that used no discount. */
        public Summons(int tokens, Map<String, Integer> pity) {
            this(tokens, pity, Map.of());
        }

        /** Summons of a player whose old duplicates were not converted. */
        public Summons(int tokens, Map<String, Integer> pity, Map<String, String> discounts) {
            this(tokens, pity, discounts, false, 0);
        }

        public Summons {
            pity = pity == null ? Map.of() : pity;
            // an entry written by an engine that did not know the discounts
            discounts = discounts == null ? Map.of() : discounts;
        }

        public int pity(String portal) {
            return Math.max(0, pity.getOrDefault(portal, 0));
        }

        Summons withPity(String portal, int draws) {
            Map<String, Integer> all = new TreeMap<>(pity);
            all.put(portal, draws);
            return new Summons(tokens, all, discounts, converted, convertedTokens);
        }

        /** A copy where the discount of this portal is used for this day. */
        Summons withDiscount(String portal, String day) {
            Map<String, String> all = new TreeMap<>(discounts);
            all.values().removeIf(used -> !used.equals(day));
            all.put(portal, day);
            return new Summons(tokens, pity, all, converted, convertedTokens);
        }

        Summons withTokens(int total) {
            return new Summons(total, pity, discounts, converted, convertedTokens);
        }

        Summons withConversion(Boolean converted, int convertedTokens) {
            return new Summons(tokens, pity, discounts, converted, convertedTokens);
        }

        /** Nothing worth a row in the database. */
        boolean empty() {
            return tokens == 0 && pity.isEmpty() && discounts.isEmpty() && !Boolean.TRUE.equals(converted);
        }
    }

    // ---- ports, implemented by the Panache and Redis adapters

    /**
     * The characters of a user as kept in the database: the item id by slot, the number of copies and the
     * experience points, all by character number. A character without an entry has one copy, and no experience.
     * summons is null when it is not known: the database then keeps what it has.
     */
    public record Roster(Map<Integer, Map<Integer, Integer>> equipment, Map<Integer, Integer> copies,
                         Map<Integer, Integer> xp, Summons summons) {
    }

    public interface Repository {
        /**
         * The characters of the user; those among 1..count the user does not have yet are created.
         * Null when the public key is unknown.
         */
        Uni<Roster> load(String publicKey, int count);

        /** The tokens and the guarantees of the user; null when it never had any. */
        Uni<Summons> loadSummons(String publicKey);

        /** Writes the characters and the summons of the user, creating those the database does not have yet. */
        Uni<Void> save(int userId, Roster roster);
    }

    public interface Cache {
        /** Null when nothing is cached for this public key. */
        Uni<Crew> get(String publicKey);

        /** Stores the characters with an expiry: the database has them too. */
        Uni<Void> put(String publicKey, Crew crew);

        /** Stores the characters without expiry: used while Redis is the only place holding their last state. */
        Uni<Void> persist(String publicKey, Crew crew);

        Uni<Void> evict(String publicKey);
    }
}
