package org.bogomips.treasureInc.engine.news;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;

/** The order of the published articles: their codes, the first one at the position 1. */
final class NewsOrder {

    static final Comparator<NewsArticle> BY_POSITION =
            Comparator.comparingInt(NewsArticle::sortOrder).thenComparing(NewsArticle::code);

    private NewsOrder() {
    }

    /** The published articles without this one. */
    static List<String> without(Collection<NewsArticle> articles, String code) {
        return articles.stream().filter(a -> a.published() && !a.code().equals(code)).sorted(BY_POSITION)
                .map(NewsArticle::code).toList();
    }

    /** The published articles with this one, published or not until now, at the position (the last one at most). */
    static List<String> with(Collection<NewsArticle> articles, String code, int position) {
        List<String> order = new ArrayList<>(without(articles, code));
        order.add(Math.min(Math.max(position, 1), order.size() + 1) - 1, code);
        return order;
    }
}
