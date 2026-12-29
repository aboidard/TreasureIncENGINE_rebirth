package org.bogomips.treasureInc.engine.user;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.smallrye.mutiny.Multi;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.Supplier;

/** Use cases around users: create, log in, authenticate and keep the Redis "logged users" cache coherent. */
@ApplicationScoped
public class UserService {

    static final int PUBLIC_KEY_LENGTH = 11;
    static final int PRIVATE_KEY_LENGTH = 30;
    private static final int MAX_KEY_ATTEMPTS = 5;
    private static final String DIGITS = "0123456789";
    private static final String ALPHANUMERIC = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
    // SecureRandom instead of Math.random(): these keys are credentials.
    private static final SecureRandom RANDOM = new SecureRandom();

    private final Repository repository;
    private final Cache cache;
    private final Lock lock;
    private final int defaultMoney;

    public UserService(Repository repository, Cache cache, Lock lock,
                       @ConfigProperty(name = "engine.users.default-money", defaultValue = "10000") int defaultMoney) {
        this.repository = repository;
        this.cache = cache;
        this.lock = lock;
        this.defaultMoney = defaultMoney;
    }

    /** Persists a new user and logs it in the cache. Fails with {@link KeyGenerationException} if no free key is found. */
    public Uni<CreatedUser> create() {
        return createWithFreeKey(MAX_KEY_ATTEMPTS).flatMap(created ->
                cache.put(created.user().publicKey(), freshSession(created.user(), created.privateKey()))
                        .replaceWith(created));
    }

    /** Logs the user in (cache first, database otherwise); emits null when the credentials are wrong. */
    public Uni<UserInfo> login(String publicKey, String privateKey) {
        return lock.withLock(publicKey, () -> openSession(publicKey, privateKey, repository::login));
    }

    /**
     * Checks the credentials without logging in or writing anything (so it is safe outside the lock);
     * emits null when they are wrong.
     */
    public Uni<UserInfo> authenticate(String publicKey, String privateKey) {
        return cache.get(publicKey).flatMap(cached -> {
            if (cached == null) {
                return repository.authenticate(publicKey, privateKey);
            }
            return Uni.createFrom().item(cached.keyMatches(privateKey) ? cached.user() : null);
        });
    }

    /** Like {@link #authenticate} but guarantees a cached session afterwards. Call it inside the user's {@link Lock}. */
    public Uni<UserInfo> openSession(String publicKey, String privateKey) {
        return openSession(publicKey, privateKey, repository::authenticate);
    }

    /** The user of the cached session; null when there is none. Call it inside the user's {@link Lock}. */
    public Uni<UserInfo> sessionLocked(String publicKey) {
        return cache.get(publicKey).map(cached -> cached == null ? null : cached.user());
    }

    /** Flags the session as holding changes (e.g. Redis-only items) that the next synchronization must write. */
    public Uni<Void> markDirty(String publicKey) {
        return cache.get(publicKey).flatMap(cached -> cached == null || cached.dirty()
                ? Uni.createFrom().voidItem()
                : cache.put(publicKey, cached.markDirty()));
    }

    /**
     * Adds money to the cached session; emits the updated user, or null when the user is not logged in.
     * {@code pendingSync} is true when the database does not have this amount yet.
     */
    public Uni<UserInfo> credit(String publicKey, int amount, boolean pendingSync) {
        return credit(publicKey, amount, 0, pendingSync);
    }

    /**
     * Adds money and gems to the cached session; emits the updated user, or null when the user is not logged in.
     * {@code pendingSync} is true when the database does not have these amounts yet.
     */
    public Uni<UserInfo> credit(String publicKey, int money, int gems, boolean pendingSync) {
        return cache.get(publicKey).flatMap(cached -> {
            if (cached == null) {
                return Uni.createFrom().nullItem();
            }
            UserInfo u = cached.user();
            UserInfo updated = u.withBalance(Math.addExact(u.money(), money), Math.addExact(u.gems(), gems));
            return cache.put(publicKey, cached.withUser(updated, pendingSync)).replaceWith(updated);
        });
    }

    /**
     * Takes {@code amount} from the user's balance. Only the cached session is debited: the next synchronization
     * writes the balance to the database. Nothing is taken when the balance is too low.
     * Call it inside the user's {@link Lock}.
     */
    public Uni<SpendResult> spendLocked(String publicKey, String privateKey, int amount) {
        return spendLocked(publicKey, privateKey, Currency.MONEY, amount);
    }

    /**
     * Like {@link #spendLocked(String, String, int)}, in any currency: the {@link SpendResult} then holds the
     * balance of this currency. Call it inside the user's {@link Lock}.
     */
    public Uni<SpendResult> spendLocked(String publicKey, String privateKey, Currency currency, int amount) {
        return openSession(publicKey, privateKey).flatMap(user -> {
            if (user == null) {
                return Uni.createFrom().item(new SpendResult(SpendResult.Status.UNAUTHORIZED, 0));
            }
            int balance = currency.of(user);
            if (balance < amount) {
                return Uni.createFrom().item(new SpendResult(SpendResult.Status.NOT_ENOUGH_MONEY, balance));
            }
            Uni<UserInfo> debit = currency == Currency.GEMS
                    ? credit(publicKey, 0, -amount, true)
                    : credit(publicKey, -amount, 0, true);
            return debit.map(updated -> new SpendResult(SpendResult.Status.OK, currency.of(updated)));
        });
    }

    /**
     * Refreshes the cached session if the key matches; on a cache miss, asks {@code fromDatabase} (login or plain
     * authentication) and caches the user it returns. Emits null when the credentials are wrong.
     */
    private Uni<UserInfo> openSession(String publicKey, String privateKey,
                                      BiFunction<String, String, Uni<UserInfo>> fromDatabase) {
        return cache.get(publicKey).flatMap(cached -> {
            if (cached != null) {
                return cached.keyMatches(privateKey)
                        ? cache.put(publicKey, cached.touched(privateKey)).replaceWith(cached.user())
                        : Uni.createFrom().nullItem();
            }
            return fromDatabase.apply(publicKey, privateKey).flatMap(user -> user == null
                    ? Uni.createFrom().nullItem()
                    : cache.put(publicKey, freshSession(user, privateKey)).replaceWith(user));
        });
    }

    private Uni<CreatedUser> createWithFreeKey(int attemptsLeft) {
        if (attemptsLeft == 0) {
            return Uni.createFrom().failure(new KeyGenerationException());
        }
        String publicKey = randomKey(DIGITS, PUBLIC_KEY_LENGTH);
        String privateKey = randomKey(ALPHANUMERIC, PRIVATE_KEY_LENGTH);
        return repository.exists(publicKey).flatMap(taken -> taken
                ? createWithFreeKey(attemptsLeft - 1)
                : repository.create(publicKey, privateKey, defaultMoney).map(u -> new CreatedUser(u, privateKey)));
    }

    private static CachedSession freshSession(UserInfo user, String privateKey) {
        return new CachedSession(user, Instant.now().toString(), CachedSession.hashKey(privateKey));
    }

    private static String randomKey(String characters, int length) {
        StringBuilder sb = new StringBuilder(length);
        RANDOM.ints(length, 0, characters.length()).forEach(i -> sb.append(characters.charAt(i)));
        return sb.toString();
    }

    // ---- values

    /** A freshly created user together with its private key, which is only ever available at creation. */
    public record CreatedUser(UserInfo user, String privateKey) {
    }

    /** What the user pays with. */
    public enum Currency {
        /** The gold of the game. */
        MONEY,
        /** The premium currency. */
        GEMS;

        public int of(UserInfo user) {
            return this == GEMS ? user.gems() : user.money();
        }
    }

    /**
     * Outcome of {@link #spendLocked}; money is the balance afterwards of the currency spent (unchanged unless OK).
     * NOT_ENOUGH_MONEY means that the balance of this currency is too low.
     */
    public record SpendResult(Status status, int money) {

        public enum Status { OK, UNAUTHORIZED, NOT_ENOUGH_MONEY }
    }

    /**
     * A logged-in user as kept in Redis.
     * keyHash lets us check the private key on a cache hit without storing it: salted, like the database
     * ({@link PrivateKeyHash}), with its own salt; an older session may still hold the unsalted SHA-256, replaced on
     * its next use.
     * lastSync is when the user (and its Redis-only items) was last written to the database;
     * dirty says whether anything changed in Redis since then.
     */
    public record CachedSession(
            @JsonProperty("user") UserInfo user,
            @JsonProperty("lastAction") String lastAction,
            @JsonProperty("keyHash") String keyHash,
            @JsonProperty("lastSync") String lastSync,
            @JsonProperty("dirty") boolean dirty) {

        /** A session that is in sync with the database as of its last action. */
        public CachedSession(UserInfo user, String lastAction, String keyHash) {
            this(user, lastAction, keyHash, lastAction, false);
        }

        /** A keyHash for a private key: salted SHA-256, see {@link PrivateKeyHash}. */
        public static String hashKey(String privateKey) {
            return PrivateKeyHash.hash(privateKey);
        }

        /** Constant-time check of the private key against the stored hash (salted, or unsalted in an older session). */
        public boolean keyMatches(String privateKey) {
            return PrivateKeyHash.matchesSessionValue(privateKey, keyHash);
        }

        public CachedSession touched() {
            return new CachedSession(user, Instant.now().toString(), keyHash, lastSync, dirty);
        }

        /**
         * {@link #touched}, and the keyHash salted if it is not yet (a session of an older engine). Call it only
         * once {@code privateKey} has been checked with {@link #keyMatches}.
         */
        public CachedSession touched(String privateKey) {
            String hash = PrivateKeyHash.isSalted(keyHash) ? keyHash : hashKey(privateKey);
            return new CachedSession(user, Instant.now().toString(), hash, lastSync, dirty);
        }

        /** New user data; {@code needsSync} flags it as not yet written to the database (an existing flag is kept). */
        public CachedSession withUser(UserInfo updated, boolean needsSync) {
            return new CachedSession(updated, Instant.now().toString(), keyHash, lastSync, dirty || needsSync);
        }

        public CachedSession markDirty() {
            return dirty ? this : new CachedSession(user, lastAction, keyHash, lastSync, true);
        }

        public CachedSession synced(Instant at, boolean stillDirty) {
            return new CachedSession(user, lastAction, keyHash, at.toString(), stillDirty);
        }

        public Instant lastSyncAt() {
            return lastSync == null ? Instant.EPOCH : Instant.parse(lastSync);
        }

        public Instant lastActionAt() {
            return lastAction == null ? Instant.EPOCH : Instant.parse(lastAction);
        }
    }

    /** No unused public key could be generated within the allowed number of attempts. */
    public static class KeyGenerationException extends RuntimeException {
        public KeyGenerationException() {
            super("Could not generate a unique public key");
        }
    }

    public static class LockTimeoutException extends RuntimeException {
        public LockTimeoutException(String publicKey) {
            super("Another request is already processing user " + publicKey + ", try again");
        }
    }

    // ---- ports, implemented by the Panache and Redis adapters

    public interface Repository {
        /** Updates last login and returns the user if the credentials match, null otherwise. */
        Uni<UserInfo> login(String publicKey, String privateKey);

        /** Checks the credentials without any update; null if they do not match. */
        Uni<UserInfo> authenticate(String publicKey, String privateKey);

        Uni<Boolean> exists(String publicKey);

        Uni<UserInfo> create(String publicKey, String privateKey, int money);

        /** Writes the balances held in Redis. */
        Uni<Void> updateBalance(int userId, int money, int gems);
    }

    /** The expeditions a player left under way; implemented by the expedition domain. */
    public interface UnderWay {
        /** What the client needs to show each of them again where it is. */
        Uni<List<Map<String, Object>>> underWay(String publicKey);
    }

    /** What another domain does when a player logs in; implemented by the arena. */
    public interface AtLogin {
        /** Emits what it adds to the user sent to the client. */
        Uni<Map<String, Object>> onLogin(UserInfo user);
    }

    public interface Cache {
        Uni<CachedSession> get(String publicKey);

        Uni<Void> put(String publicKey, CachedSession session);

        /**
         * Streams every session incrementally (HSCAN) instead of loading them all at once.
         * Entries may be stale or repeated, so re-read one with {@link #get} before acting on it.
         */
        Multi<CachedSession> scan();

        Uni<Void> evict(String publicKey);
    }

    /**
     * Mutual exclusion per user across every engine instance.
     * Read-modify-write sequences on a user's Redis data (session, items) must run inside it.
     * Not reentrant: do not nest calls for the same user.
     */
    public interface Lock {
        /**
         * Runs {@code action} once the lock is held and releases it when the returned Uni terminates.
         * Fails with {@link LockTimeoutException} if the lock cannot be obtained in time.
         */
        <T> Uni<T> withLock(String publicKey, Supplier<Uni<T>> action);
    }
}
