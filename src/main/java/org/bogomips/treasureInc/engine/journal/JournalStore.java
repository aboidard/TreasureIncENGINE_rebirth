package org.bogomips.treasureInc.engine.journal;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.quarkus.arc.All;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.bogomips.treasureInc.engine.journal.JournalCatalog.Journal;
import org.bogomips.treasureInc.engine.quest.QuestCatalog.Metric;
import org.bogomips.treasureInc.engine.user.UserService;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.UnaryOperator;

/**
 * Where each player is in each journal, served from Redis and read from the database on a miss. A change is only
 * written to Redis; {@link #sync} writes it to the database later (see CacheSyncService). Everything runs inside the
 * user's lock.
 */
@ApplicationScoped
public class JournalStore {

    private final Repository repository;
    private final Cache cache;
    private final UserService users;
    private final List<JournalStart> starts;
    private final List<Journal> journals;

    @Inject
    public JournalStore(Repository repository, Cache cache, UserService users, @All List<JournalStart> starts) {
        this(repository, cache, users, starts, JournalCatalog.all());
    }

    JournalStore(Repository repository, Cache cache, UserService users, List<JournalStart> starts,
                 List<Journal> journals) {
        this.repository = repository;
        this.cache = cache;
        this.users = users;
        this.starts = starts;
        this.journals = journals;
    }

    /** The journals of the game. */
    List<Journal> journals() {
        return journals;
    }

    /** The state of every journal of the player, by id; a journal it does not have yet is opened now. */
    public Uni<Map<String, JournalState>> getLocked(String publicKey, int userId) {
        return cache.get(publicKey).flatMap(cached -> cached != null ? Uni.createFrom().item(cached)
                        : repository.load(userId).map(states -> new Entry(states, false))
                        .flatMap(entry -> cache.put(publicKey, entry).replaceWith(entry)))
                .flatMap(entry -> open(publicKey, userId, entry.states()));
    }

    /** Opens the journals the player does not have, each with what it already did. */
    private Uni<Map<String, JournalState>> open(String publicKey, int userId, Map<String, JournalState> states) {
        List<Journal> missing = journals.stream().filter(j -> !states.containsKey(j.id())).toList();
        if (missing.isEmpty()) {
            return Uni.createFrom().item(states);
        }
        Uni<Map<String, JournalState>> all = Uni.createFrom().item(new TreeMap<>(states));
        for (Journal journal : missing) {
            all = all.flatMap(opened -> start(journal, userId).map(state -> {
                opened.put(journal.id(), state);
                return opened;
            }));
        }
        return all.flatMap(opened -> saveLocked(publicKey, opened).replaceWith(opened));
    }

    private Uni<JournalState> start(Journal journal, int userId) {
        Uni<JournalState> state = Uni.createFrom().item(JournalState.EMPTY);
        for (JournalStart start : starts) {
            if (start.journal().equals(journal.id())) {
                state = state.flatMap(before -> start.done(userId).map(done -> before.plus(journal, done)));
            }
        }
        return state;
    }

    /** Moves forward every step of every journal that counts these metrics; emits the states afterwards. */
    Uni<Map<String, JournalState>> addLocked(String publicKey, int userId, Map<Metric, Integer> amounts) {
        return getLocked(publicKey, userId).flatMap(before -> {
            Map<String, JournalState> after = new TreeMap<>(before);
            journals.forEach(journal -> after.computeIfPresent(journal.id(),
                    (id, state) -> state.plus(journal, amounts)));
            return after.equals(before) ? Uni.createFrom().item(before)
                    : saveLocked(publicKey, after).replaceWith(after);
        });
    }

    /** Changes the state of a journal; emits the states afterwards. */
    Uni<Map<String, JournalState>> updateLocked(String publicKey, int userId, String journal,
                                                UnaryOperator<JournalState> change) {
        return getLocked(publicKey, userId).flatMap(before -> {
            Map<String, JournalState> after = new TreeMap<>(before);
            after.computeIfPresent(journal, (id, state) -> change.apply(state));
            return after.equals(before) ? Uni.createFrom().item(before)
                    : saveLocked(publicKey, after).replaceWith(after);
        });
    }

    private Uni<Void> saveLocked(String publicKey, Map<String, JournalState> states) {
        return cache.persist(publicKey, new Entry(states, true)).flatMap(v -> users.markDirty(publicKey));
    }

    /** Writes the journals to the database if they changed since the last call. */
    public Uni<Void> sync(String publicKey, int userId) {
        return cache.get(publicKey).flatMap(entry -> {
            if (entry == null || !entry.dirty()) {
                return Uni.createFrom().voidItem();
            }
            // the entry may expire again once the database holds it
            return repository.save(userId, entry.states())
                    .flatMap(v -> cache.put(publicKey, new Entry(entry.states(), false)));
        });
    }

    public Uni<Void> evict(String publicKey) {
        return cache.evict(publicKey);
    }

    /** The journals of a player as kept in Redis, by id; dirty says whether the database is behind. */
    public record Entry(@JsonProperty("states") Map<String, JournalState> states, @JsonProperty("dirty") boolean dirty) {

        public Entry {
            states = states == null ? Map.of() : Map.copyOf(states);
        }
    }

    // ---- ports, implemented by the Panache and Redis adapters

    public interface Repository {
        /** The states of the player by journal; empty when it has none. */
        Uni<Map<String, JournalState>> load(int userId);

        /** Writes the states of the player, creating the rows the database does not have yet. */
        Uni<Void> save(int userId, Map<String, JournalState> states);
    }

    public interface Cache {
        /** Null when nothing is cached for this public key. */
        Uni<Entry> get(String publicKey);

        /** Stores the journals with an expiry: the database has them too. */
        Uni<Void> put(String publicKey, Entry entry);

        /** Stores the journals without expiry: used while Redis is the only place holding their last state. */
        Uni<Void> persist(String publicKey, Entry entry);

        Uni<Void> evict(String publicKey);
    }
}
