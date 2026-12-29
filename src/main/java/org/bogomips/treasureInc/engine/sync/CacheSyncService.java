package org.bogomips.treasureInc.engine.sync;

import io.quarkus.scheduler.Scheduled;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.bogomips.treasureInc.engine.character.CrewStore;
import org.bogomips.treasureInc.engine.item.ItemInfo;
import org.bogomips.treasureInc.engine.item.ItemService.ItemList;
import org.bogomips.treasureInc.engine.item.ItemService;
import org.bogomips.treasureInc.engine.journal.JournalStore;
import org.bogomips.treasureInc.engine.material.MaterialStore;
import org.bogomips.treasureInc.engine.shop.ShopStore;
import org.bogomips.treasureInc.engine.showcase.ShowcaseStore;
import org.bogomips.treasureInc.engine.stamp.StampStore;
import org.bogomips.treasureInc.engine.story.StoryStore;
import org.bogomips.treasureInc.engine.user.UserService.CachedSession;
import org.bogomips.treasureInc.engine.user.UserService;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Writes what only lives in Redis (user balances, generated items, equipment of the characters, maps of the story, shops of the day, materials, journals, showcases, stamps) to the database, and evicts idle sessions.
 * A session is synchronized when it has pending changes and its last synchronization is older than {@code maxAge}.
 * A session without pending changes and idle for longer than {@code sessionTtl} is removed from Redis.
 */
@ApplicationScoped
public class CacheSyncService {

    private static final Logger LOG = Logger.getLogger(CacheSyncService.class);

    private final UserService.Cache userCache;
    private final ItemService.Cache itemCache;
    private final UserService.Repository userRepository;
    private final ItemService.Repository itemRepository;
    private final UserService.Lock lock;
    private final CrewStore crews;
    private final Duration maxAge;
    private final Duration sessionTtl;
    /** The maps of the story; null in the tests that keep none. */
    @Inject
    StoryStore stories;
    /** The shops of the day; null in the tests that keep none. */
    @Inject
    ShopStore shops;
    /** The ore and the plants of the players; null in the tests that keep none. */
    @Inject
    MaterialStore materials;
    /** The journals of the players; null in the tests that keep none. */
    @Inject
    JournalStore journals;
    /** The items the players show; null in the tests that keep none. */
    @Inject
    ShowcaseStore showcases;
    /** The stamps of the daily reward; null in the tests that keep none. */
    @Inject
    StampStore stamps;

    public CacheSyncService(UserService.Cache userCache, ItemService.Cache itemCache, UserService.Repository userRepository,
                            ItemService.Repository itemRepository, UserService.Lock lock, CrewStore crews,
                            @ConfigProperty(name = "engine.sync.max-age", defaultValue = "3m") Duration maxAge,
                            @ConfigProperty(name = "engine.sync.session-ttl", defaultValue = "1h") Duration sessionTtl) {
        this.userCache = userCache;
        this.itemCache = itemCache;
        this.userRepository = userRepository;
        this.itemRepository = itemRepository;
        this.lock = lock;
        this.crews = crews;
        this.maxAge = maxAge;
        this.sessionTtl = sessionTtl;
    }

    /** Runs {@link #syncDue} every {@code engine.sync.check-interval} (default 30s). */
    @Scheduled(every = "{engine.sync.check-interval}", concurrentExecution = Scheduled.ConcurrentExecution.SKIP,
            identity = "redis-to-database-sync")
    Uni<Void> run() {
        return syncDue(Instant.now())
                .invoke(n -> {
                    if (n > 0) {
                        LOG.infof("event=sync_completed users=%d", n);
                    }
                })
                .onFailure().invoke(t -> LOG.errorf(t, "event=sync_run_failed reason=%s", t.toString()))
                .onFailure().recoverWithNull()
                .replaceWithVoid();
    }

    /**
     * Walks the sessions incrementally (never all in memory), one at a time. Returns how many were synchronized.
     * A failing user is logged and retried at the next run.
     */
    public Uni<Integer> syncDue(Instant now) {
        return userCache.scan()
                .select().where(s -> isDue(s, now) || isIdle(s, now))
                .onItem().transformToUniAndConcatenate(s -> process(s.user().publicKey(), now)
                        .onFailure().recoverWithItem(t -> {
                            LOG.errorf(t, "event=sync_failed user=%s reason=%s", s.user().publicKey(), t.toString());
                            return 0;
                        }))
                .collect().with(Collectors.summingInt(Integer::intValue));
    }

    /**
     * Writes every session with pending changes now, whatever the age of its last synchronization (asked by
     * Maestro, e.g. before a deployment). Nothing is evicted. A failing user is counted in {@link SyncReport#errors}
     * and left to the scheduled runs.
     */
    public Uni<SyncReport> syncAll() {
        return userCache.scan()
                .select().where(CachedSession::dirty)
                .onItem().transformToUniAndConcatenate(s -> forceSync(s.user().publicKey())
                        .map(synced -> synced ? Outcome.SYNCED : Outcome.SKIPPED)
                        .onFailure().recoverWithItem(t -> {
                            LOG.errorf(t, "event=forced_sync_failed user=%s reason=%s", s.user().publicKey(), t.toString());
                            return Outcome.FAILED;
                        }))
                .collect().asList()
                .map(outcomes -> new SyncReport(
                        (int) outcomes.stream().filter(o -> o == Outcome.SYNCED).count(),
                        (int) outcomes.stream().filter(o -> o == Outcome.FAILED).count()));
    }

    /** Under the user's lock, on a fresh copy: true when the session still had pending changes and was written. */
    private Uni<Boolean> forceSync(String publicKey) {
        return lock.withLock(publicKey, () -> userCache.get(publicKey).flatMap(fresh -> fresh == null || !fresh.dirty()
                ? Uni.createFrom().item(false)
                : sync(fresh).replaceWith(true)));
    }

    /** Outcome of {@link #syncAll}: how many users were written, and how many failed. */
    public record SyncReport(int syncedUsers, int errors) {
    }

    private enum Outcome { SYNCED, SKIPPED, FAILED }

    private boolean isDue(CachedSession s, Instant now) {
        return s.dirty() && s.lastSyncAt().plus(maxAge).isBefore(now);
    }

    private boolean isIdle(CachedSession s, Instant now) {
        return !s.dirty() && s.lastActionAt().plus(sessionTtl).isBefore(now);
    }

    /** Runs under the user's lock on a fresh copy of the session, since a scanned entry may be outdated. */
    private Uni<Integer> process(String publicKey, Instant now) {
        return lock.withLock(publicKey, () -> userCache.get(publicKey).flatMap(fresh -> {
            if (fresh == null) {
                return Uni.createFrom().item(0);
            }
            boolean due = isDue(fresh, now);
            int synced = due ? 1 : 0;
            Uni<Void> write = due ? sync(fresh) : Uni.createFrom().voidItem();
            // idle is checked on the pre-sync copy: syncing does not count as activity
            boolean evictable = (due || !fresh.dirty()) && fresh.lastActionAt().plus(sessionTtl).isBefore(now);
            return write.flatMap(v -> evictable ? evict(publicKey) : Uni.createFrom().voidItem())
                    .replaceWith(synced);
        }));
    }

    private Uni<Void> evict(String publicKey) {
        // the database holds everything by now, so the items list and the characters can be dropped too
        return itemCache.evict(publicKey).flatMap(v -> crews.evict(publicKey))
                .flatMap(v -> stories == null ? Uni.createFrom().voidItem() : stories.evict(publicKey))
                .flatMap(v -> shops == null ? Uni.createFrom().voidItem() : shops.evict(publicKey))
                .flatMap(v -> materials == null ? Uni.createFrom().voidItem() : materials.evict(publicKey))
                .flatMap(v -> journals == null ? Uni.createFrom().voidItem() : journals.evict(publicKey))
                .flatMap(v -> showcases == null ? Uni.createFrom().voidItem() : showcases.evict(publicKey))
                .flatMap(v -> stamps == null ? Uni.createFrom().voidItem() : stamps.evict(publicKey))
                .flatMap(v -> userCache.evict(publicKey))
                .invoke(() -> LOG.debugf("event=session_evicted user=%s idleLongerThan=%s", publicKey, sessionTtl));
    }

    private Uni<Void> sync(CachedSession session) {
        String publicKey = session.user().publicKey();
        int userId = session.user().id();
        int money = session.user().money();
        int gems = session.user().gems();
        return userRepository.updateBalance(userId, money, gems)
                .flatMap(v -> syncItems(publicKey, userId))
                // after the insertions: an item changed while it was pending is then in the database too
                .flatMap(inserted -> syncModifiedItems(publicKey, userId)
                        .map(updated -> new int[]{inserted, updated}))
                .flatMap(counts -> crews.sync(publicKey, userId).replaceWith(counts))
                .flatMap(counts -> (stories == null ? Uni.createFrom().voidItem() : stories.sync(publicKey, userId))
                        .replaceWith(counts))
                .flatMap(counts -> (shops == null ? Uni.createFrom().voidItem() : shops.sync(publicKey, userId))
                        .replaceWith(counts))
                .flatMap(counts -> (materials == null ? Uni.createFrom().voidItem() : materials.sync(publicKey, userId))
                        .replaceWith(counts))
                .flatMap(counts -> (journals == null ? Uni.createFrom().voidItem() : journals.sync(publicKey, userId))
                        .replaceWith(counts))
                // after the items: the showcase only names them
                .flatMap(counts -> (showcases == null ? Uni.createFrom().voidItem() : showcases.sync(publicKey, userId))
                        .replaceWith(counts))
                .flatMap(counts -> (stamps == null ? Uni.createFrom().voidItem() : stamps.sync(publicKey, userId))
                        .replaceWith(counts))
                .flatMap(counts -> markSynced(publicKey, money, gems)
                        .invoke(() -> LOG.debugf("event=sync_done user=%s money=%d gems=%d itemsInserted=%d itemsUpdated=%d",
                                publicKey, money, gems, counts[0], counts[1])));
    }

    /**
     * Writes the items changed in Redis (e.g. forged) over their database rows. An id is only taken out of the
     * modified ones when the item in Redis is still what was written: one changed again meanwhile is written by the
     * next synchronization.
     */
    private Uni<Integer> syncModifiedItems(String publicKey, int userId) {
        return itemCache.get(publicKey).flatMap(list -> {
            if (list == null || !list.userFound() || list.modifiedIds().isEmpty()) {
                return Uni.createFrom().item(0);
            }
            List<ItemInfo> modified = list.items().stream().filter(i -> list.modifiedIds().contains(i.id())).toList();
            return itemRepository.updateAll(userId, modified)
                    .flatMap(v -> itemCache.get(publicKey))
                    .flatMap(fresh -> {
                        if (fresh == null) {
                            return Uni.createFrom().voidItem();
                        }
                        Set<ItemInfo> written = Set.copyOf(modified);
                        Set<Integer> stillModified = fresh.items().stream()
                                .filter(i -> fresh.modifiedIds().contains(i.id()) && !written.contains(i))
                                .map(ItemInfo::id).collect(Collectors.toSet());
                        ItemList updated = new ItemList(true, fresh.items(), fresh.pendingIds(), fresh.insertingIds(),
                                stillModified);
                        return updated.hasChanges() ? itemCache.persist(publicKey, updated) : itemCache.put(publicKey, updated);
                    })
                    .replaceWith(modified.size());
        });
    }

    /** Inserts the pending items with the ids they already have, so the client's ids stay valid. */
    private Uni<Integer> syncItems(String publicKey, int userId) {
        return itemCache.get(publicKey).flatMap(list -> {
            if (list == null || !list.userFound() || list.pendingIds().isEmpty()) {
                return Uni.createFrom().item(0);
            }
            List<ItemInfo> pending = list.items().stream().filter(i -> list.pendingIds().contains(i.id())).toList();
            Set<Integer> ids = pending.stream().map(ItemInfo::id).collect(Collectors.toSet());
            // noted in Redis before writing: should we fail before markInserted, a sale knows the database may
            // hold these items
            ItemList inserting = new ItemList(true, list.items(), list.pendingIds(), ids, list.modifiedIds());
            return itemCache.persist(publicKey, inserting)
                    .flatMap(v -> itemRepository.insertAll(userId, pending))
                    .flatMap(v -> markInserted(publicKey, userId, ids))
                    .replaceWith(pending.size());
        });
    }

    /**
     * Re-reads the list: the inserted items are no longer pending, and those that vanished meanwhile (e.g. sold
     * after the lock expired) are removed from the database again.
     */
    private Uni<Void> markInserted(String publicKey, int userId, Set<Integer> inserted) {
        return itemCache.get(publicKey).flatMap(fresh -> {
            if (fresh == null) {
                return itemRepository.deleteByIds(userId, List.copyOf(inserted));
            }
            Set<Integer> stillThere = fresh.items().stream().map(ItemInfo::id).filter(inserted::contains)
                    .collect(Collectors.toSet());
            List<Integer> sold = inserted.stream().filter(id -> !stillThere.contains(id)).toList();
            Set<Integer> pending = fresh.pendingIds().stream().filter(id -> !inserted.contains(id))
                    .collect(Collectors.toSet());
            Set<Integer> inserting = fresh.insertingIds().stream().filter(id -> !inserted.contains(id))
                    .collect(Collectors.toSet());
            ItemList updated = new ItemList(true, fresh.items(), pending, inserting, fresh.modifiedIds());
            // the list may expire again once nothing in it is missing from the database
            Uni<Void> write = updated.hasChanges() ? itemCache.persist(publicKey, updated) : itemCache.put(publicKey, updated);
            return write.flatMap(v -> itemRepository.deleteByIds(userId, sold));
        });
    }


    /** Stays dirty if a balance moved while we were writing (only possible if the lock expired). */
    private Uni<Void> markSynced(String publicKey, int syncedMoney, int syncedGems) {
        return userCache.get(publicKey).flatMap(current -> {
            if (current == null) {
                return Uni.createFrom().voidItem();
            }
            boolean changed = current.user().money() != syncedMoney || current.user().gems() != syncedGems;
            return userCache.put(publicKey, current.synced(Instant.now(), changed));
        });
    }
}
