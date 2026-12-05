package org.bogomips.treasureInc.engine.character;

import io.quarkus.runtime.StartupEvent;
import io.quarkus.scheduler.Scheduled;
import io.quarkus.vertx.core.runtime.context.VertxContextSafetyToggle;
import io.smallrye.common.vertx.VertxContext;
import io.smallrye.mutiny.Uni;
import io.vertx.mutiny.core.Vertx;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import org.bogomips.treasureInc.engine.character.CharacterCatalog.Info;
import org.jboss.logging.Logger;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The characters of the game (name, rank, sprite, stats at level 1, skills, tiers of the duplicates), changed from
 * Maestro; {@link CharacterCatalog} serves the last ones read.
 * <p>
 * The database (table game_characters) keeps them, one row per character: a change made from Maestro is written there
 * at once, then to Redis ({@link Mirror}). When the engine starts, they are read from the database (filled with
 * {@link CharacterCatalog#defaults} when it has none) and written to Redis; every engine instance reads them again
 * from Redis every {@code engine.characters.refresh}, so that a change made on one instance reaches the others. When
 * Redis has lost them, or a publication failed, they are read again from the database and publication is retried.
 * <p>
 * The stats of the characters of the users are not stored: they are computed again from these, their level and their
 * duplicates each time they are served (see {@link Leveling#stats(Info, int, int)}), so a change reaches them at
 * once.
 */
@ApplicationScoped
public class CharacterTemplateService {

    private static final Logger LOG = Logger.getLogger(CharacterTemplateService.class);

    /** The table game_characters. */
    public interface Repository {
        Uni<List<Info>> load();

        /** Creates or replaces the rows of these characters; answers them as stored. */
        Uni<List<Info>> saveAll(List<Info> characters, Instant at);
    }

    /** The copy of the characters in Redis. */
    public interface Mirror {
        /** Null when Redis has no copy. */
        Uni<List<Info>> read();

        Uni<Void> write(List<Info> characters);
    }

    private final Repository repository;
    private final Mirror mirror;
    // A successful reload only repairs failures observed before its database read.
    private final AtomicLong publicationFailures = new AtomicLong();
    private final AtomicLong repairedFailures = new AtomicLong();

    @Inject
    public CharacterTemplateService(Repository repository, Mirror mirror) {
        this.repository = repository;
        this.mirror = mirror;
    }

    /** Every character as this instance knows them (no I/O), by number. */
    public List<Info> all() {
        return CharacterCatalog.all();
    }

    /** Reads the characters from Redis, or from the database (copied back to Redis) when Redis has none. */
    public Uni<List<Info>> refresh() {
        if (publicationFailures.get() != repairedFailures.get()) {
            return reload();
        }
        return mirror.read()
                .onFailure().recoverWithItem(t -> {
                    LOG.warnf("event=characters_mirror_read_failed reason=%s", t.toString());
                    return null;
                })
                .flatMap(characters -> characters != null && publicationFailures.get() == repairedFailures.get()
                        ? Uni.createFrom().item(characters) : reload())
                .map(CharacterTemplateService::remember);
    }

    /**
     * Reads the characters from the database and writes them to Redis. The characters the table does not have yet
     * (all of them the first time) are written there as they are served now.
     */
    public Uni<List<Info>> reload() {
        long failures = publicationFailures.get();
        return repository.load().flatMap(stored -> {
            List<Info> missing = CharacterCatalog.all().stream()
                    .filter(c -> stored.stream().noneMatch(s -> s.num() == c.num()))
                    .toList();
            if (missing.isEmpty()) {
                return Uni.createFrom().item(stored);
            }
            LOG.infof("event=characters_seeded nums=%s", missing.stream().map(Info::num).toList());
            return repository.saveAll(missing, Instant.now()).flatMap(v -> repository.load());
        }).map(CharacterTemplateService::remember).call(this::publish)
                .invoke(() -> repairedFailures.accumulateAndGet(failures, Math::max));
    }

    /**
     * Replaces a character: written to the database at once, then to Redis; every instance knows it within
     * engine.characters.refresh. Null when no character has its number (the administration adds none).
     */
    public Uni<Info> save(Info character) {
        if (!CharacterCatalog.exists(character.num())) {
            return Uni.createFrom().nullItem();
        }
        return repository.saveAll(List.of(character), Instant.now()).flatMap(saved -> {
            List<Info> all = remember(saved);
            return publish(all).replaceWith(CharacterCatalog.get(character.num()));
        });
    }

    private Uni<Void> publish(List<Info> characters) {
        return mirror.write(characters).onFailure().invoke(t -> publicationFailures.incrementAndGet());
    }

    private static List<Info> remember(List<Info> characters) {
        List<Info> before = CharacterCatalog.all();
        List<Info> after = CharacterCatalog.replace(characters);
        if (!Objects.equals(before, after)) {
            LOG.infof("event=characters_changed count=%d", after.size());
        }
        return after;
    }

    // ---- loaded from the database at startup, refreshed from Redis every engine.characters.refresh

    @Inject
    Vertx vertx;

    void onStart(@Observes StartupEvent ev) {
        // Hibernate Reactive needs a safe duplicated Vert.x context
        io.vertx.core.Context ctx = VertxContext.getOrCreateDuplicatedContext(vertx.getOrCreateContext().getDelegate());
        VertxContextSafetyToggle.setContextSafe(ctx, true);
        ctx.runOnContext(v -> reload().subscribe().with(
                characters -> LOG.infof("event=characters_loaded count=%d", characters.size()),
                t -> LOG.errorf("event=characters_load_failed reason=%s", t.toString())));
    }

    @Scheduled(every = "{engine.characters.refresh}", concurrentExecution = Scheduled.ConcurrentExecution.SKIP,
            identity = "characters-refresh")
    Uni<Void> scheduledRefresh() {
        return refresh()
                .onFailure().invoke(t -> LOG.warnf("event=characters_refresh_failed reason=%s", t.toString()))
                .onFailure().recoverWithNull()
                .replaceWithVoid();
    }
}
