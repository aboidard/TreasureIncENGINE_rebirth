package org.bogomips.treasureInc.engine.news;

import io.quarkus.hibernate.reactive.panache.PanacheEntityBase;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

/** A row of the table news_articles. The times are UTC. */
@Entity
@Table(name = "news_articles", schema = "public")
public class NewsRow extends PanacheEntityBase {

    @Id
    public String code;

    public String category;

    public String title;

    @Column(name = "title_en")
    public String titleEn;

    @Column(name = "title_pt")
    public String titlePt;

    public String summary;

    @Column(name = "summary_en")
    public String summaryEn;

    @Column(name = "summary_pt")
    public String summaryPt;

    public String image;

    public String body;

    @Column(name = "body_en")
    public String bodyEn;

    @Column(name = "body_pt")
    public String bodyPt;

    public boolean published;

    @Column(name = "sortorder")
    public int sortOrder;

    @Column(name = "publishedat")
    public LocalDateTime publishedAt;

    @Column(name = "updatedat")
    public LocalDateTime updatedAt;

    /** Its content, not whether it is published nor where. */
    void copyContent(NewsArticle a) {
        code = a.code();
        category = a.category();
        title = a.title();
        titleEn = a.titleEn();
        titlePt = a.titlePt();
        summary = a.summary();
        summaryEn = a.summaryEn();
        summaryPt = a.summaryPt();
        image = a.image();
        body = a.body();
        bodyEn = a.bodyEn();
        bodyPt = a.bodyPt();
        updatedAt = utc(a.updatedAt());
    }

    NewsArticle toArticle() {
        return new NewsArticle(code, NewsArticle.categoryOrDefault(category), title, titleEn, titlePt, summary,
                summaryEn, summaryPt, image, body, bodyEn, bodyPt, published, sortOrder, instant(publishedAt), instant(updatedAt));
    }

    static LocalDateTime utc(Instant t) {
        return t == null ? null : LocalDateTime.ofInstant(t, ZoneOffset.UTC);
    }

    private static Instant instant(LocalDateTime t) {
        return t == null ? null : t.toInstant(ZoneOffset.UTC);
    }
}
