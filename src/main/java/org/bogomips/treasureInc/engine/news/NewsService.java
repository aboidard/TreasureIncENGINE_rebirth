package org.bogomips.treasureInc.engine.news;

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

import java.time.Clock;
import java.time.Instant;
import java.util.List;

/**
 * The news shown to the players when they log in, written and published from Maestro.
 * <p>
 * The database (tables news_articles and news_images) keeps them. Like the events, the published articles are copied to
 * Redis ({@link Mirror}) and every engine instance keeps them in memory, refreshed from Redis every
 * {@code engine.news.refresh}. The drafts and the archives are only read from the database, for Maestro; so are the
 * bytes of the pictures, never kept in Redis nor in memory (the API keeps the last ones it served).
 * <p>
 * The pictures no article uses any more are not deleted.
 */
@ApplicationScoped
public class NewsService {

    private static final Logger LOG = Logger.getLogger(NewsService.class);

    /** The tables news_articles and news_images. */
    public interface Repository {
        /** Every article, published or not. */
        Uni<List<NewsArticle>> load();

        /**
         * Creates the article of this code or replaces its content; answers it as stored. Whether it is published, and
         * where, does not change; a new one is not published.
         */
        Uni<NewsArticle> save(NewsArticle article);

        /** Closes the hole it leaves among the published articles. False when there was no such article. */
        Uni<Boolean> delete(String code, Instant at);

        /**
         * Publishes the article at this position (from 1), or moves it there, and numbers the published articles again,
         * in one transaction. False when there is no such article.
         */
        Uni<Boolean> publish(String code, int position, Instant at);

        /** Keeps the article aside, likewise. */
        Uni<Boolean> unpublish(String code, Instant at);

        /** Null when there is no such picture. */
        Uni<NewsImage> image(String id);

        /** Does nothing when it is already there. */
        Uni<Void> saveImage(NewsImage image, Instant at);
    }

    /** The copy of the published articles in Redis. */
    public interface Mirror {
        /** Null when Redis has no copy. */
        Uni<List<NewsArticle>> read();

        Uni<Void> write(List<NewsArticle> published);
    }

    private final Repository repository;
    private final Mirror mirror;
    private final Clock clock;
    private volatile List<NewsArticle> current = List.of();

    @Inject
    public NewsService(Repository repository, Mirror mirror) {
        this(repository, mirror, Clock.systemUTC());
    }

    public NewsService(Repository repository, Mirror mirror, Clock clock) {
        this.repository = repository;
        this.mirror = mirror;
        this.clock = clock;
    }

    /** The published articles as this instance knows them, in their order (no I/O). */
    public List<NewsArticle> published() {
        return current;
    }

    /** Reads the published articles from Redis, or from the database (copied back to Redis) when Redis has none. */
    public Uni<List<NewsArticle>> refresh() {
        return mirror.read()
                .onFailure().recoverWithItem(t -> {
                    LOG.warnf("event=news_mirror_read_failed reason=%s", t.toString());
                    return null;
                })
                .flatMap(news -> news != null ? Uni.createFrom().item(remember(news)) : reload());
    }

    /** Reads every article from the database, copies the published ones to Redis; answers them all. */
    public Uni<List<NewsArticle>> reload() {
        return repository.load().call(all -> {
            List<NewsArticle> published = published(all);
            return mirror.write(published).invoke(() -> remember(published));
        });
    }

    /** Creates an article (not published) or replaces its content. */
    public Uni<NewsArticle> save(NewsArticle article) {
        return repository.save(article.withUpdatedAt(clock.instant())).call(this::reload);
    }

    /** False when there was no such article. */
    public Uni<Boolean> delete(String code) {
        return repository.delete(code, clock.instant()).call(this::reload);
    }

    /** Publishes the article at this position, or moves it there; answers every article, null when there is no such one. */
    public Uni<List<NewsArticle>> publish(String code, int position) {
        return repository.publish(code, position, clock.instant()).flatMap(this::allIf);
    }

    /** Keeps the article aside; answers every article, null when there is no such one. */
    public Uni<List<NewsArticle>> unpublish(String code) {
        return repository.unpublish(code, clock.instant()).flatMap(this::allIf);
    }

    private Uni<List<NewsArticle>> allIf(boolean found) {
        return found ? reload() : Uni.createFrom().nullItem();
    }

    /** The picture of this id; null when there is none. */
    public Uni<NewsImage> image(String id) {
        return repository.image(id);
    }

    public Uni<Void> saveImage(NewsImage image) {
        return repository.saveImage(image, clock.instant());
    }

    private static List<NewsArticle> published(List<NewsArticle> all) {
        return all.stream().filter(NewsArticle::published).sorted(NewsOrder.BY_POSITION).toList();
    }

    private List<NewsArticle> remember(List<NewsArticle> news) {
        List<NewsArticle> published = published(news);
        if (!published.equals(current)) {
            LOG.infof("event=news_changed published=%s", published.stream().map(NewsArticle::code).toList());
        }
        current = published;
        return published;
    }

    // ---- loaded from the database at startup, refreshed from Redis every engine.news.refresh

    @Inject
    Vertx vertx;

    void onStart(@Observes StartupEvent ev) {
        // Hibernate Reactive needs a safe duplicated Vert.x context
        io.vertx.core.Context ctx = VertxContext.getOrCreateDuplicatedContext(vertx.getOrCreateContext().getDelegate());
        VertxContextSafetyToggle.setContextSafe(ctx, true);
        ctx.runOnContext(v -> reload().subscribe().with(
                news -> LOG.infof("event=news_loaded count=%d published=%d", news.size(), current.size()),
                t -> LOG.errorf("event=news_load_failed reason=%s", t.toString())));
    }

    @Scheduled(every = "{engine.news.refresh}", concurrentExecution = Scheduled.ConcurrentExecution.SKIP,
            identity = "news-refresh")
    Uni<Void> scheduledRefresh() {
        return refresh()
                .onFailure().invoke(t -> LOG.warnf("event=news_refresh_failed reason=%s", t.toString()))
                .onFailure().recoverWithNull()
                .replaceWithVoid();
    }
}
