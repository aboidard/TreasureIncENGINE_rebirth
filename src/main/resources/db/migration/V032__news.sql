-- The news shown to the players when they log in, written and published from Maestro. To play before the engine that
-- reads them is deployed; the engine before does not know the tables and keeps working. create_db.sql of
-- treasure-inc-conf already includes them. Both tables start empty.

-- code is the id of the article ([a-z0-9_-]). image is its cover: 'upload:<id>' (a row of news_images), an https
-- address or the name of a sprite of the client. body is its content, in a small subset of Markdown (see NewsArticle of
-- the engine). The published articles are numbered by sortorder from 1, with no hole; the others (drafts and
-- archives) have 0. publishedat is the last time it was published, null for a draft. UTC times, like the other tables.
CREATE TABLE public.news_articles (
    code character varying(40) PRIMARY KEY,
    category character varying(20) DEFAULT 'update' NOT NULL CHECK (category IN ('update', 'event', 'tip')),
    title character varying(100) NOT NULL,
    title_en character varying(100),
    summary character varying(300),
    summary_en character varying(300),
    image character varying(500),
    body text CHECK (char_length(body) <= 20000),
    body_en text CHECK (char_length(body_en) <= 20000),
    published boolean DEFAULT false NOT NULL,
    sortorder integer DEFAULT 0 NOT NULL,
    publishedat timestamp without time zone,
    updatedat timestamp without time zone
);

ALTER TABLE public.news_articles OWNER TO treasure_inc;

-- The pictures of the articles. id is the start of the SHA-256 of the bytes, in hexadecimal. A picture no article uses
-- any more is not deleted.
CREATE TABLE public.news_images (
    id character varying(64) PRIMARY KEY,
    mime character varying(20) NOT NULL CHECK (mime IN ('image/png', 'image/jpeg')),
    data bytea NOT NULL CHECK (octet_length(data) <= 614400),
    createdat timestamp without time zone
);

ALTER TABLE public.news_images OWNER TO treasure_inc;
