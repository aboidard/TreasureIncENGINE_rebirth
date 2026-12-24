package org.bogomips.treasureInc.engine.news;

import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Produces;
import org.bogomips.treasureInc.engine.messaging.Protocol;
import org.bogomips.treasureInc.engine.messaging.RequestHandler;

import java.util.Base64;
import java.util.List;
import java.util.Map;

/** Request types of the news: those of the game (getNews, getNewsImage) and those of Maestro. */
@ApplicationScoped
class NewsEndpoints {

    private final NewsService news;

    NewsEndpoints(NewsService news) {
        this.news = news;
    }

    /** No params: the published articles, in their order, in French and in English: {"news": [NewsArticle#toPlayerMap]}. */
    @Produces
    RequestHandler getNews() {
        return RequestHandler.of("getNews", params -> Uni.createFrom().item(Protocol.reply(200, "OK",
                Map.of("news", news.published().stream().map(NewsArticle::toPlayerMap).toList()))));
    }

    /**
     * params: {id}: {id, mime, data (base64)}; 404 when there is none. Served even during a maintenance: Maestro reads
     * the pictures with it too (the API refuses the players by itself).
     */
    @Produces
    RequestHandler getNewsImage() {
        return RequestHandler.admin("getNewsImage", params -> {
            String id = Protocol.text(params, "id");
            if (id == null || !NewsImage.ID.matcher(id).matches()) {
                return Uni.createFrom().item(Protocol.badRequest());
            }
            return news.image(id).map(image -> image == null ? Protocol.reply(404, "Image not found")
                    : Protocol.reply(200, "OK", Map.of("id", image.id(), "mime", image.mime(),
                    "data", Base64.getEncoder().encodeToString(image.data()))));
        });
    }

    /** Every article, published or not, read again from the database: {"news": [NewsArticle#toMap]}. */
    @Produces
    RequestHandler listNews() {
        return RequestHandler.admin("listNews", params -> news.reload().map(NewsEndpoints::list));
    }

    /**
     * params: an article (see {@link NewsArticle#parse}): creates it, not published, or replaces the content of the one of
     * its code. 400 if wrong.
     */
    @Produces
    RequestHandler saveNews() {
        return RequestHandler.admin("saveNews", params -> {
            NewsArticle article;
            try {
                article = NewsArticle.parse(params);
            } catch (IllegalArgumentException e) {
                return refused(e.getMessage());
            }
            if (!article.hasBody() && news.published().stream().anyMatch(a -> a.code().equals(article.code()))) {
                return refused("body is required while the article is published");
            }
            return news.save(article).map(saved -> Protocol.reply(200, "OK", saved.toMap()));
        });
    }

    /** params: {code}: deletes the article for good; 404 when there is none. Its pictures stay. */
    @Produces
    RequestHandler deleteNews() {
        return RequestHandler.admin("deleteNews", params -> {
            String code = Protocol.text(params, "code");
            if (code == null) {
                return refused("code is required");
            }
            return news.delete(code).map(deleted -> deleted
                    ? Protocol.reply(200, "OK", Map.of("code", code))
                    : notFound());
        });
    }

    /**
     * params: {code, position}: publishes the article, publishes an old one again or moves it. position is counted from 1
     * (the default: the top of the list); past the end, the article is the last one. Answers every article, like
     * listNews. 400 when it has no content, 404 when there is none.
     */
    @Produces
    RequestHandler publishNews() {
        return RequestHandler.admin("publishNews", params -> {
            String code = Protocol.text(params, "code");
            Integer position = Protocol.integer(params, "position", 1);
            if (code == null) {
                return refused("code is required");
            }
            if (position == null || position < 1) {
                return refused("position is a whole number from 1");
            }
            return news.reload().flatMap(all -> {
                NewsArticle article = all.stream().filter(a -> a.code().equals(code)).findFirst().orElse(null);
                if (article == null) {
                    return Uni.createFrom().item(notFound());
                }
                if (!article.hasBody()) {
                    return refused("the article has no content (body)");
                }
                return news.publish(code, position).map(NewsEndpoints::listOrNotFound);
            });
        });
    }

    /** params: {code}: keeps the article aside, to be published again later. Answers every article; 404 when there is none. */
    @Produces
    RequestHandler unpublishNews() {
        return RequestHandler.admin("unpublishNews", params -> {
            String code = Protocol.text(params, "code");
            return code == null ? refused("code is required")
                    : news.unpublish(code).map(NewsEndpoints::listOrNotFound);
        });
    }

    /** params: {mime, data (base64)}: {id, image: "upload:&lt;id&gt;", mime, bytes}, image being what an article refers to it with. */
    @Produces
    RequestHandler saveNewsImage() {
        return RequestHandler.admin("saveNewsImage", params -> {
            NewsImage image;
            try {
                image = NewsImage.parse(params);
            } catch (IllegalArgumentException e) {
                return refused(e.getMessage());
            }
            return news.saveImage(image).replaceWith(() -> Protocol.reply(200, "OK", Map.of("id", image.id(),
                    "image", NewsArticle.UPLOAD_PREFIX + image.id(), "mime", image.mime(),
                    "bytes", image.data().length)));
        });
    }

    private static Object list(List<NewsArticle> all) {
        return Protocol.reply(200, "OK", Map.of("news", all.stream()
                .sorted(java.util.Comparator.comparing((NewsArticle a) -> !a.published())
                        .thenComparing(NewsOrder.BY_POSITION))
                .map(NewsArticle::toMap).toList()));
    }

    private static Object listOrNotFound(List<NewsArticle> all) {
        return all == null ? notFound() : list(all);
    }

    private static Object notFound() {
        return Protocol.reply(404, "Article not found");
    }

    private static Uni<Object> refused(String reason) {
        return Uni.createFrom().item(Protocol.reply(400, "Bad Request: " + reason));
    }
}
