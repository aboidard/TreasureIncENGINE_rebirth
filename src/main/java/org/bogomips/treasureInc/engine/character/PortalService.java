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
import org.jboss.logging.Logger;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The portals the characters are summoned from, changed from Maestro.
 * <p>
 * The database (tables game_portals and game_portal_characters) keeps them: a change made from Maestro is written there
 * at once, then to Redis ({@link Mirror}). When the engine starts, they are read from the database and written to
 * Redis; every engine instance keeps a copy in memory, refreshed from Redis every {@code engine.portals.refresh}, so
 * that a change made on one instance reaches the others. When Redis has lost them, they are read again from the
 * database.
 */
@ApplicationScoped
public class PortalService {

    private static final Logger LOG = Logger.getLogger(PortalService.class);

    /** The tables game_portals and game_portal_characters. */
    public interface Repository {
        Uni<List<Portal>> load();

        /** Creates or replaces the portal of this code, with its characters; answers it as stored. */
        Uni<Portal> save(Portal portal);

        /** False when there was no such portal. */
        Uni<Boolean> delete(String code);
    }

    /** The copy of the portals in Redis. */
    public interface Mirror {
        /** Null when Redis has no copy. */
        Uni<List<Portal>> read();

        Uni<Void> write(List<Portal> portals);
    }

    private final Repository repository;
    private final Mirror mirror;
    private volatile List<Portal> current = List.of();

    @Inject
    public PortalService(Repository repository, Mirror mirror) {
        this.repository = repository;
        this.mirror = mirror;
    }

    /** Every portal as this instance knows them (no I/O), by sortOrder then code. */
    public List<Portal> all() {
        return current;
    }

    /** The portals the players see and summon in (no I/O). */
    public List<Portal> open() {
        return current.stream().filter(Portal::open).toList();
    }

    /** The portal of this code if the players may summon there; null otherwise (no I/O). */
    public Portal openPortal(String code) {
        return open().stream().filter(p -> p.code().equals(code)).findFirst().orElse(null);
    }

    /** Reads the portals from Redis, or from the database (copied back to Redis) when Redis has none. */
    public Uni<List<Portal>> refresh() {
        return mirror.read()
                .onFailure().recoverWithItem(t -> {
                    LOG.warnf("event=portals_mirror_read_failed reason=%s", t.toString());
                    return null;
                })
                .flatMap(portals -> portals != null ? Uni.createFrom().item(portals) : reload())
                .map(this::remember);
    }

    /** Reads the portals from the database and writes them to Redis. */
    public Uni<List<Portal>> reload() {
        return repository.load().call(mirror::write).map(this::remember);
    }

    /**
     * Creates or replaces a portal: written to the database at once, then to Redis; every instance knows it within
     * engine.portals.refresh.
     */
    public Uni<Portal> save(Portal portal) {
        return repository.save(portal.withUpdatedAt(Instant.now()))
                .call(saved -> mirror.write(replace(saved)).invoke(() -> remember(replace(saved))));
    }

    /** False when there was no such portal. */
    public Uni<Boolean> delete(String code) {
        return repository.delete(code).call(deleted -> {
            List<Portal> left = current.stream().filter(p -> !p.code().equals(code)).toList();
            return mirror.write(left).invoke(() -> remember(left));
        });
    }

    private List<Portal> replace(Portal saved) {
        List<Portal> portals = new ArrayList<>(current.stream().filter(p -> !p.code().equals(saved.code())).toList());
        portals.add(saved);
        return portals;
    }

    private List<Portal> remember(List<Portal> portals) {
        List<Portal> sorted = portals.stream()
                .sorted(Comparator.comparingInt(Portal::sortOrder).thenComparing(Portal::code))
                .toList();
        Map<String, Portal> before = current.stream().collect(Collectors.toMap(Portal::code, Function.identity()));
        current = sorted;
        boolean changed = sorted.size() != before.size()
                || sorted.stream().anyMatch(p -> !p.equals(before.get(p.code())));
        if (changed) {
            LOG.infof("event=portals_changed codes=%s open=%s", sorted.stream().map(Portal::code).toList(),
                    open().stream().map(Portal::code).toList());
        }
        return sorted;
    }

    // ---- loaded from the database at startup, refreshed from Redis every engine.portals.refresh

    @Inject
    Vertx vertx;

    void onStart(@Observes StartupEvent ev) {
        // Hibernate Reactive needs a safe duplicated Vert.x context
        io.vertx.core.Context ctx = VertxContext.getOrCreateDuplicatedContext(vertx.getOrCreateContext().getDelegate());
        VertxContextSafetyToggle.setContextSafe(ctx, true);
        ctx.runOnContext(v -> reload().subscribe().with(
                portals -> LOG.infof("event=portals_loaded count=%d", portals.size()),
                t -> LOG.errorf("event=portals_load_failed reason=%s", t.toString())));
    }

    @Scheduled(every = "{engine.portals.refresh}", concurrentExecution = Scheduled.ConcurrentExecution.SKIP,
            identity = "portals-refresh")
    Uni<Void> scheduledRefresh() {
        return refresh()
                .onFailure().invoke(t -> LOG.warnf("event=portals_refresh_failed reason=%s", t.toString()))
                .onFailure().recoverWithNull()
                .replaceWithVoid();
    }
}
