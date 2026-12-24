package org.bogomips.treasureInc.engine.news;

import io.quarkus.hibernate.reactive.panache.Panache;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.LockModeType;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@ApplicationScoped
class PanacheNewsRepository implements NewsService.Repository {

    @Override
    public Uni<List<NewsArticle>> load() {
        return Panache.withSession(() -> NewsRow.<NewsRow>listAll())
                .map(rows -> rows.stream().map(NewsRow::toArticle).toList());
    }

    @Override
    public Uni<NewsArticle> save(NewsArticle article) {
        // locked: a publication under way changes the same row
        return Panache.withTransaction(() -> NewsRow.<NewsRow>findById(article.code(), LockModeType.PESSIMISTIC_WRITE)
                .flatMap(found -> {
                    NewsRow row = found == null ? new NewsRow() : found;
                    row.copyContent(article);
                    return found == null ? row.<NewsRow>persist() : Uni.createFrom().item(row);
                }).map(NewsRow::toArticle));
    }

    @Override
    public Uni<Boolean> delete(String code, Instant at) {
        return Panache.withTransaction(() -> locked().flatMap(rows -> {
            NewsRow row = rows.get(code);
            if (row == null) {
                return Uni.createFrom().item(false);
            }
            place(rows, NewsOrder.without(articles(rows), code), at);
            return row.delete().replaceWith(true);
        }));
    }

    @Override
    public Uni<Boolean> publish(String code, int position, Instant at) {
        return Panache.withTransaction(() -> locked().map(rows -> {
            if (!rows.containsKey(code)) {
                return false;
            }
            place(rows, NewsOrder.with(articles(rows), code, position), at);
            return true;
        }));
    }

    @Override
    public Uni<Boolean> unpublish(String code, Instant at) {
        return Panache.withTransaction(() -> locked().map(rows -> {
            if (!rows.containsKey(code)) {
                return false;
            }
            place(rows, NewsOrder.without(articles(rows), code), at);
            return true;
        }));
    }

    @Override
    public Uni<NewsImage> image(String id) {
        return Panache.withSession(() -> NewsImageRow.<NewsImageRow>findById(id))
                .map(row -> row == null ? null : new NewsImage(row.id, row.mime, row.data));
    }

    @Override
    public Uni<Void> saveImage(NewsImage image, Instant at) {
        return Panache.withTransaction(() -> NewsImageRow.<NewsImageRow>findById(image.id()).flatMap(found -> {
            if (found != null) {
                return Uni.createFrom().voidItem();
            }
            NewsImageRow row = new NewsImageRow();
            row.id = image.id();
            row.mime = image.mime();
            row.data = image.data();
            row.createdAt = NewsRow.utc(at);
            return row.persist().replaceWithVoid();
        }));
    }

    /** Every article, locked until the end of the transaction, always in the same order: two changes of the order wait for each other. */
    private static Uni<Map<String, NewsRow>> locked() {
        return NewsRow.<NewsRow>find("order by code").withLock(LockModeType.PESSIMISTIC_WRITE).list()
                .map(rows -> rows.stream().collect(Collectors.toMap(r -> r.code, Function.identity())));
    }

    private static List<NewsArticle> articles(Map<String, NewsRow> rows) {
        return rows.values().stream().map(NewsRow::toArticle).toList();
    }

    /** Publishes these articles, from the position 1 on, and no other. */
    private static void place(Map<String, NewsRow> rows, List<String> order, Instant at) {
        rows.values().forEach(row -> {
            int position = order.indexOf(row.code) + 1;
            if (position > 0 && !row.published) {
                row.publishedAt = NewsRow.utc(at);
            }
            row.published = position > 0;
            row.sortOrder = position;
        });
    }
}
