package org.bogomips.treasureInc.engine.boost;

import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.bogomips.treasureInc.engine.item.ItemInfo;
import org.bogomips.treasureInc.engine.item.ItemService;
import org.bogomips.treasureInc.engine.item.XpPotion;
import org.bogomips.treasureInc.engine.user.UserService;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The experience bonus of a player: while it lasts, the characters earn {@link #factor} times the experience of the
 * expeditions whose chest is opened. A potion of experience ({@link XpPotion}) and some daily quests give it. A
 * second bonus does not raise the factor: it makes the bonus last longer, its time being added to what is left.
 * <p>
 * Like the quests, the bonus only lives in Redis (see {@link Store}), with an expiry at its end: nothing to write to
 * the database.
 */
@ApplicationScoped
public class XpBoostService {

    private final Store store;
    private final UserService users;
    private final ItemService items;
    private final UserService.Lock lock;
    private final double factor;
    private final Duration potionDuration;
    private Clock clock = Clock.systemUTC();

    @Inject
    public XpBoostService(Store store, UserService users, ItemService items, UserService.Lock lock,
                          @ConfigProperty(name = "engine.xp-boost.factor", defaultValue = "1.5") double factor,
                          @ConfigProperty(name = "engine.xp-boost.potion-duration", defaultValue = "30m")
                          Duration potionDuration) {
        if (factor < 1 || potionDuration.isNegative() || potionDuration.isZero()) {
            throw new IllegalArgumentException("engine.xp-boost: the factor must be at least 1 and the duration positive");
        }
        this.store = store;
        this.users = users;
        this.items = items;
        this.lock = lock;
        this.factor = factor;
        this.potionDuration = potionDuration;
    }

    /** The clock of this service (the tests). */
    public XpBoostService withClock(Clock clock) {
        this.clock = clock;
        return this;
    }

    public double factor() {
        return factor;
    }

    public Duration potionDuration() {
        return potionDuration;
    }

    /** The bonus of the user now; null when it has none (or it is over). */
    public Uni<XpBoost> current(String publicKey) {
        Instant now = clock.instant();
        return store.get(publicKey).map(boost -> boost == null || !boost.activeAt(now) ? null : boost);
    }

    /**
     * Gives the user a bonus of this duration: one that it already has lasts that much longer. Call it inside the
     * user's lock.
     */
    public Uni<XpBoost> extendLocked(String publicKey, Duration duration) {
        Instant now = clock.instant();
        return current(publicKey).flatMap(boost -> {
            Instant from = boost == null ? now : boost.endsAt();
            XpBoost extended = new XpBoost(from.plus(duration), now);
            return store.put(publicKey, extended, Duration.between(now, extended.endsAt()))
                    .replaceWith(extended);
        });
    }

    /** The experience earned with the bonus of the user, if it has one now: rounded to the nearest. */
    public Uni<Integer> boostedLocked(String publicKey, int xp) {
        return current(publicKey).map(boost -> boost == null ? xp : boosted(xp));
    }

    int boosted(int xp) {
        return (int) Math.min(Integer.MAX_VALUE, Math.round(xp * factor));
    }

    /**
     * Uses an item of the user's inventory: a potion of experience is taken out of it for good and gives its bonus.
     * Any other item cannot be used, and stays.
     */
    public Uni<UseResult> use(String publicKey, String privateKey, int itemId) {
        return lock.withLock(publicKey, () -> users.openSession(publicKey, privateKey).flatMap(user -> {
            if (user == null) {
                return Uni.createFrom().item(UseResult.of(UseResult.Status.UNAUTHORIZED));
            }
            return items.findLocked(publicKey, itemId).flatMap(item -> {
                if (item == null) {
                    return Uni.createFrom().item(UseResult.of(UseResult.Status.NOT_FOUND));
                }
                if (!XpPotion.isPotion(item)) {
                    return Uni.createFrom().item(UseResult.of(UseResult.Status.NOT_USABLE));
                }
                return items.takeLocked(publicKey, user.id(), itemId).flatMap(taken -> taken == null
                        ? Uni.createFrom().item(UseResult.of(UseResult.Status.NOT_FOUND))
                        : extendLocked(publicKey, potionDuration)
                                .map(boost -> new UseResult(UseResult.Status.OK, taken, boost)));
            });
        }));
    }

    /**
     * What the client receives about a bonus: {"factor": 1.5, "endsAt": ISO-8601, "remaining": seconds left,
     * "duration": seconds from its last extension to its end (the bar is full then)}; null without a bonus.
     */
    public Map<String, Object> toMap(XpBoost boost) {
        Instant now = clock.instant();
        if (boost == null || !boost.activeAt(now)) {
            return null;
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("factor", factor);
        m.put("endsAt", boost.endsAt().toString());
        m.put("remaining", Math.max(0, Duration.between(now, boost.endsAt()).toSeconds()));
        m.put("duration", Math.max(1, Duration.between(boost.since(), boost.endsAt()).toSeconds()));
        return m;
    }

    // ---- values

    /** item is the item used, boost the bonus afterwards; both null unless OK. */
    public record UseResult(Status status, ItemInfo item, XpBoost boost) {

        public enum Status { OK, UNAUTHORIZED, NOT_FOUND, NOT_USABLE }

        static UseResult of(Status status) {
            return new UseResult(status, null, null);
        }
    }

    /** Where the bonuses are kept: an entry may be dropped once its bonus is over. */
    public interface Store {
        /** Null when the user has no bonus (or it is over and was dropped). */
        Uni<XpBoost> get(String publicKey);

        /** Keeps the bonus for {@code ttl} (until its end). */
        Uni<Void> put(String publicKey, XpBoost boost, Duration ttl);
    }
}
