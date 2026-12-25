package org.bogomips.treasureInc.engine.news;

import io.quarkus.hibernate.reactive.panache.PanacheEntityBase;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.LocalDateTime;

/** A row of the table news_images. */
@Entity
@Table(name = "news_images", schema = "public")
public class NewsImageRow extends PanacheEntityBase {

    @Id
    public String id;

    public String mime;

    public byte[] data;

    @Column(name = "createdat")
    public LocalDateTime createdAt;
}
